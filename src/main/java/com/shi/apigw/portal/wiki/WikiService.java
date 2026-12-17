package com.shi.apigw.portal.wiki;

import com.shi.apigw.portal.access.AuditService;
import com.shi.apigw.portal.web.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * llm-wiki 페이지 관리 · 색인 · 점검(lint) · 기록. 관리자 화면(/api/admin/wiki)과 AI 가 쓴다.
 *
 * <p>색인(index.md)은 저장하지 않고 페이지에서 그때그때 만든다 (reference: "index 는 생성물, 손으로 고치지 않는다").
 */
@Service
@Transactional(readOnly = true)
public class WikiService {

    static final int BODY_MAX = 200_000;
    static final Duration STALE_AFTER = Duration.ofDays(120);
    private static final Pattern STALE_WORDS = Pattern.compile("현재|최근|요즘|latest|current|currently", Pattern.CASE_INSENSITIVE);

    private final WikiPageRepository pages;
    private final WikiRawRepository raws;
    private final WikiLogRepository logs;
    private final WikiSearch search;
    private final AuditService audit;
    private final Clock clock;

    public WikiService(WikiPageRepository pages, WikiRawRepository raws, WikiLogRepository logs, WikiSearch search,
                       AuditService audit, Clock clock) {
        this.pages = pages;
        this.raws = raws;
        this.logs = logs;
        this.search = search;
        this.audit = audit;
        this.clock = clock;
    }

    // ── 응답 ────────────────────────────────────────────────────

    /** 색인 한 줄 */
    public record PageRow(String slug, String type, String title, String summary, String status, String kind,
                          String sourceDate, Instant updatedAt) {
        static PageRow of(WikiPage p) {
            return new PageRow(p.getSlug(), p.getType(), p.getTitle(), p.getSummary(), p.getStatus(), p.getKind(),
                    p.getSourceDate(), p.getUpdatedAt());
        }
    }

    /**
     * @param backlinks   이 페이지를 링크하는 페이지
     * @param brokenLinks 본문 링크 중 없는 페이지
     */
    public record PageDetail(String slug, String type, String title, String summary, String status, String kind,
                             List<String> aliases, List<String> tags, List<String> sources, String supersededBy,
                             Long rawId, String sourceType, String sourceDate, String body, Instant createdAt,
                             Instant updatedAt, String updatedBy, List<PageRow> backlinks, List<String> brokenLinks) {
    }

    public record RawView(Long id, String title, String fileName, String sourceType, String sourceDate, String content,
                          String sha256, Instant createdAt, String createdBy) {
    }

    public record LogRow(Long id, String op, String title, String detail, String actor, Instant createdAt) {
    }

    /** @param severity error · warning · info */
    public record LintIssue(String code, String severity, String slug, String message) {
    }

    public record LintReport(Instant checkedAt, int pageCount, int errors, int warnings, int infos, List<LintIssue> issues) {
    }

    /** AI 답변에 넣을 참고 페이지 */
    public record ContextPage(String slug, String title, String type, String status, String summary, String body) {
    }

    // ── 조회 ────────────────────────────────────────────────────

    public List<PageRow> list() {
        return pages.findAll().stream()
                .sorted(Comparator.comparing((WikiPage p) -> WikiText.TYPES.indexOf(p.getType()))
                        .thenComparing(p -> "source".equals(p.getType()) ? nz(p.getSourceDate()) : "")
                        .thenComparing(p -> p.getTitle().toLowerCase(Locale.ROOT)))
                .map(PageRow::of)
                .toList();
    }

    public PageDetail detail(String slug) {
        WikiPage p = find(slug);
        List<WikiPage> all = pages.findAll();
        Set<String> slugs = new HashSet<>();
        all.forEach(x -> slugs.add(x.getSlug()));
        List<PageRow> back = all.stream()
                .filter(x -> !x.getSlug().equals(p.getSlug()) && WikiText.links(x.getBody()).contains(p.getSlug()))
                .map(PageRow::of)
                .toList();
        List<String> broken = WikiText.links(p.getBody()).stream().filter(s -> !slugs.contains(s)).toList();
        return new PageDetail(p.getSlug(), p.getType(), p.getTitle(), p.getSummary(), p.getStatus(), p.getKind(),
                p.aliasList(), p.tagList(), p.sourceList(), p.getSupersededBy(), p.getRawId(), p.getSourceType(),
                p.getSourceDate(), p.getBody(), p.getCreatedAt(), p.getUpdatedAt(), p.getUpdatedBy(), back, broken);
    }

    public RawView raw(Long id) {
        WikiRaw r = raws.findById(id).orElseThrow(() -> ApiException.notFound("원문을 찾을 수 없습니다: " + id));
        return new RawView(r.getId(), r.getTitle(), r.getFileName(), r.getSourceType(), r.getSourceDate(), r.getContent(),
                r.getSha256(), r.getCreatedAt(), r.getCreatedBy());
    }

    public List<LogRow> log(int limit) {
        return logs.findAllByOrderByCreatedAtDescIdDesc(PageRequest.of(0, Math.max(1, Math.min(limit, 500)))).stream()
                .map(l -> new LogRow(l.getId(), l.getOp(), l.getTitle(), l.getDetail(), l.getActor(), l.getCreatedAt()))
                .toList();
    }

    public List<WikiSearch.Hit> search(String q, int limit) {
        return search.search(q, Math.max(1, Math.min(limit, 50)));
    }

    // ── 편집 ────────────────────────────────────────────────────

    @Transactional
    public PageDetail create(WikiPageInput raw, String actor) {
        WikiPageInput in = raw == null ? null : raw.normalized();
        List<String> errors = validate(in);
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
        if (pages.existsBySlug(in.slug())) {
            throw ApiException.conflict("이미 있는 slug 입니다: " + in.slug());
        }
        WikiPage p = new WikiPage(in.slug(), now(), actor);
        p.edit(in, now(), actor);
        pages.save(p);
        search.invalidate();
        appendLog("create", in.title(), "생성: [[" + in.slug() + "]]", actor);
        audit.record(actor, "WIKI_PAGE_CREATE", "wiki:" + in.slug(), in.type() + " · " + in.title());
        return detail(in.slug());
    }

    /** @param baseUpdatedAt 화면이 읽은 updatedAt — 그 사이 누가 바꿨으면 409 (null 이면 검사하지 않는다) */
    @Transactional
    public PageDetail update(String slug, WikiPageInput raw, Instant baseUpdatedAt, String actor) {
        WikiPage p = find(slug);
        WikiPageInput in = raw == null ? null : withSlug(raw, p.getSlug()).normalized();
        List<String> errors = validate(in);
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
        checkNotModified(p, baseUpdatedAt);
        p.edit(in, now(), actor);
        search.invalidate();
        appendLog("edit", in.title(), "갱신: [[" + p.getSlug() + "]]", actor);
        audit.record(actor, "WIKI_PAGE_UPDATE", "wiki:" + p.getSlug(), in.type() + " · " + in.title());
        return detail(p.getSlug());
    }

    @Transactional
    public void delete(String slug, String actor) {
        WikiPage p = find(slug);
        pages.delete(p);
        search.invalidate();
        appendLog("delete", p.getTitle(), "삭제: " + p.getSlug(), actor);
        audit.record(actor, "WIKI_PAGE_DELETE", "wiki:" + p.getSlug(), p.getType() + " · " + p.getTitle());
    }

    // ── 수집(ingest) 저장 — WikiIngestService 가 부른다 ─────────

    /**
     * 원문 저장 + 제안 페이지 생성·갱신 + 기록을 한 트랜잭션으로.
     *
     * @return 생성한 slug, 갱신한 slug
     */
    @Transactional
    public Applied applyIngest(WikiRaw raw, String classification, List<Change> changes, String actor) {
        if (raws.findBySha256(raw.getSha256()).isPresent()) {
            throw ApiException.conflict("이미 수집한 원문입니다. (같은 내용)");
        }
        WikiRaw savedRaw = raws.save(raw);
        List<String> created = new ArrayList<>();
        List<String> updated = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (Change c : changes) {
            WikiPageInput in = c.input().normalized();
            List<String> e = validate(in);
            if (!e.isEmpty()) {
                e.forEach(x -> errors.add("[" + in.slug() + "] " + x));
            }
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
        Instant now = now();
        for (Change c : changes) {
            WikiPageInput in = c.input().normalized();
            WikiPage p = pages.findBySlug(in.slug()).orElse(null);
            if (p == null) {
                p = new WikiPage(in.slug(), now, actor);
                p.edit(in, now, actor);
                if ("source".equals(in.type())) {
                    p.linkRaw(savedRaw.getId());
                }
                pages.save(p);
                created.add(in.slug());
            } else {
                checkNotModified(p, c.baseUpdatedAt());
                p.edit(in, now, actor);
                updated.add(in.slug());
            }
        }
        search.invalidate();
        StringBuilder detail = new StringBuilder("분류: ").append(nz(classification).isBlank() ? "-" : classification);
        if (!created.isEmpty()) {
            detail.append("\n생성: ").append(String.join(", ", created.stream().map(s -> "[[" + s + "]]").toList()));
        }
        if (!updated.isEmpty()) {
            detail.append("\n갱신: ").append(String.join(", ", updated.stream().map(s -> "[[" + s + "]]").toList()));
        }
        appendLog("ingest", raw.getTitle(), detail.toString(), actor);
        audit.record(actor, "WIKI_INGEST", "wiki-raw:" + savedRaw.getId(),
                "생성 " + created.size() + " · 갱신 " + updated.size() + " · " + raw.getTitle());
        return new Applied(savedRaw.getId(), List.copyOf(created), List.copyOf(updated));
    }

    /** @param baseUpdatedAt 갱신이면 제안을 만들 때의 updatedAt (그 사이 바뀌면 409) */
    public record Change(WikiPageInput input, Instant baseUpdatedAt) {
    }

    public record Applied(Long rawId, List<String> created, List<String> updated) {
    }

    public java.util.Optional<WikiRaw> rawBySha(String sha) {
        return raws.findBySha256(sha);
    }

    public java.util.Optional<WikiPage> page(String slug) {
        return pages.findBySlug(slug == null ? "" : slug.trim().toLowerCase(Locale.ROOT));
    }

    public List<WikiPage> allPages() {
        return pages.findAll();
    }

    // ── 점검(lint) ──────────────────────────────────────────────

    public LintReport lint() {
        List<WikiPage> all = pages.findAll();
        return lint(all, now());
    }

    static LintReport lint(List<WikiPage> all, Instant now) {
        List<LintIssue> issues = new ArrayList<>();
        Map<String, WikiPage> bySlug = new HashMap<>();
        all.forEach(p -> bySlug.put(p.getSlug(), p));
        Map<String, Integer> inbound = new HashMap<>();
        for (WikiPage p : all) {
            for (String l : WikiText.links(p.getBody())) {
                if (!l.equals(p.getSlug())) {
                    inbound.merge(l, 1, Integer::sum);
                }
            }
        }
        Map<String, List<String>> names = new HashMap<>();
        for (WikiPage p : all) {
            names.computeIfAbsent(p.getTitle().trim().toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(p.getSlug());
        }
        for (WikiPage p : all) {
            String s = p.getSlug();
            for (String l : WikiText.links(p.getBody())) {
                if (!bySlug.containsKey(l)) {
                    issues.add(new LintIssue("broken-link", "error", s, "없는 페이지를 링크합니다: [[" + l + "]]"));
                }
            }
            for (String src : p.sourceList()) {
                WikiPage sp = bySlug.get(src);
                if (sp == null) {
                    issues.add(new LintIssue("source-missing", "error", s, "sources 에 없는 페이지가 있습니다: " + src));
                } else if (!"source".equals(sp.getType())) {
                    issues.add(new LintIssue("source-not-source", "warning", s, "sources 의 '" + src + "' 는 source 페이지가 아닙니다."));
                }
            }
            if ("superseded".equals(p.getStatus())) {
                if (p.getSupersededBy() == null || p.getSupersededBy().isBlank()) {
                    issues.add(new LintIssue("superseded-without-target", "error", s, "status 가 superseded 인데 superseded_by 가 없습니다."));
                } else if (!bySlug.containsKey(p.getSupersededBy())) {
                    issues.add(new LintIssue("superseded-without-target", "error", s, "superseded_by 의 페이지가 없습니다: " + p.getSupersededBy()));
                }
            }
            if (!inbound.containsKey(s)) {
                issues.add(new LintIssue("orphan", "warning", s, "이 페이지를 링크하는 페이지가 없습니다."));
            }
            if (WikiText.plainLength(p.getBody()) < 50) {
                issues.add(new LintIssue("stub", "warning", s, "본문이 너무 짧습니다 (50자 미만)."));
            }
            if (!"source".equals(p.getType()) && p.sourceList().isEmpty() && WikiText.footnoteQuotes(p.getBody()).isEmpty()) {
                issues.add(new LintIssue("uncited-page", "warning", s, "근거(sources 또는 각주 인용)가 없습니다."));
            }
            if ("source".equals(p.getType()) && p.getRawId() == null) {
                issues.add(new LintIssue("source-without-raw", "info", s, "원문과 연결되지 않은 source 페이지입니다 (직접 작성)."));
            }
            if ("draft".equals(p.getStatus()) && !"source".equals(p.getType()) && p.sourceList().size() >= 2) {
                issues.add(new LintIssue("promotion-candidate", "info", s, "근거가 2개 이상인 draft — stable 로 올릴지 검토하세요."));
            }
            if (p.getUpdatedAt() != null && p.getUpdatedAt().isBefore(now.minus(STALE_AFTER))
                    && STALE_WORDS.matcher(p.getBody()).find()) {
                issues.add(new LintIssue("stale-marker", "info", s, "120일 넘게 고치지 않았는데 '현재·최근' 같은 표현이 있습니다."));
            }
            for (String a : p.aliasList()) {
                List<String> same = names.getOrDefault(a.trim().toLowerCase(Locale.ROOT), List.of());
                for (String other : same) {
                    if (!other.equals(s)) {
                        issues.add(new LintIssue("alias-collision", "warning", s, "별칭 '" + a + "' 가 다른 페이지 제목과 같습니다: " + other));
                    }
                }
            }
        }
        names.forEach((title, slugs) -> {
            if (slugs.size() > 1) {
                issues.add(new LintIssue("duplicate-title", "warning", slugs.get(0),
                        "같은 제목의 페이지가 여러 개입니다: " + String.join(", ", slugs)));
            }
        });
        List<String> order = List.of("error", "warning", "info");
        issues.sort(Comparator.comparing((LintIssue i) -> order.indexOf(i.severity())).thenComparing(LintIssue::code)
                .thenComparing(LintIssue::slug));
        int e = (int) issues.stream().filter(i -> i.severity().equals("error")).count();
        int w = (int) issues.stream().filter(i -> i.severity().equals("warning")).count();
        return new LintReport(now, all.size(), e, w, issues.size() - e - w, List.copyOf(issues));
    }

    // ── AI 답변 참고 ────────────────────────────────────────────

    /**
     * 질문과 관련된 페이지 (없으면 빈 목록).
     *
     * <p>관련 있다고 보는 조건: BM25 점수가 minScore 이상이거나, 질문 토큰을 3개 이상 담고 있거나, 질문 토큰의 절반 이상을 담는다.
     * (페이지가 적으면 BM25 의 idf 가 작아 점수만으로는 가르기 어렵다.) 그중 1등 점수의 35% 에 못 미치는 것은 뺀다.
     *
     * @param budget 본문 합계 최대 글자 수
     */
    public List<ContextPage> contextFor(String question, int maxPages, int budget, double minScore) {
        List<WikiSearch.Hit> hits = search.search(question, maxPages * 3).stream()
                .filter(h -> relevant(h, minScore))
                .toList();
        if (hits.isEmpty()) {
            return List.of();
        }
        double floor = hits.get(0).score() * 0.35;
        List<WikiSearch.Hit> picked = hits.stream().filter(h -> h.score() >= floor).limit(maxPages).toList();
        int per = Math.max(1500, budget / picked.size());
        List<ContextPage> out = new ArrayList<>();
        int used = 0;
        Set<String> seen = new LinkedHashSet<>();
        for (WikiSearch.Hit h : picked) {
            if (!seen.add(h.slug())) {
                continue;
            }
            WikiPage p = pages.findBySlug(h.slug()).orElse(null);
            if (p == null) {
                continue;
            }
            String body = p.getBody();
            int room = Math.min(per, budget - used);
            if (room < 300) {
                break;
            }
            if (body.length() > room) {
                body = body.substring(0, room) + "\n…(이하 생략)";
            }
            used += body.length();
            out.add(new ContextPage(p.getSlug(), p.getTitle(), p.getType(), p.getStatus(), p.getSummary(), body));
        }
        return out;
    }

    static boolean relevant(WikiSearch.Hit h, double minScore) {
        return h.score() >= minScore || h.matched() >= 3 || (h.terms() > 0 && h.matched() * 2 >= h.terms());
    }

    // ------------------------------------------------------------------------------------------

    /** 저장 전 검사 — 화면에 그대로 보일 문장 */
    static List<String> validate(WikiPageInput in) {
        List<String> e = new ArrayList<>();
        if (in == null) {
            e.add("요청 본문이 없습니다.");
            return e;
        }
        if (!WikiText.validSlug(in.slug())) {
            e.add("slug 는 영문 소문자·숫자와 - 만 쓸 수 있습니다 (예: erp-order-api, 최대 " + WikiText.SLUG_MAX + "자).");
        }
        if (!WikiText.TYPES.contains(in.type())) {
            e.add("type 은 " + String.join(" · ", WikiText.TYPES) + " 중 하나입니다.");
        }
        if (!WikiText.STATUSES.contains(in.status())) {
            e.add("status 는 " + String.join(" · ", WikiText.STATUSES) + " 중 하나입니다.");
        }
        if (in.title().isBlank() || in.title().length() > 200) {
            e.add("title 은 1~200자여야 합니다.");
        }
        if (in.summary().isBlank()) {
            e.add("summary(색인 한 줄 요약)를 입력하세요.");
        } else if (in.summary().length() > WikiText.SUMMARY_MAX) {
            e.add("summary 는 " + WikiText.SUMMARY_MAX + "자 이하여야 합니다.");
        }
        if (in.body().isBlank()) {
            e.add("본문을 입력하세요.");
        } else if (in.body().length() > BODY_MAX) {
            e.add("본문이 너무 깁니다. (최대 " + BODY_MAX + "자)");
        }
        if ("entity".equals(in.type()) && !in.kind().isBlank() && !WikiText.ENTITY_KINDS.contains(in.kind())) {
            e.add("entity 종류(kind)는 " + String.join(" · ", WikiText.ENTITY_KINDS) + " 중 하나입니다.");
        }
        if ("source".equals(in.type()) && !in.sourceType().isBlank() && !WikiText.SOURCE_TYPES.contains(in.sourceType())) {
            e.add("원문 종류(source_type)는 " + String.join(" · ", WikiText.SOURCE_TYPES) + " 중 하나입니다.");
        }
        if (!WikiText.validDate(in.sourceDate())) {
            e.add("원문 날짜는 YYYY-MM-DD 형식입니다.");
        }
        if ("superseded".equals(in.status()) && in.supersededBy().isBlank()) {
            e.add("status 가 superseded 이면 대체한 페이지(superseded_by)를 적으세요.");
        }
        if (in.supersededBy() != null && !in.supersededBy().isBlank() && !WikiText.validSlug(in.supersededBy())) {
            e.add("superseded_by 는 페이지 slug 여야 합니다.");
        }
        for (String s : in.sources()) {
            if (!WikiText.validSlug(s)) {
                e.add("sources 에 slug 가 아닌 값이 있습니다: " + s);
            }
        }
        String joined = Objects.requireNonNullElse(WikiText.joinList(in.aliases()), "")
                + Objects.requireNonNullElse(WikiText.joinList(in.tags()), "");
        if (joined.length() > 900) {
            e.add("별칭·태그가 너무 많습니다.");
        }
        return e;
    }

    private static WikiPageInput withSlug(WikiPageInput in, String slug) {
        return new WikiPageInput(slug, in.type(), in.title(), in.summary(), in.status(), in.kind(), in.aliases(), in.tags(),
                in.sources(), in.supersededBy(), in.sourceType(), in.sourceDate(), in.body());
    }

    private static void checkNotModified(WikiPage p, Instant baseUpdatedAt) {
        if (baseUpdatedAt != null && p.getUpdatedAt() != null
                && Math.abs(Duration.between(baseUpdatedAt, p.getUpdatedAt()).toMillis()) > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "MODIFIED",
                    "화면을 연 뒤 다른 곳에서 페이지 '" + p.getSlug() + "' 가 수정되었습니다. 다시 읽은 뒤 시도하세요.");
        }
    }

    /** DB(마이크로초)와 화면(JSON)을 오가도 같은 값이 되도록 밀리초로 자른다 — 동시 수정 검사가 시각을 비교한다 */
    private Instant now() {
        return clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
    }

    private WikiPage find(String slug) {
        return page(slug).orElseThrow(() -> ApiException.notFound("페이지를 찾을 수 없습니다: " + slug));
    }

    private void appendLog(String op, String title, String detail, String actor) {
        logs.save(new WikiLog(op, title, detail, actor, now()));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}

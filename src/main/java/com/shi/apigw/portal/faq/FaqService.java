package com.shi.apigw.portal.faq;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shi.apigw.portal.access.AuditService;
import com.shi.apigw.portal.access.PortalUserRepository;
import com.shi.apigw.portal.ai.AiAnswerStore;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * AI FAQ — 등록은 로그인한 누구나(본인이 받은 답변만), 수정 · 삭제는 설정 관리자(SecurityConfig 에서 막는다).
 * FAQ 에는 등록자를 남기지 않고, 관리자 변경 이력(FAQ_CREATE)에만 남긴다.
 */
@Service
@Transactional
public class FaqService {

    public static final List<String> CATEGORIES = List.of("Consumer", "Route", "Service", "Upstream", "권한", "배포", "기타");

    private final AiFaqRepository faqs;
    private final AiAnswerStore answers;
    private final PortalUserRepository users;
    private final AuditService audit;
    private final ObjectMapper mapper;
    private final Clock clock;

    public FaqService(AiFaqRepository faqs, AiAnswerStore answers, PortalUserRepository users, AuditService audit,
                      ObjectMapper mapper, Clock clock) {
        this.faqs = faqs;
        this.answers = answers;
        this.users = users;
        this.audit = audit;
        this.mapper = mapper;
        this.clock = clock;
    }

    public record Turn(String role, String content) {
    }

    public record FaqRow(Long id, String title, String category, String preview, Instant createdAt, Instant updatedAt) {
    }

    public record FaqDetail(Long id, String title, String category, List<Turn> turns, String model, Instant createdAt,
                            Instant updatedAt) {
    }

    /**
     * @param includeHistory false 면 마지막 질문과 답변만, true 면 그 앞 대화도
     */
    public FaqDetail create(PortalPrincipal me, String messageId, String rawTitle, String rawCategory, boolean includeHistory) {
        AiAnswerStore.Entry e = answers.get(me.userId(), messageId).orElseThrow(() -> ApiException.notFound(
                "등록할 답변을 찾지 못했습니다. 답변을 받은 지 12시간이 지났거나 포털 서버가 다시 시작되었습니다. 다시 질문한 뒤 등록하세요."));
        List<String> identities = new ArrayList<>(List.of(nz(me.name()), nz(me.loginId()), nz(me.epid()), nz(me.email())));
        if (me.email() != null && me.email().contains("@")) {
            identities.add(me.email().substring(0, me.email().indexOf('@')));
        }
        users.findById(me.userId()).ifPresent(u -> {
            identities.add(nz(u.getSabun()));
            identities.add(nz(u.getNameEn()));
        });

        List<String> contents = e.contents();
        int from = includeHistory ? 0 : contents.size() - 1;
        List<Turn> turns = new ArrayList<>();
        for (int i = from; i < contents.size(); i++) {
            String text = contents.get(i);
            if (i == 0 && text.isEmpty()) {
                continue; // assistant 로 시작한 대화의 빈 user 자리
            }
            turns.add(new Turn(i % 2 == 0 ? "user" : "assistant", FaqSanitizer.sanitize(text, identities)));
        }
        turns.add(new Turn("assistant", FaqSanitizer.sanitize(e.answer(), identities)));

        String question = contents.get(contents.size() - 1);
        String title = FaqSanitizer.sanitize(title(rawTitle, question), identities);
        String category = rawCategory != null && CATEGORIES.contains(rawCategory) ? rawCategory : "기타";
        AiFaq saved = faqs.save(new AiFaq(title, category, json(turns), e.model(), clock.instant()));
        audit.record(me.loginId(), "FAQ_CREATE", "faq:" + saved.getId(), title);
        return detail(saved);
    }

    @Transactional(readOnly = true)
    public List<FaqRow> list(String q, String category) {
        String t = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        return faqs.findAllByOrderByCreatedAtDesc().stream()
                .filter(f -> category == null || category.isBlank() || category.equals(f.getCategory()))
                .filter(f -> t.isEmpty() || f.getTitle().toLowerCase(Locale.ROOT).contains(t)
                        || f.getConversation().toLowerCase(Locale.ROOT).contains(t))
                .map(f -> new FaqRow(f.getId(), f.getTitle(), f.getCategory(), preview(f), f.getCreatedAt(), f.getUpdatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public FaqDetail detail(Long id) {
        return detail(require(id));
    }

    public FaqDetail update(Long id, String rawTitle, String rawCategory, String actor) {
        AiFaq f = require(id);
        String title = rawTitle == null || rawTitle.isBlank() ? f.getTitle() : cut(rawTitle.trim(), 200);
        String category = rawCategory != null && CATEGORIES.contains(rawCategory) ? rawCategory : f.getCategory();
        f.edit(title, category, clock.instant());
        audit.record(actor, "FAQ_UPDATE", "faq:" + id, title + " · " + category);
        return detail(f);
    }

    public void delete(Long id, String actor) {
        AiFaq f = require(id);
        faqs.delete(f);
        audit.record(actor, "FAQ_DELETE", "faq:" + id, f.getTitle());
    }

    // ------------------------------------------------------------------------------------------

    private AiFaq require(Long id) {
        return faqs.findById(id).orElseThrow(() -> ApiException.notFound("FAQ 를 찾을 수 없습니다."));
    }

    private FaqDetail detail(AiFaq f) {
        return new FaqDetail(f.getId(), f.getTitle(), f.getCategory(), turns(f), f.getModel(), f.getCreatedAt(), f.getUpdatedAt());
    }

    private List<Turn> turns(AiFaq f) {
        try {
            return mapper.readValue(f.getConversation(), new TypeReference<List<Turn>>() { });
        } catch (JsonProcessingException e) {
            return List.of(new Turn("assistant", f.getConversation()));
        }
    }

    private String preview(AiFaq f) {
        List<Turn> ts = turns(f);
        String q = ts.stream().filter(t -> t.role().equals("user")).reduce((a, b) -> b).map(Turn::content).orElse("");
        String one = q.replaceAll("\\s+", " ").trim();
        return cut(one, 120);
    }

    private String json(List<Turn> turns) {
        try {
            return mapper.writeValueAsString(turns);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String title(String raw, String question) {
        String t = raw == null || raw.isBlank() ? question.lines().filter(l -> !l.isBlank()).findFirst().orElse("AI 답변") : raw;
        return cut(t.trim(), 200);
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max - 1) + "…" : s;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}

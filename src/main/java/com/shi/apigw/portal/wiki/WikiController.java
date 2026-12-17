package com.shi.apigw.portal.wiki;

import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.wiki.WikiService.LintReport;
import com.shi.apigw.portal.wiki.WikiService.LogRow;
import com.shi.apigw.portal.wiki.WikiService.PageDetail;
import com.shi.apigw.portal.wiki.WikiService.PageRow;
import com.shi.apigw.portal.wiki.WikiService.RawView;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * llm-wiki 관리 — 설정 관리자만 (/api/admin/** 는 SecurityConfig 가 ROLE_ADMIN 으로 막는다).
 *
 * <pre>
 *   GET    /api/admin/wiki/meta                 종류 · 상태 · 원문 종류 · entity 종류 목록
 *   GET    /api/admin/wiki/pages                색인 (종류별 정렬)
 *   GET    /api/admin/wiki/pages/{slug}         페이지 + 역링크 · 없는 링크
 *   POST   /api/admin/wiki/pages                새 페이지 {WikiPageInput}
 *   PUT    /api/admin/wiki/pages/{slug}         수정 {page, baseUpdatedAt}
 *   DELETE /api/admin/wiki/pages/{slug}         삭제
 *   GET    /api/admin/wiki/search?q=            BM25 검색 (스니펫)
 *   POST   /api/admin/wiki/ingest/preview       원문 → AI 제안 (저장 안 함)
 *   POST   /api/admin/wiki/ingest/apply         원문 + 고른 페이지 저장
 *   GET    /api/admin/wiki/lint                 점검
 *   GET    /api/admin/wiki/log                  작업 기록
 *   GET    /api/admin/wiki/raw/{id}             원문 보기
 * </pre>
 */
@RestController
@RequestMapping("/api/admin/wiki")
public class WikiController {

    private final WikiService wiki;
    private final WikiIngestService ingest;

    public WikiController(WikiService wiki, WikiIngestService ingest) {
        this.wiki = wiki;
        this.ingest = ingest;
    }

    @GetMapping("/meta")
    public Meta meta() {
        return new Meta(WikiText.TYPES, WikiText.STATUSES, WikiText.SOURCE_TYPES, WikiText.ENTITY_KINDS);
    }

    @GetMapping("/pages")
    public List<PageRow> pages() {
        return wiki.list();
    }

    @GetMapping("/pages/{slug}")
    public PageDetail page(@PathVariable("slug") String slug) {
        return wiki.detail(slug);
    }

    @PostMapping("/pages")
    @ResponseStatus(HttpStatus.CREATED)
    public PageDetail create(@RequestBody WikiPageInput body, @AuthenticationPrincipal PortalPrincipal me) {
        return wiki.create(body, me.loginId());
    }

    @PutMapping("/pages/{slug}")
    public PageDetail update(@PathVariable("slug") String slug, @RequestBody UpdateRequest body,
                             @AuthenticationPrincipal PortalPrincipal me) {
        return wiki.update(slug, body == null ? null : body.page(), body == null ? null : body.baseUpdatedAt(), me.loginId());
    }

    @DeleteMapping("/pages/{slug}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable("slug") String slug, @AuthenticationPrincipal PortalPrincipal me) {
        wiki.delete(slug, me.loginId());
    }

    @GetMapping("/search")
    public List<WikiSearch.Hit> search(@RequestParam(name = "q", defaultValue = "") String q,
                                       @RequestParam(name = "limit", defaultValue = "20") int limit) {
        return wiki.search(q, limit);
    }

    @PostMapping("/ingest/preview")
    public WikiIngestService.Proposal preview(@RequestBody WikiIngestService.RawInput body) {
        return ingest.preview(body);
    }

    @PostMapping("/ingest/apply")
    public WikiService.Applied apply(@RequestBody WikiIngestService.ApplyRequest body,
                                     @AuthenticationPrincipal PortalPrincipal me) {
        return ingest.apply(body, me.loginId());
    }

    @GetMapping("/lint")
    public LintReport lint() {
        return wiki.lint();
    }

    @GetMapping("/log")
    public List<LogRow> log(@RequestParam(name = "limit", defaultValue = "200") int limit) {
        return wiki.log(limit);
    }

    @GetMapping("/raw/{id}")
    public RawView raw(@PathVariable("id") Long id) {
        return wiki.raw(id);
    }

    public record Meta(List<String> types, List<String> statuses, List<String> sourceTypes, List<String> entityKinds) {
    }

    public record UpdateRequest(WikiPageInput page, Instant baseUpdatedAt) {
    }
}

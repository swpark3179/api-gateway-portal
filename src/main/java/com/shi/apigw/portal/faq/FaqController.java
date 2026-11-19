package com.shi.apigw.portal.faq;

import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.faq.FaqService.FaqDetail;
import com.shi.apigw.portal.faq.FaqService.FaqRow;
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
 * AI FAQ.
 *
 * <pre>
 *   GET    /api/faq?q=&category=   목록        로그인 사용자
 *   GET    /api/faq/{id}           상세        로그인 사용자
 *   POST   /api/faq                등록        로그인 사용자 — {messageId, title, category, includeHistory} (본인이 받은 AI 답변)
 *   PUT    /api/faq/{id}           제목·분류   설정 관리자 (SecurityConfig)
 *   DELETE /api/faq/{id}           삭제        설정 관리자 (SecurityConfig)
 * </pre>
 */
@RestController
@RequestMapping("/api/faq")
public class FaqController {

    private final FaqService service;

    public FaqController(FaqService service) {
        this.service = service;
    }

    @GetMapping
    public FaqList list(@RequestParam(name = "q", required = false) String q,
                        @RequestParam(name = "category", required = false) String category) {
        return new FaqList(service.list(q, category), FaqService.CATEGORIES);
    }

    @GetMapping("/{id}")
    public FaqDetail detail(@PathVariable("id") Long id) {
        return service.detail(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public FaqDetail create(@RequestBody CreateRequest body, @AuthenticationPrincipal PortalPrincipal me) {
        return service.create(me, body == null ? null : body.messageId(), body == null ? null : body.title(),
                body == null ? null : body.category(), body != null && body.includeHistory());
    }

    @PutMapping("/{id}")
    public FaqDetail update(@PathVariable("id") Long id, @RequestBody UpdateRequest body,
                            @AuthenticationPrincipal PortalPrincipal me) {
        return service.update(id, body == null ? null : body.title(), body == null ? null : body.category(), me.loginId());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable("id") Long id, @AuthenticationPrincipal PortalPrincipal me) {
        service.delete(id, me.loginId());
    }

    public record FaqList(List<FaqRow> items, List<String> categories) {
    }

    public record CreateRequest(String messageId, String title, String category, boolean includeHistory) {
    }

    public record UpdateRequest(String title, String category) {
    }
}

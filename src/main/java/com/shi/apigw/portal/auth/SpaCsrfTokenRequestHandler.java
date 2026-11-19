package com.shi.apigw.portal.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.function.Supplier;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.util.StringUtils;

/**
 * SPA 용 CSRF 처리 (Spring Security 레퍼런스의 "Single-Page Applications" 구성).
 *
 * <ul>
 *   <li>모든 요청에서 토큰을 로드해 {@code XSRF-TOKEN} 쿠키가 항상 내려가게 한다</li>
 *   <li>프론트가 쿠키 값을 그대로 {@code X-XSRF-TOKEN} 헤더로 보내면 원문 비교로 검증한다</li>
 *   <li>그 밖의 경우(서버 렌더링 폼 등)는 BREACH 방어용 XOR 처리를 쓴다</li>
 * </ul>
 */
final class SpaCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

    private final CsrfTokenRequestHandler plain = new CsrfTokenRequestAttributeHandler();
    private final CsrfTokenRequestHandler xor = new XorCsrfTokenRequestAttributeHandler();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> csrfToken) {
        this.xor.handle(request, response, csrfToken);
        // 지연 로드되는 토큰을 지금 읽어서 쿠키가 응답에 실리게 한다
        csrfToken.get();
    }

    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        String headerValue = request.getHeader(csrfToken.getHeaderName());
        return (StringUtils.hasText(headerValue) ? this.plain : this.xor).resolveCsrfTokenValue(request, csrfToken);
    }
}

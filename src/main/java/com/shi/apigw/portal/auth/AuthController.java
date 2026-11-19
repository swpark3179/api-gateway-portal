package com.shi.apigw.portal.auth;

import com.shi.apigw.portal.access.PortalUser;
import com.shi.apigw.portal.access.UserAccountService;
import com.shi.apigw.portal.sso.KnoxSsoException;
import com.shi.apigw.portal.sso.KnoxSsoLoginService;
import com.shi.apigw.portal.sso.KnoxSsoProperties;
import com.shi.apigw.portal.sso.SsoUser;
import com.shi.apigw.portal.web.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Knox SSO 로그인 API. 포털의 유일한 로그인 수단이다.
 *
 * <pre>
 *   GET  /api/auth/config  → 브라우저가 Knox Agent 에 요청할 때 쓸 systemId / agentUrl (+ CSRF 쿠키 발급)
 *   POST /api/auth/login   → Agent 가 준 {key, userInfo} 를 복호화해 세션 로그인
 *   GET  /api/auth/me      → 현재 사용자
 *   POST /api/auth/logout  → 세션 종료
 * </pre>
 *
 * sso-login 의 레거시 form(urlencoded) 로그인 엔드포인트는 두지 않는다 (login CSRF 방지).
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final KnoxSsoLoginService loginService;
    private final KnoxSsoProperties ssoProperties;
    private final UserAccountService userService;
    private final AdminRegistry adminRegistry;
    private final PortalProperties portalProperties;
    private final SecurityContextRepository securityContextRepository;
    private final CookieCsrfTokenRepository csrfTokenRepository;

    public AuthController(KnoxSsoLoginService loginService, KnoxSsoProperties ssoProperties,
                          UserAccountService userService, AdminRegistry adminRegistry,
                          PortalProperties portalProperties, SecurityContextRepository securityContextRepository,
                          CookieCsrfTokenRepository csrfTokenRepository) {
        this.loginService = loginService;
        this.ssoProperties = ssoProperties;
        this.userService = userService;
        this.adminRegistry = adminRegistry;
        this.portalProperties = portalProperties;
        this.securityContextRepository = securityContextRepository;
        this.csrfTokenRepository = csrfTokenRepository;
    }

    @GetMapping("/config")
    public SsoConfig config() {
        return new SsoConfig(ssoProperties.systemId(), ssoProperties.agentUrl(), ssoProperties.agentTimeoutMs());
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> login(@RequestBody(required = false) LoginRequest body,
                                   HttpServletRequest request, HttpServletResponse response) {
        SsoUser sso;
        try {
            sso = loginService.authenticate(body == null ? null : body.key(), body == null ? null : body.userInfo(),
                    request.getRemoteAddr());
        } catch (KnoxSsoException e) {
            // 실패 원인은 서버 로그에만 남긴다 (암호문·복호화 원문은 남기지 않음)
            log.warn("Knox SSO login failed: reason={}, message={}", e.getReason(), e.getMessage());
            return rejected();
        }
        String loginId = AdminRegistry.normalize(sso.loginId());
        String epid = UserAccountService.normalizeEpid(sso.userId());
        if (loginId == null || loginId.isEmpty() || epid == null) {
            log.warn("Knox SSO login rejected: EP_LOGINID or EP_USERID is empty (EP_SABUN={})", sso.sabun());
            return rejected();
        }

        boolean admin = adminRegistry.isAdmin(loginId, epid);
        // 사용자 목록(EPID 기준)에 없는 사람은 로그인할 수 없다 (설정 관리자는 예외 — 처음 사용자를 등록할 사람이 필요하다)
        if (portalProperties.requireRegistration() && !admin && !userService.isRegistered(epid, loginId)) {
            log.warn("Knox SSO login rejected: not registered (epid={}, loginId={})", epid, loginId);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("NOT_REGISTERED",
                    "포털 사용자로 등록되지 않은 계정입니다 (EPID: " + epid + ", Knox ID: " + loginId + "). "
                            + "포털 관리자에게 EPID 로 사용자 등록을 요청하세요."));
        }

        PortalUser user = userService.recordLogin(sso);
        PortalPrincipal principal = new PortalPrincipal(user.getId(), user.getLoginId(), user.getName(),
                user.getDeptName(), user.getEmail(), admin, Instant.now(), user.getEpid());

        // 세션 고정 방지: 기존 세션이 있으면 ID 재발급
        HttpSession existing = request.getSession(false);
        if (existing != null) {
            request.changeSessionId();
        }
        List<SimpleGrantedAuthority> authorities = admin
                ? List.of(new SimpleGrantedAuthority(SecurityConfig.ROLE_USER), new SimpleGrantedAuthority(SecurityConfig.ROLE_ADMIN))
                : List.of(new SimpleGrantedAuthority(SecurityConfig.ROLE_USER));
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities));
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
        // 로그인 전후로 CSRF 토큰을 바꾼다
        csrfTokenRepository.saveToken(csrfTokenRepository.generateToken(request), request, response);

        log.info("Knox SSO login: epid={}, loginId={}, admin={}", epid, loginId, admin);
        return ResponseEntity.ok(Me.of(principal));
    }

    @GetMapping("/me")
    public Me me(@AuthenticationPrincipal PortalPrincipal principal) {
        return Me.of(principal);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        csrfTokenRepository.saveToken(null, request, response);
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<ApiError> rejected() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new ApiError("SSO_REJECTED", "Knox SSO 사용자 정보를 확인하지 못했습니다."));
    }

    // ------------------------------------------------------------------------------------------

    public record SsoConfig(String systemId, String agentUrl, int agentTimeoutMs) {
    }

    /** @param key Agent 응답의 data.key (RSA 로 암호화된 AES 키), userInfo 는 data.userInfo */
    public record LoginRequest(String key, String userInfo) {
    }

    public record Me(Long userId, String epid, String loginId, String name, String deptName, String email,
                     boolean admin, Instant loginAt) {
        static Me of(PortalPrincipal p) {
            return new Me(p.userId(), p.epid(), p.loginId(), p.name(), p.deptName(), p.email(), p.admin(),
                    p.loginAt());
        }
    }
}

package com.shi.apigw.portal.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shi.apigw.portal.web.ApiError;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;

/**
 * 세션 기반 인증. 로그인은 Knox SSO 만 가능하다 ({@link AuthController}).
 *
 * <pre>
 *   /api/auth/config, /api/auth/login, /api/auth/logout  누구나
 *   /api/admin/**                                        설정 관리자(ROLE_ADMIN)
 *   /api/**                                              로그인 사용자
 *   그 밖(화면 · 정적 리소스 · mock agent)                 누구나 — 화면은 /api 호출이 401 이면 로그인 화면으로 간다
 * </pre>
 * 인증 실패는 리다이렉트하지 않고 401/403 JSON 으로 답한다.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    public static final String ROLE_USER = "ROLE_USER";
    public static final String ROLE_ADMIN = "ROLE_ADMIN";

    @Bean
    public CookieCsrfTokenRepository csrfTokenRepository() {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookiePath("/");
        return repository;
    }

    @Bean
    public SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    /** 폼/Basic 로그인을 쓰지 않으므로 기본 사용자(콘솔에 찍히는 임시 비밀번호)를 만들지 않게 빈 저장소를 둔다. */
    @Bean
    public UserDetailsService userDetailsService() {
        return new InMemoryUserDetailsManager();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, CookieCsrfTokenRepository csrfTokenRepository,
                                                   SecurityContextRepository securityContextRepository,
                                                   ObjectMapper objectMapper) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        // SSE(AI 답변) 같은 비동기 응답의 재디스패치 — 첫 요청에서 이미 인증·권한을 확인했다
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/api/auth/config", "/api/auth/login", "/api/auth/logout").permitAll()
                        .requestMatchers("/api/admin/**").hasAuthority(ROLE_ADMIN)
                        // AI FAQ: 등록은 누구나, 수정 · 삭제는 설정 관리자
                        .requestMatchers(HttpMethod.PUT, "/api/faq/**").hasAuthority(ROLE_ADMIN)
                        .requestMatchers(HttpMethod.DELETE, "/api/faq/**").hasAuthority(ROLE_ADMIN)
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll())
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler()))
                .securityContext(ctx -> ctx.securityContextRepository(securityContextRepository))
                // 보안 헤더를 요청 처리 '전'에 쓴다. 기본값(처리 후에 씀)이면 AI 답변(SSE)처럼 다른 스레드가 이미 응답을 쓰는 동안
                // 요청 스레드가 헤더를 덧붙여 서로 충돌한다 (ConcurrentModificationException 재현됨)
                .headers(headers -> headers.withObjectPostProcessor(new ObjectPostProcessor<HeaderWriterFilter>() {
                    @Override
                    public <O extends HeaderWriterFilter> O postProcess(O filter) {
                        filter.setShouldWriteHeadersEagerly(true);
                        return filter;
                    }
                }))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, e) ->
                                write(response, objectMapper, HttpServletResponse.SC_UNAUTHORIZED,
                                        new ApiError("UNAUTHENTICATED", "로그인이 필요합니다.")))
                        .accessDeniedHandler((request, response, e) ->
                                write(response, objectMapper, HttpServletResponse.SC_FORBIDDEN,
                                        e instanceof CsrfException
                                                ? new ApiError("CSRF", "요청 보안 토큰이 없거나 만료되었습니다. 화면을 새로고침하세요.")
                                                : new ApiError("FORBIDDEN", "이 기능을 사용할 권한이 없습니다."))))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .anonymous(anonymous -> { });
        return http.build();
    }

    private static void write(HttpServletResponse response, ObjectMapper objectMapper, int status, ApiError body)
            throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), body);
    }
}

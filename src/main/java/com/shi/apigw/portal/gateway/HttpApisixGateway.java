package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shi.apigw.portal.gateway.GatewayException.Kind;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 실제 APISIX Admin API 호출.
 *
 * <p>기존 api-gateway-manager({@code src-tauri/src/apisix/client.rs})와 같은 규칙을 따른다.
 * <ul>
 *   <li>{@code X-API-KEY} 헤더로 Admin 키 전달, {@code Accept: application/json}</li>
 *   <li>프록시를 쓰지 않는다 — 사내 게이트웨이는 사내 프록시를 거치면 닿지 않는다</li>
 *   <li>연결 5초 / 전체 20초 타임아웃</li>
 * </ul>
 * 요청 본문과 응답 본문은 로그에 남기지 않는다 (secret 이 들어 있다).
 */
@Component
@Profile("!mock")
public class HttpApisixGateway implements ApisixGateway {

    private static final Logger log = LoggerFactory.getLogger(HttpApisixGateway.class);
    private static final String USER_AGENT = "api-gateway-portal";

    private final GatewayProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient http;

    public HttpApisixGateway(GatewayProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.http = HttpClient.newBuilder()
                .proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        for (GatewayEnv env : GatewayEnv.values()) {
            GatewayProperties.EnvConfig c = properties.env(env);
            if (c == null || !c.configured()) {
                log.warn("게이트웨이 [{}] 포털 서버 → {} · adminKey {} — 설정이 비어 있어 이 환경은 조회되지 않습니다 "
                                + "(portal.gateway.envs.{}.host · admin-port · admin-key).", env.key(),
                        c == null || c.adminBase() == null ? "주소 없음" : c.adminBase(),
                        c == null || c.adminKey() == null || c.adminKey().isBlank() ? "없음" : "있음", env.key());
            } else {
                log.info("게이트웨이 [{}] 포털 서버 → {} (Control {}) · adminKey {}", env.key(), c.adminBase(),
                        c.controlBase() == null ? "없음" : c.controlBase(), c.adminKey() == null || c.adminKey().isBlank() ? "없음" : "있음");
            }
        }
    }

    @Override
    public Response get(GatewayEnv env, String path) {
        return send(env, "GET", path, null);
    }

    @Override
    public Response put(GatewayEnv env, String path, JsonNode body) {
        return send(env, "PUT", path, body);
    }

    @Override
    public Response post(GatewayEnv env, String path, JsonNode body) {
        return send(env, "POST", path, body);
    }

    @Override
    public void delete(GatewayEnv env, String path) {
        send(env, "DELETE", path, null);
    }

    @Override
    public ControlResponse control(GatewayEnv env, String path) {
        GatewayProperties.EnvConfig c = properties.env(env);
        String base = c == null ? null : c.controlBase();
        if (base == null) {
            throw new GatewayException(Kind.NOT_CONFIGURED, env, label(env)
                    + " 게이트웨이의 Control API 주소가 설정되지 않았습니다. (portal.gateway.envs." + env.key() + ".control-port)");
        }
        URI uri;
        try {
            uri = URI.create(base + "/" + path.replaceAll("^/+", ""));
        } catch (IllegalArgumentException e) {
            throw new GatewayException(Kind.NOT_CONFIGURED, env, label(env) + " Control API 주소 형식이 올바르지 않습니다.", e);
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(properties.readTimeout())
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            log.warn("APISIX control [{}] GET {} failed: {}", env.key(), uri, e.toString());
            throw new GatewayException(Kind.GATEWAY_UNREACHABLE, env, label(env)
                    + " 게이트웨이의 Control API 에 연결할 수 없습니다. Control API 는 기본 설정에서 게이트웨이 내부(127.0.0.1)에만 열립니다 — "
                    + "APISIX config.yaml 의 apisix.control.ip 를 확인하세요.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GatewayException(Kind.GATEWAY_UNREACHABLE, env, label(env) + " Control API 호출이 중단되었습니다.", e);
        }
        JsonNode body = null;
        try {
            String text = response.body();
            body = text == null || text.isBlank() ? null : objectMapper.readTree(text);
        } catch (JsonProcessingException ignored) {
            // JSON 이 아닌 응답 — 대개 Control API 가 아닌 포트를 짚었다. 호출하는 쪽이 판단한다.
        }
        return new ControlResponse(response.statusCode(), body);
    }

    // ------------------------------------------------------------------------------------------

    private Response send(GatewayEnv env, String method, String path, JsonNode body) {
        GatewayProperties.EnvConfig c = properties.env(env);
        String base = c == null ? null : c.adminBase();
        if (base == null) {
            throw new GatewayException(Kind.NOT_CONFIGURED, env, label(env)
                    + " 게이트웨이 주소가 설정되지 않았습니다. (portal.gateway.envs." + env.key() + ".host / admin-port)");
        }
        if (c.adminKey() == null || c.adminKey().isBlank()) {
            throw new GatewayException(Kind.NOT_CONFIGURED, env, label(env) + " 게이트웨이 Admin 키가 설정되지 않았습니다.");
        }

        URI uri;
        try {
            uri = URI.create(base + "/" + path);
        } catch (IllegalArgumentException e) {
            throw new GatewayException(Kind.NOT_CONFIGURED, env, label(env) + " 게이트웨이 주소 형식이 올바르지 않습니다.", e);
        }

        HttpRequest.BodyPublisher publisher = HttpRequest.BodyPublishers.noBody();
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(properties.readTimeout())
                .header("X-API-KEY", c.adminKey().trim())
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT);
        if (body != null) {
            try {
                publisher = HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8);
            } catch (JsonProcessingException e) {
                throw new GatewayException(Kind.GATEWAY_ERROR, env, "요청 본문을 만들지 못했습니다.", e);
            }
            builder.header("Content-Type", "application/json");
        }
        HttpRequest request = builder.method(method, publisher).build();

        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            log.warn("APISIX [{}] {} {} timeout: {}", env.key(), method, uri, e.getMessage());
            throw new GatewayException(Kind.GATEWAY_UNREACHABLE, env, label(env) + " 게이트웨이 응답 시간이 초과되었습니다.", e);
        } catch (IOException e) {
            log.warn("APISIX [{}] {} {} failed: {}", env.key(), method, uri, e.toString());
            throw new GatewayException(Kind.GATEWAY_UNREACHABLE, env, label(env) + " 게이트웨이에 연결할 수 없습니다.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GatewayException(Kind.GATEWAY_UNREACHABLE, env, label(env) + " 게이트웨이 호출이 중단되었습니다.", e);
        }

        int status = response.statusCode();
        if (status == 401 || status == 403) {
            log.warn("APISIX [{}] {} {} → HTTP {} (Admin 키 확인 필요)", env.key(), method, uri, status);
            throw new GatewayException(Kind.GATEWAY_AUTH, env,
                    label(env) + " 게이트웨이 인증에 실패했습니다. 포털 관리자에게 Admin 키 확인을 요청하세요.");
        }
        if (status == 404) {
            throw new GatewayException(Kind.NOT_FOUND, env, "게이트웨이에 대상이 없습니다. 이미 삭제되었을 수 있습니다.");
        }
        if (status == 400 || status == 409 || status == 422) {
            String detail = errorDetail(response.body());
            log.warn("APISIX [{}] {} {} → HTTP {} {}", env.key(), method, uri, status, detail);
            throw new GatewayException(Kind.GATEWAY_REJECTED, env,
                    "게이트웨이가 요청을 거절했습니다" + (detail.isEmpty() ? "." : ": " + detail));
        }
        if (status < 200 || status >= 300) {
            String detail = errorDetail(response.body());
            log.warn("APISIX [{}] {} {} → HTTP {} {}", env.key(), method, uri, status, detail);
            throw new GatewayException(Kind.GATEWAY_ERROR, env,
                    label(env) + " 게이트웨이 오류입니다. (HTTP " + status + ")" + (detail.isEmpty() ? "" : " " + detail));
        }

        String version = serverVersion(response.headers().firstValue("Server").orElse(null));
        String text = response.body();
        if (text == null || text.isBlank()) {
            return new Response(objectMapper.createObjectNode(), version);
        }
        try {
            return new Response(objectMapper.readTree(text), version);
        } catch (JsonProcessingException e) {
            throw new GatewayException(Kind.GATEWAY_ERROR, env, label(env) + " 게이트웨이 응답이 JSON 형식이 아닙니다.", e);
        }
    }

    /** {@code config.rs admin_base} 와 같은 규칙: 스킴이 없으면 https, 끝의 '/' 와 '/apisix/admin' 은 흡수. */
    static String adminBase(String baseUrl) {
        String b = baseUrl.trim();
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        if (!b.startsWith("http://") && !b.startsWith("https://")) {
            b = "https://" + b;
        }
        if (b.endsWith("/apisix/admin")) {
            b = b.substring(0, b.length() - "/apisix/admin".length());
        }
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        return b + "/apisix/admin";
    }

    /** {@code Server: APISIX/3.9.1} → {@code 3.9.1} */
    static String serverVersion(String serverHeader) {
        if (serverHeader == null) {
            return null;
        }
        String h = serverHeader.trim();
        int slash = h.indexOf('/');
        if (h.regionMatches(true, 0, "APISIX", 0, 6) && slash > 0 && slash < h.length() - 1) {
            return h.substring(slash + 1).trim();
        }
        return null;
    }

    /** APISIX 실패 응답 {@code {"error_msg": "..."}} 에서 사유를 뽑는다. */
    private String errorDetail(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            JsonNode n = objectMapper.readTree(body);
            JsonNode m = n.has("error_msg") ? n.get("error_msg") : n.get("message");
            if (m != null && m.isTextual()) {
                return m.asText();
            }
        } catch (JsonProcessingException ignored) {
            // 본문이 JSON 이 아니면 앞부분만 쓴다
        }
        String t = body.trim();
        return t.length() > 200 ? t.substring(0, 200) : t;
    }

    private String label(GatewayEnv env) {
        return properties.label(env);
    }
}

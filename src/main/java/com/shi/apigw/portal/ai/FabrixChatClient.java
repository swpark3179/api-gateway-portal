package com.shi.apigw.portal.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Iterator;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Samsung FabriX Chat API 호출 (FabrixSample2 의 fabrix/client.py · convert.py 를 Java 로 옮긴 것).
 *
 * <pre>
 *   POST {endpoint}/{prefix}/messages
 *     x-fabrix-client: &lt;client key&gt;
 *     x-openapi-token: Bearer &lt;token&gt;          (Authorization 헤더는 보내지 않는다)
 *     {"modelIds":[GUID], "contents":[user, assistant, …, user], "systemPrompt", "llmConfig", "isStream": true}
 * </pre>
 *
 * <ul>
 *   <li><b>사내 프록시를 거치면 응답이 오지 않는다</b> — 항상 직접 연결(NO_PROXY)</li>
 *   <li>스트림은 {@code data: {json}} 줄만 오고(snake_case), {@code [DONE]} 없이 끊긴다.
 *       {@code finish_reason} 이 있거나 {@code response_code=R20000} 이면 끝이다.</li>
 *   <li>HTTP 200 이어도 본문 status 가 ERROR / FILTER_INVALID 일 수 있다</li>
 *   <li>THINK 이벤트는 추론 토큰이라 답변에 섞지 않는다</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "portal.ai.mock", havingValue = "false", matchIfMissing = true)
public class FabrixChatClient implements AiChatClient {

    private static final Logger log = LoggerFactory.getLogger(FabrixChatClient.class);

    private final AiProperties props;
    private final ObjectMapper mapper;
    private final HttpClient http;

    public FabrixChatClient(AiProperties props, ObjectMapper mapper) {
        this.props = props;
        this.mapper = mapper;
        this.http = HttpClient.newBuilder()
                .proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(props.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public String stream(ChatRequest request, Listener listener) {
        if (!props.configured()) {
            throw new AiException("NOT_CONFIGURED", "AI 설정(portal.ai.endpoint-url · client-key · openapi-token)이 없습니다.");
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(messagesUrl()))
                .timeout(props.timeout())
                .header("x-fabrix-client", props.clientKey().trim())
                .header("x-openapi-token", bearer(props.openapiToken()))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream, application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body(request), StandardCharsets.UTF_8))
                .build();

        HttpResponse<Stream<String>> res;
        try {
            res = http.send(req, HttpResponse.BodyHandlers.ofLines());
        } catch (HttpTimeoutException e) {
            throw new AiException("TIMEOUT", "AI 응답이 없습니다 (시간 초과). 잠시 후 다시 시도하세요.");
        } catch (IOException e) {
            log.warn("FabriX 연결 실패: {}", e.toString());
            throw new AiException("UNREACHABLE", "AI 서버(FabriX)에 연결하지 못했습니다. 포털 서버에서 FabriX 주소로 직접 나갈 수 있는지 확인하세요.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiException("ERROR", "AI 요청이 중단되었습니다.");
        }

        try (Stream<String> lines = res.body()) {
            if (res.statusCode() >= 400) {
                String text = lines.limit(200).collect(Collectors.joining("\n"));
                throw httpError(res.statusCode(), text);
            }
            String type = res.headers().firstValue("content-type").orElse("").toLowerCase(Locale.ROOT);
            if (!type.contains("text/event-stream")) {
                // 스트림을 요청했는데 JSON 이 오면 비스트림 응답처럼 읽는다 (오류 응답이 대부분)
                return single(lines.collect(Collectors.joining("\n")), listener);
            }
            return readStream(lines.iterator(), listener);
        }
    }

    private String readStream(Iterator<String> it, Listener listener) {
        Instant deadline = Instant.now().plus(props.timeout());
        while (it.hasNext()) {
            if (listener.cancelled()) {
                return "cancelled";
            }
            if (Instant.now().isAfter(deadline)) {
                throw new AiException("TIMEOUT", "AI 응답이 너무 오래 걸려 중단했습니다.");
            }
            String line = it.next().strip();
            if (!line.startsWith("data:")) {
                continue;
            }
            String payload = line.substring(5).strip();
            if (payload.isEmpty()) {
                continue;
            }
            if (payload.equals("[DONE]")) {
                return "stop";
            }
            JsonNode ev;
            try {
                ev = mapper.readTree(payload);
            } catch (IOException e) {
                continue;
            }
            String status = ev.path("status").asText("");
            if (status.equals("ERROR")) {
                throw modelError(ev.path("response_code").asText(""), ev.path("content").asText(""));
            }
            if (status.equals("FILTER_INVALID")) {
                throw filtered(ev.path("filter_block_reason"));
            }
            String event = ev.path("event_status").asText("");
            String text = ev.hasNonNull("content") ? ev.get("content").asText("") : "";
            if (event.equals("THINK")) {
                listener.onThinking();
            } else if (event.equals("CHUNK") && !text.isEmpty()) {
                listener.onDelta(text);
            }
            if (ev.hasNonNull("finish_reason")) {
                return ev.get("finish_reason").asText("stop");
            }
            if ("R20000".equals(ev.path("response_code").asText(""))) {
                return "stop";
            }
        }
        if (listener.cancelled()) {
            return "cancelled";
        }
        throw new AiException("ERROR", "AI 응답이 중간에 끊겼습니다. 다시 시도하세요.");
    }

    /** 비스트림 형식(camelCase) 응답 하나 */
    private String single(String text, Listener listener) {
        JsonNode raw;
        try {
            raw = mapper.readTree(text);
        } catch (IOException e) {
            throw new AiException("ERROR", "AI 응답을 읽지 못했습니다.");
        }
        if (raw == null || raw.isNull()) {
            throw new AiException("ERROR", "AI 가 빈 응답을 돌려주었습니다 (모델 ID 를 확인하세요).");
        }
        String status = raw.path("status").asText("");
        if (status.equals("ERROR")) {
            throw modelError(raw.path("responseCode").asText(""), raw.path("content").asText(""));
        }
        if (status.equals("FILTER_INVALID")) {
            throw filtered(raw.path("filterBlockReason"));
        }
        String content = raw.path("content").asText("");
        if (content.isEmpty()) {
            throw new AiException("ERROR", "AI 가 빈 답변을 돌려주었습니다.");
        }
        listener.onDelta(content);
        return raw.hasNonNull("finishReason") ? raw.get("finishReason").asText("stop") : "stop";
    }

    String body(ChatRequest r) {
        ObjectNode body = mapper.createObjectNode();
        body.putArray("modelIds").add(r.modelId());
        ArrayNode contents = body.putArray("contents");
        r.contents().forEach(contents::add);
        if (r.systemPrompt() != null && !r.systemPrompt().isBlank()) {
            body.put("systemPrompt", r.systemPrompt());
        }
        body.putObject("llmConfig")
                .put("max_new_tokens", Math.max(1024, r.maxNewTokens()))
                .put("temperature", r.temperature());
        body.put("isStream", true); // 빠뜨리면 FabriX 는 SSE 로 답한다 — 항상 명시
        try {
            return mapper.writeValueAsString(body);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    String messagesUrl() {
        String base = props.endpointUrl().trim().replaceAll("/+$", "");
        String prefix = props.prefixPath() == null ? "" : props.prefixPath().trim().replaceAll("^/+|/+$", "");
        return base + (prefix.isEmpty() ? "" : "/" + prefix) + "/messages";
    }

    static String bearer(String token) {
        String t = token.trim();
        return t.regionMatches(true, 0, "Bearer ", 0, 7) ? t : "Bearer " + t;
    }

    private AiException httpError(int status, String body) {
        // 본문은 로그에만 (토큰 일부가 섞일 수 있어 화면에는 내보내지 않는다)
        log.warn("FabriX HTTP {}: {}", status, body.length() > 500 ? body.substring(0, 500) : body);
        if (status == 401 || status == 403) {
            String hint = body.contains("OIDC-TOKEN") ? "x-fabrix-client 키가 만료되었거나 올바르지 않습니다."
                    : "openapi-token 이 올바르지 않습니다.";
            return new AiException("AUTH", "FabriX 인증 실패 (HTTP " + status + "): " + hint + " 포털 관리자에게 AI 키 갱신을 요청하세요.");
        }
        if (status == 404) {
            return new AiException("ERROR", "FabriX 주소 또는 모델 ID 가 올바르지 않습니다 (HTTP 404).");
        }
        if (status == 429) {
            return new AiException("RATE_LIMIT", "FabriX 호출 한도를 넘었습니다. 잠시 후 다시 시도하세요.");
        }
        if (status == 400 || status == 422) {
            return new AiException("ERROR", "FabriX 가 요청을 거절했습니다 (HTTP " + status + ").");
        }
        return new AiException("ERROR", "FabriX 서버 오류 (HTTP " + status + "). 잠시 후 다시 시도하세요.");
    }

    private static AiException modelError(String code, String content) {
        String msg = content == null || content.isBlank() ? "" : " " + (content.length() > 200 ? content.substring(0, 200) : content);
        return new AiException("ERROR", "AI 모델 오류" + (code.isBlank() ? "" : " (" + code + ")") + "." + msg);
    }

    private static AiException filtered(JsonNode reason) {
        String ko = reason == null ? "" : reason.path("ko").asText("");
        String en = reason == null ? "" : reason.path("en").asText("");
        String why = !ko.isBlank() ? ko : en;
        return new AiException("FILTER", "FabriX 콘텐츠 필터에 걸려 답변하지 않았습니다" + (why.isBlank() ? "." : ": " + why)
                + " 질문이나 첨부한 설정에 개인정보·비밀값처럼 보이는 값이 있는지 확인하세요.");
    }
}

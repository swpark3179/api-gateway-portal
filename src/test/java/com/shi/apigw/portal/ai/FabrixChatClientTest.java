package com.shi.apigw.portal.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * FabriX Chat API 클라이언트 — 로컬 HTTP 서버로 FabrixSample2 의 캡처 응답 모양을 흉내 낸다
 * (헤더, isStream 명시, SSE 이벤트 순서, THINK 분리, [DONE] 없음, 200 안의 ERROR/FILTER_INVALID, 401).
 */
class FabrixChatClientTest {

    final ObjectMapper mapper = new ObjectMapper();
    HttpServer server;
    final AtomicReference<String> requestBody = new AtomicReference<>();
    final AtomicReference<String> clientHeader = new AtomicReference<>();
    final AtomicReference<String> tokenHeader = new AtomicReference<>();
    final AtomicReference<String> authHeader = new AtomicReference<>();
    volatile int status = 200;
    volatile String contentType = "text/event-stream; charset=utf-8";
    volatile String response = "";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/sds/trial/api-chat/openapi/chat/v1/messages", ex -> {
            requestBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            clientHeader.set(ex.getRequestHeaders().getFirst("x-fabrix-client"));
            tokenHeader.set(ex.getRequestHeaders().getFirst("x-openapi-token"));
            authHeader.set(ex.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", contentType);
            ex.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    FabrixChatClient client() {
        AiProperties p = new AiProperties(false, "http://127.0.0.1:" + server.getAddress().getPort() + "/sds/trial/api-chat/",
                "client-jwt", "token-jwt", "/openapi/chat/v1/", "model-guid", "기본", "", "고급", 512, 0.4,
                Duration.ofSeconds(10), Duration.ofSeconds(2), 1000, 40000, 2);
        return new FabrixChatClient(p, mapper);
    }

    static String sse(String... events) {
        StringBuilder sb = new StringBuilder();
        for (String e : events) {
            sb.append("data: ").append(e).append("\n\n");
        }
        return sb.toString();
    }

    record Collected(List<String> deltas, int thinking) {
    }

    Collected run(FabrixChatClient c, List<String> contents) {
        List<String> deltas = new ArrayList<>();
        int[] thinking = {0};
        c.stream(new AiChatClient.ChatRequest("model-guid", "시스템", contents, 512, 0.4), new AiChatClient.Listener() {
            @Override
            public void onThinking() {
                thinking[0]++;
            }

            @Override
            public void onDelta(String text) {
                deltas.add(text);
            }
        });
        return new Collected(deltas, thinking[0]);
    }

    @Test
    @DisplayName("스트림: 헤더(Bearer 보정, Authorization 없음), isStream 명시, THINK 는 답변에 섞지 않고 finish_reason 에서 끝")
    void streams() throws Exception {
        response = sse(
                "{\"event_status\":\"CHUNK\",\"content\":\"\",\"status\":\"SUCCESS\"}",
                "{\"event_status\":\"REQUEST_ANALYSIS\",\"content\":null}",
                "{\"event_status\":\"FINAL_ANSWER\",\"content\":null}",
                "{\"event_status\":\"THINK\",\"content\":\"생각…\"}",
                "{\"event_status\":\"CHUNK\",\"content\":\"안녕\"}",
                "{\"event_status\":\"CHUNK\",\"content\":\"하세요\"}",
                "{\"event_status\":\"CHUNK\",\"content\":\"\",\"finish_reason\":\"stop\",\"response_code\":\"R20000\"}",
                "{\"event_status\":\"CHUNK\",\"content\":\"끝난 뒤 조각은 무시\"}");
        Collected got = run(client(), List.of("안녕?"));
        assertThat(String.join("", got.deltas())).isEqualTo("안녕하세요");
        assertThat(got.thinking()).isEqualTo(1);

        assertThat(clientHeader.get()).isEqualTo("client-jwt");
        assertThat(tokenHeader.get()).isEqualTo("Bearer token-jwt");
        assertThat(authHeader.get()).isNull();
        JsonNode body = mapper.readTree(requestBody.get());
        assertThat(body.path("modelIds").get(0).asText()).isEqualTo("model-guid");
        assertThat(body.path("isStream").asBoolean()).isTrue();
        assertThat(body.path("systemPrompt").asText()).isEqualTo("시스템");
        assertThat(body.path("llmConfig").path("max_new_tokens").asInt()).isEqualTo(1024); // 1024 미만은 올린다
    }

    @Test
    @DisplayName("200 이어도 status ERROR · FILTER_INVALID 는 실패, 끝 표시 없이 끊기면 실패, 401 은 키 안내")
    void failures() {
        response = sse("{\"status\":\"FILTER_INVALID\",\"content\":\"차단\",\"filter_block_reason\":{\"ko\":\"개인정보\"}}");
        assertThatThrownBy(() -> run(client(), List.of("x"))).isInstanceOfSatisfying(AiException.class,
                e -> assertThat(e.code()).isEqualTo("FILTER")).hasMessageContaining("개인정보");

        response = sse("{\"status\":\"ERROR\",\"response_code\":\"R50000\",\"content\":\"llm config validation\"}");
        assertThatThrownBy(() -> run(client(), List.of("x"))).isInstanceOf(AiException.class).hasMessageContaining("R50000");

        response = sse("{\"event_status\":\"CHUNK\",\"content\":\"반쯤\"}");
        assertThatThrownBy(() -> run(client(), List.of("x"))).isInstanceOf(AiException.class).hasMessageContaining("끊겼");

        status = 401;
        contentType = "application/json";
        response = "{\"statusCode\":401,\"code\":\"OIDC-TOKEN-17\",\"message\":\"expired\"}";
        assertThatThrownBy(() -> run(client(), List.of("x"))).isInstanceOfSatisfying(AiException.class,
                e -> assertThat(e.code()).isEqualTo("AUTH")).hasMessageContaining("x-fabrix-client");
    }

    @Test
    @DisplayName("스트림을 요청했는데 JSON(비스트림 형식)이 오면 content 를 한 번에 돌려준다")
    void jsonFallback() {
        contentType = "application/json";
        response = "{\"content\":\"한 번에\",\"status\":\"SUCCESS\",\"finishReason\":\"stop\"}";
        assertThat(run(client(), List.of("x")).deltas()).containsExactly("한 번에");
    }
}

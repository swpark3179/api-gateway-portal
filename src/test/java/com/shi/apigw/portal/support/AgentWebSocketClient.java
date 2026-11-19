package com.shi.apigw.portal.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/**
 * 테스트용 최소 WebSocket 클라이언트: 메시지 1개를 보내고 응답 1개를 받는다. (JDK 11+ 내장 HttpClient 사용)
 */
public final class AgentWebSocketClient {

    private AgentWebSocketClient() {
    }

    public static String request(HttpClient client, URI uri, String message, Duration timeout) throws Exception {
        CompletableFuture<String> response = new CompletableFuture<>();
        StringBuilder buffer = new StringBuilder();

        WebSocket.Listener listener = new WebSocket.Listener() {
            @Override
            public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                buffer.append(data);
                if (last) {
                    response.complete(buffer.toString());
                }
                webSocket.request(1);
                return null;
            }

            @Override
            public void onError(WebSocket webSocket, Throwable error) {
                response.completeExceptionally(error);
            }

            @Override
            public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                response.completeExceptionally(
                        new IllegalStateException("closed before response: " + statusCode + " " + reason));
                return null;
            }
        };

        WebSocket webSocket = client.newWebSocketBuilder()
                .connectTimeout(timeout)
                .buildAsync(uri, listener)
                .get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        try {
            webSocket.sendText(message, true);
            return response.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } finally {
            webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "").exceptionally(e -> null);
        }
    }

    /** 레거시 ssoLogin.js 와 동일한 요청 메시지 */
    public static String getKnoxSsoRequest(String systemId) {
        return "{\"rqtype\":\"getknoxsso\",\"token\":\"\",\"data\":\"" + systemId + "\"}";
    }
}

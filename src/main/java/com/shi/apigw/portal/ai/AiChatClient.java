package com.shi.apigw.portal.ai;

import java.util.List;

/** LLM 호출 (실제: {@link FabrixChatClient}, mock 프로필: {@link MockAiChatClient}). */
public interface AiChatClient {

    /**
     * 스트리밍으로 답변을 받는다. 조각이 올 때마다 listener 를 부르고, 끝나면 finish reason 을 돌려준다.
     *
     * @return "stop" · "length" · "content_filter" 등
     * @throws AiException 호출 실패 (메시지는 화면에 그대로 보여도 되는 문장)
     */
    String stream(ChatRequest request, Listener listener);

    /**
     * @param contents 대화 [user, assistant, …, user] — 마지막이 이번 질문 (FabriX contents 형식)
     */
    record ChatRequest(String modelId, String systemPrompt, List<String> contents, int maxNewTokens,
                       double temperature) {
    }

    interface Listener {
        /** 모델이 생각 중(추론 토큰) — 화면에 '생각 중' 표시만 한다 */
        void onThinking();

        /** 답변 조각 */
        void onDelta(String text);

        /** 사용자가 창을 닫는 등으로 더 받을 필요가 없으면 true — 읽기를 멈춘다 */
        default boolean cancelled() {
            return false;
        }
    }
}

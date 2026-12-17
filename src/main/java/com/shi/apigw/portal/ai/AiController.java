package com.shi.apigw.portal.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.web.ApiException;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * AI API. 로그인한 사용자 누구나 쓸 수 있다. 조회 · 수정 · 등록은 그때마다 그 사용자의 권한을 확인한다. 삭제는 없다.
 *
 * <pre>
 *   GET  /api/ai/status           설정 여부 + 고를 수 있는 모델
 *   POST /api/ai/chat             {messages, model, env, context?} → text/event-stream
 *        event: context {label} · notice {message} · wiki {pages:[{slug,title}]} · thinking {} · delta {text}
 *               lookup {kind, env, id, label, status, message}   AI 의 조회 요청을 권한 확인 후 처리한 결과
 *               blocked {message}                                질문·답변에 삭제 API 호출이 있어 차단 (답변 버림)
 *               done {finishReason, messageId}                   messageId 로 FAQ 등록
 *               error {code, message}
 *   POST /api/ai/actions/preview  AI 제안(수정·등록) 미리보기 — 권한이 없으면 allowed=false 와 안내
 *   POST /api/ai/actions/apply    저장 — 권한을 다시 확인하고 최신 원본에 적용
 * </pre>
 *
 * 한 사용자가 동시에 여러 답변을 받지 않게 한다 (FabriX 호출량 보호).
 */
@RestController
@RequestMapping("/api/ai")
public class AiController {

    private static final Logger log = LoggerFactory.getLogger(AiController.class);
    static final int MAX_VIEWS_PER_ROUND = 5;
    /** 답변 끝부분 몇 글자를 보고 삭제 구문을 찾는가 (여러 줄 curl 도 걸리게) */
    static final int GUARD_WINDOW = 800;

    private final AiService service;
    private final AiChatClient client;
    private final AiActionService actions;
    private final AiAnswerStore answers;
    private final AiProperties props;
    private final ObjectMapper mapper;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Set<Long> inflight = ConcurrentHashMap.newKeySet();

    public AiController(AiService service, AiChatClient client, AiActionService actions, AiAnswerStore answers,
                        AiProperties props, ObjectMapper mapper) {
        this.service = service;
        this.client = client;
        this.actions = actions;
        this.answers = answers;
        this.props = props;
        this.mapper = mapper;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    @GetMapping("/status")
    public Status status() {
        List<Model> models = new ArrayList<>();
        if (props.configured()) {
            models.add(new Model("default", props.defaultModelLabel()));
            if (AiProperties.notBlank(props.complexModelId())) {
                models.add(new Model("complex", props.complexModelLabel()));
            }
        }
        return new Status(props.configured(), props.mock(), models);
    }

    @PostMapping("/chat")
    public SseEmitter chat(@RequestBody AiService.ChatBody body, @AuthenticationPrincipal PortalPrincipal me) {
        AiService.Prepared prepared = service.prepare(me, body); // 대화 형식 오류는 여기서 JSON 오류로 끝난다
        if (!inflight.add(me.userId())) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_BUSY", "이전 질문의 답변을 받는 중입니다. 끝난 뒤 다시 보내세요.");
        }
        log.info("AI chat: user={}, model={}, messages={}, env={}, context={}", me.loginId(),
                body.model() == null ? "default" : body.model(), prepared.request().contents().size(), body.env(),
                prepared.contextLabel());

        SseEmitter emitter = new SseEmitter(props.timeout().toMillis() * (props.maxLookupRounds() + 1) + 30_000);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        emitter.onTimeout(() -> cancelled.set(true));
        emitter.onError(e -> cancelled.set(true));
        try {
            executor.execute(() -> run(me, prepared, emitter, cancelled));
        } catch (RuntimeException e) {
            inflight.remove(me.userId());
            throw e;
        }
        return emitter;
    }

    @PostMapping("/actions/preview")
    public AiActionService.Preview preview(@RequestBody AiActionService.ActionRequest body,
                                           @AuthenticationPrincipal PortalPrincipal me) {
        return actions.preview(me, body);
    }

    @PostMapping("/actions/apply")
    public AiActionService.Applied apply(@RequestBody AiActionService.ActionRequest body,
                                         @AuthenticationPrincipal PortalPrincipal me) {
        return actions.apply(me, body);
    }

    // ------------------------------------------------------------------------------------------

    private void run(PortalPrincipal me, AiService.Prepared prepared, SseEmitter emitter, AtomicBoolean cancelled) {
        try {
            List<String> contents = new ArrayList<>(prepared.request().contents());
            String question = contents.get(contents.size() - 1);
            if (AiDeleteGuard.detect(question)) {
                log.warn("AI chat blocked (question has delete API call): user={}", me.loginId());
                send(emitter, cancelled, "blocked", Map.of("message", AiDeleteGuard.MESSAGE));
                emitter.complete();
                return;
            }
            if (prepared.contextLabel() != null) {
                send(emitter, cancelled, "context", Map.of("label", prepared.contextLabel()));
            }
            for (String n : prepared.notices()) {
                send(emitter, cancelled, "notice", Map.of("message", n));
            }
            if (!prepared.wikiPages().isEmpty()) {
                send(emitter, cancelled, "wiki", Map.of("pages", prepared.wikiPages()));
            }

            StringBuilder answer = new StringBuilder();
            Set<String> seen = new HashSet<>();
            String finish = "stop";
            AtomicBoolean thinkingSent = new AtomicBoolean(false);
            for (int round = 0; round <= props.maxLookupRounds(); round++) {
                StringBuilder roundText = new StringBuilder();
                AtomicBoolean blocked = new AtomicBoolean(false);
                if (round > 0) {
                    send(emitter, cancelled, "delta", Map.of("text", "\n\n"));
                    answer.append("\n\n");
                }
                AiChatClient.ChatRequest req = new AiChatClient.ChatRequest(prepared.request().modelId(),
                        prepared.request().systemPrompt(), List.copyOf(contents), prepared.request().maxNewTokens(),
                        prepared.request().temperature());
                finish = client.stream(req, new AiChatClient.Listener() {
                    @Override
                    public void onThinking() {
                        if (thinkingSent.compareAndSet(false, true)) {
                            send(emitter, cancelled, "thinking", Map.of());
                        }
                    }

                    @Override
                    public void onDelta(String text) {
                        if (blocked.get()) {
                            return;
                        }
                        roundText.append(text);
                        String all = answer + roundText.toString();
                        if (AiDeleteGuard.detect(all.substring(Math.max(0, all.length() - GUARD_WINDOW)))) {
                            blocked.set(true); // 이 조각부터 화면에 보내지 않는다
                            return;
                        }
                        send(emitter, cancelled, "delta", Map.of("text", text));
                    }

                    @Override
                    public boolean cancelled() {
                        return cancelled.get() || blocked.get();
                    }
                });
                if (blocked.get()) {
                    log.warn("AI answer blocked (delete API call in answer): user={}", me.loginId());
                    send(emitter, cancelled, "blocked", Map.of("message", AiDeleteGuard.MESSAGE));
                    emitter.complete();
                    return;
                }
                answer.append(roundText);
                if (round == props.maxLookupRounds() || cancelled.get()) {
                    break;
                }
                List<AiActions.ViewRef> views = AiActions.views(roundText.toString(), mapper, seen, MAX_VIEWS_PER_ROUND);
                if (views.isEmpty()) {
                    break;
                }
                StringBuilder results = new StringBuilder("[포털 조회 결과] 포털이 사용자 권한을 확인하고 처리했다. 비밀값은 *** 로 가렸다.\n");
                for (AiActions.ViewRef v : views) {
                    seen.add(v.key());
                    AiService.Lookup l = service.lookup(me, v.target(), v.env(), v.id());
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("kind", v.target().key());
                    ev.put("env", v.env());
                    ev.put("id", v.id());
                    ev.put("label", l.label());
                    ev.put("status", l.status());
                    ev.put("message", l.message());
                    send(emitter, cancelled, "lookup", ev);
                    results.append("\n- ").append(l.label()).append(": ");
                    switch (l.status()) {
                        case "ok" -> results.append("조회함\n```json\n").append(l.json()).append("\n```\n");
                        case "denied" -> results.append("권한 없음 — ").append(l.message())
                                .append(" 이 값은 추측하지 말고, 필요한 권한을 사용자에게 친절하게 안내하라.\n");
                        default -> results.append(l.message()).append('\n');
                    }
                }
                results.append("\n위 결과로 앞의 답변에 이어서 사용자의 질문에 답하라. 이미 쓴 내용은 되풀이하지 말고, 같은 조회를 다시 요청하지 마라.");
                contents.add(roundText.toString().isBlank() ? "(조회 요청)" : roundText.toString());
                contents.add(results.toString());
            }
            String messageId = answer.toString().isBlank() ? ""
                    : answers.put(me.userId(), prepared.request().contents(), answer.toString(), prepared.modelLabel());
            send(emitter, cancelled, "done", Map.of("finishReason", finish == null ? "stop" : finish, "messageId", messageId));
            emitter.complete();
        } catch (AiException e) {
            log.warn("AI chat failed: code={}, message={}", e.code(), e.getMessage());
            send(emitter, cancelled, "error", Map.of("code", e.code(), "message", e.getMessage()));
            emitter.complete();
        } catch (RuntimeException e) {
            log.error("AI chat failed", e);
            send(emitter, cancelled, "error", Map.of("code", "ERROR", "message", "AI 답변 중 오류가 발생했습니다."));
            emitter.complete();
        } finally {
            inflight.remove(me.userId());
        }
    }

    private static void send(SseEmitter emitter, AtomicBoolean cancelled, String name, Object data) {
        if (cancelled.get()) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            cancelled.set(true); // 브라우저가 끊었다 — FabriX 스트림 읽기도 멈춘다
        }
    }

    /** @param mock 가짜 AI (mock 프로필) */
    public record Status(boolean enabled, boolean mock, List<Model> models) {
    }

    public record Model(String key, String label) {
    }
}

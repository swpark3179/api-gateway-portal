package com.shi.apigw.portal.ai;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 포털이 직접 받은 AI 답변의 짧은 보관소 — FAQ 등록은 여기 있는 답변으로만 한다 (화면이 보낸 글을 믿지 않는다).
 * 사용자마다 최근 50건, 12시간. 메모리에만 두므로 서버를 다시 띄우면 비워진다. 차단·실패한 답변은 넣지 않는다.
 */
@Component
public class AiAnswerStore {

    static final int PER_USER = 50;
    static final Duration TTL = Duration.ofHours(12);

    private final Map<Long, LinkedHashMap<String, Entry>> byUser = new ConcurrentHashMap<>();
    private final Clock clock;

    public AiAnswerStore(Clock clock) {
        this.clock = clock;
    }

    /**
     * @param contents FabriX 로 보낸 대화 [user, assistant, …, user(질문)]
     * @param answer   최종 답변 (조회 라운드를 거쳤으면 이어 붙인 전체)
     */
    public record Entry(String id, Long userId, List<String> contents, String answer, String model, Instant at) {
    }

    public String put(Long userId, List<String> contents, String answer, String model) {
        String id = UUID.randomUUID().toString();
        LinkedHashMap<String, Entry> m = byUser.computeIfAbsent(userId, k -> new LinkedHashMap<>());
        synchronized (m) {
            m.put(id, new Entry(id, userId, List.copyOf(contents), answer, model, clock.instant()));
            while (m.size() > PER_USER) {
                m.remove(m.keySet().iterator().next());
            }
        }
        return id;
    }

    /** 본인이 받은 답변만 */
    public Optional<Entry> get(Long userId, String id) {
        LinkedHashMap<String, Entry> m = byUser.get(userId);
        if (m == null || id == null) {
            return Optional.empty();
        }
        synchronized (m) {
            Entry e = m.get(id);
            if (e == null || e.at().plus(TTL).isBefore(clock.instant())) {
                return Optional.empty();
            }
            return Optional.of(e);
        }
    }
}

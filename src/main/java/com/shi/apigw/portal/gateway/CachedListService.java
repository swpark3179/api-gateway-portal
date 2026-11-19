package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * 환경별 게이트웨이 목록 조회 + 짧은 메모리 캐시 (Consumer · Route 공용).
 *
 * <p>포털은 여러 사람이 동시에 쓰므로 화면을 열 때마다 게이트웨이를 부르지 않는다.
 * <ul>
 *   <li>일반 조회: {@code cache-ttl}(기본 30초) 안이면 캐시를 돌려준다</li>
 *   <li>새로고침: 캐시를 우회하지만, 마지막 조회 후 {@code min-refresh-interval}(기본 5초)이 지나지 않았으면 캐시를 돌려준다</li>
 *   <li>같은 환경의 동시 조회는 한 번만 게이트웨이를 부른다</li>
 * </ul>
 * 실패는 캐시하지 않는다.
 */
public abstract class CachedListService<T> {

    private final ApisixGateway gateway;
    private final String path;
    private final Function<JsonNode, T> mapper;
    private final Duration cacheTtl;
    private final Duration minRefreshInterval;
    private final Clock clock;
    private final Map<GatewayEnv, Snapshot<T>> cache = new ConcurrentHashMap<>();
    private final Map<GatewayEnv, Object> locks = new EnumMap<>(GatewayEnv.class);

    protected CachedListService(ApisixGateway gateway, String path, Function<JsonNode, T> mapper,
                                Duration cacheTtl, Duration minRefreshInterval, Clock clock) {
        this.gateway = gateway;
        this.path = path;
        this.mapper = mapper;
        this.cacheTtl = cacheTtl;
        this.minRefreshInterval = minRefreshInterval;
        this.clock = clock;
        for (GatewayEnv env : GatewayEnv.values()) {
            locks.put(env, new Object());
        }
    }

    /**
     * @param refresh true 면 캐시를 우회한다 (최소 간격 안이면 캐시)
     * @throws GatewayException 게이트웨이 호출 실패
     */
    public Snapshot<T> list(GatewayEnv env, boolean refresh) {
        Snapshot<T> cached = fresh(env, refresh);
        if (cached != null) {
            return cached;
        }
        synchronized (locks.get(env)) {
            cached = fresh(env, refresh);
            if (cached != null) {
                return cached;
            }
            ApisixGateway.Response response = gateway.get(env, path);
            List<T> items = ConsumerMapper.extractList(response.body()).stream().map(mapper).toList();
            Snapshot<T> snapshot = new Snapshot<>(env, clock.instant(), response.version(), items);
            cache.put(env, snapshot);
            return snapshot;
        }
    }

    /** 이 환경의 캐시를 버린다 (포털에서 저장·삭제했을 때) */
    public void evict(GatewayEnv env) {
        cache.remove(env);
    }

    private Snapshot<T> fresh(GatewayEnv env, boolean refresh) {
        Snapshot<T> s = cache.get(env);
        if (s == null) {
            return null;
        }
        Duration age = Duration.between(s.fetchedAt(), clock.instant());
        return age.compareTo(refresh ? minRefreshInterval : cacheTtl) < 0 ? s : null;
    }

    /**
     * @param fetchedAt      게이트웨이에서 받아 온 시각
     * @param gatewayVersion APISIX 버전 (Server 헤더, 없으면 null)
     */
    public record Snapshot<T>(GatewayEnv env, Instant fetchedAt, String gatewayVersion, List<T> items) {
    }
}

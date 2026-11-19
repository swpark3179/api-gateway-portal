package com.shi.apigw.portal.gateway;

import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** 환경별 Route 목록 (플러그인 원본을 뺀 요약) + 짧은 캐시. 규칙은 {@link CachedListService}. */
@Service
public class RouteService extends CachedListService<RouteSummary> {

    @Autowired
    public RouteService(ApisixGateway gateway, GatewayProperties properties) {
        this(gateway, properties.cacheTtl(), properties.minRefreshInterval(), Clock.systemUTC());
    }

    RouteService(ApisixGateway gateway, Duration cacheTtl, Duration minRefreshInterval, Clock clock) {
        super(gateway, "routes", RouteMapper::toSummary, cacheTtl, minRefreshInterval, clock);
    }
}

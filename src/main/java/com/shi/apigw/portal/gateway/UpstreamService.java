package com.shi.apigw.portal.gateway;

import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** 환경별 Upstream 목록 요약 + 짧은 캐시. 규칙은 {@link CachedListService}. */
@Service
public class UpstreamService extends CachedListService<UpstreamSummary> {

    @Autowired
    public UpstreamService(ApisixGateway gateway, GatewayProperties properties) {
        this(gateway, properties.cacheTtl(), properties.minRefreshInterval(), Clock.systemUTC());
    }

    UpstreamService(ApisixGateway gateway, Duration cacheTtl, Duration minRefreshInterval, Clock clock) {
        super(gateway, "upstreams", UpstreamSummary::of, cacheTtl, minRefreshInterval, clock);
    }
}

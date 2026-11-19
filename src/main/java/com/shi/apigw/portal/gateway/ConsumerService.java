package com.shi.apigw.portal.gateway;

import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** 환경별 Consumer 목록 (인증 정보를 뺀 요약) + 짧은 캐시. 규칙은 {@link CachedListService}. */
@Service
public class ConsumerService extends CachedListService<ConsumerSummary> {

    @Autowired
    public ConsumerService(ApisixGateway gateway, GatewayProperties properties) {
        this(gateway, properties.cacheTtl(), properties.minRefreshInterval(), Clock.systemUTC());
    }

    ConsumerService(ApisixGateway gateway, Duration cacheTtl, Duration minRefreshInterval, Clock clock) {
        super(gateway, "consumers", ConsumerMapper::toSummary, cacheTtl, minRefreshInterval, clock);
    }
}

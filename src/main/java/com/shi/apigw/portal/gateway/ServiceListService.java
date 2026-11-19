package com.shi.apigw.portal.gateway;

import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** 환경별 Service 목록 요약 + 짧은 캐시. 규칙은 {@link CachedListService}. */
@Service
public class ServiceListService extends CachedListService<ServiceSummary> {

    @Autowired
    public ServiceListService(ApisixGateway gateway, GatewayProperties properties) {
        this(gateway, properties.cacheTtl(), properties.minRefreshInterval(), Clock.systemUTC());
    }

    ServiceListService(ApisixGateway gateway, Duration cacheTtl, Duration minRefreshInterval, Clock clock) {
        super(gateway, "services", ServiceSummary::of, cacheTtl, minRefreshInterval, clock);
    }
}

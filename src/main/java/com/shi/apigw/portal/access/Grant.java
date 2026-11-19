package com.shi.apigw.portal.access;

import com.shi.apigw.portal.gateway.GatewayEnv;
import java.util.Comparator;

/**
 * 권한 하나 = 관리기능 × 게이트웨이 환경. JSON: {@code {"code":"CONSUMER_WRITE","env":"dev"}}
 */
public record Grant(PermissionCode code, GatewayEnv env) {

    /** 카탈로그 순서 → 환경 순서 */
    public static final Comparator<Grant> ORDER =
            Comparator.comparing(Grant::code).thenComparing(Grant::env);

    @Override
    public String toString() {
        return code.name() + "@" + env.key();
    }
}

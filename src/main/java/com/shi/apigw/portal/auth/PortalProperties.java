package com.shi.apigw.portal.auth;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 포털 설정 ({@code portal.*}). 게이트웨이 설정({@code portal.gateway.*})은
 * {@link com.shi.apigw.portal.gateway.GatewayProperties} 가 따로 읽는다.
 *
 * @param admins              관리자 Knox ID(EP_LOGINID) 목록. 대소문자 무시.
 * @param requireRegistration true 면 포털 사용자 목록에 있는 사람(과 설정 관리자)만 로그인할 수 있다.
 *                            관리자가 사용자 화면에서 Knox ID 로 먼저 등록해야 한다.
 */
@ConfigurationProperties(prefix = "portal")
public record PortalProperties(List<String> admins, @DefaultValue("true") boolean requireRegistration) {

    public PortalProperties {
        admins = admins == null ? List.of() : List.copyOf(admins);
    }
}

package com.shi.apigw.portal.sso;

import java.io.Serializable;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 세션에 저장하는 SSO 로그인 사용자.
 *
 * @param attributes 복호화된 Knox 사용자 정보 전체 (필드 목록은 docs/protocol.md §5)
 * @param loginAt    이 시스템에 로그인한 시각
 */
public record SsoUser(Map<String, String> attributes, Instant loginAt) implements Serializable {

    /** 사번 */
    public static final String EP_SABUN = "EP_SABUN";
    /** Knox 사용자 고유 ID (로그인 ID 와 다름) */
    public static final String EP_USERID = "EP_USERID";
    /** Knox 로그인 ID (메일 주소의 @ 앞부분) */
    public static final String EP_LOGINID = "EP_LOGINID";
    /** 회사 코드 */
    public static final String EP_COMPID = "EP_COMPID";
    /** 메일 주소 */
    public static final String EP_MAIL = "EP_MAIL";
    /** 이름 */
    public static final String EP_USERNAME = "EP_USERNAME";
    /** 사용자 PC IP */
    public static final String EP_LOGINIP = "EP_LOGINIP";

    public SsoUser {
        attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }

    public String sabun() {
        return attributes.get(EP_SABUN);
    }

    public String userId() {
        return attributes.get(EP_USERID);
    }

    public String loginId() {
        return attributes.get(EP_LOGINID);
    }

    public String compId() {
        return attributes.get(EP_COMPID);
    }

    public String mail() {
        return attributes.get(EP_MAIL);
    }

    public String userName() {
        return attributes.get(EP_USERNAME);
    }
}

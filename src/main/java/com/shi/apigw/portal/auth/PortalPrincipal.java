package com.shi.apigw.portal.auth;

import java.io.Serializable;
import java.time.Instant;

/**
 * 세션에 저장되는 로그인 사용자.
 *
 * @param userId   portal_user.id
 * @param loginId  Knox ID (소문자)
 * @param epid     EPID (EP_USERID, 대문자) — 사용자 등록 기준
 * @param admin    설정(portal.admins)에 있는 관리자인가 — 로그인 시점에 정해진다
 * @param loginAt  포털에 로그인한 시각
 */
public record PortalPrincipal(
        Long userId,
        String loginId,
        String name,
        String deptName,
        String email,
        boolean admin,
        Instant loginAt,
        String epid) implements Serializable {

    /** EPID 없이 만드는 경우 (테스트 등) */
    public PortalPrincipal(Long userId, String loginId, String name, String deptName, String email, boolean admin,
                           Instant loginAt) {
        this(userId, loginId, name, deptName, email, admin, loginAt, null);
    }

    @Override
    public String toString() {
        return loginId;
    }
}

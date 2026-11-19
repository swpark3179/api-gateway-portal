package com.shi.apigw.portal.auth;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 설정({@code portal.admins})에 적힌 관리자. 항목마다 EPID(EP_USERID) 또는 Knox ID(EP_LOGINID)를 적는다
 * (둘 중 하나만 맞으면 관리자, 대소문자 무시). 사용자 등록 기준과 같은 EPID 를 권장한다.
 *
 * <p>관리자는 DB 가 아니라 설정 파일로만 정한다 — 화면에서 관리자를 늘리거나 줄일 수 없게 해서
 * 권한 관리 기능 자체가 권한 상승 통로가 되지 않도록 한다.
 */
@Component
public class AdminRegistry {

    private static final Logger log = LoggerFactory.getLogger(AdminRegistry.class);

    private final Set<String> admins;

    public AdminRegistry(PortalProperties properties) {
        this.admins = properties.admins().stream()
                .map(AdminRegistry::normalize)
                .filter(s -> s != null && !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        if (admins.isEmpty()) {
            log.warn("portal.admins 가 비어 있습니다. 관리자 화면에 들어갈 수 있는 사용자가 없습니다.");
        } else {
            log.info("포털 관리자 {}명: {}", admins.size(), admins);
        }
    }

    /** Knox ID 또는 EPID 중 하나라도 설정에 있으면 관리자 */
    public boolean isAdmin(String loginId, String epid) {
        return listed(loginId) || listed(epid);
    }

    private boolean listed(String id) {
        String n = normalize(id);
        return n != null && !n.isEmpty() && admins.contains(n);
    }

    public Set<String> admins() {
        return admins;
    }

    /** Knox ID 비교 기준: 앞뒤 공백 제거 + 소문자. DB 에도 이 값으로 저장한다. (관리자 목록 비교에는 EPID 도 이렇게 맞춘다) */
    public static String normalize(String loginId) {
        return loginId == null ? null : loginId.trim().toLowerCase(Locale.ROOT);
    }
}

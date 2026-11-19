package com.shi.apigw.portal.gateway;

import java.util.List;

/**
 * 로그인한 모든 사용자에게 보여 주는 Consumer 요약.
 *
 * <p><b>인증 정보는 담지 않는다.</b> 게이트웨이 원본에 있는 {@code jwt-auth.key/secret},
 * {@code shi-personal-auth.secret}, 원본 객체(raw)는 여기로 옮기지 않으므로 응답에 실릴 수 없다.
 *
 * @param username        APISIX Consumer 식별자
 * @param desc            설명
 * @param groups          권한그룹 ({@code plugins.jwt-auth.auth_groups} 등)
 * @param contacts        담당자 ({@code labels.name{n}/dept{n}})
 * @param hasJwtAuth      jwt-auth 플러그인 사용 여부
 * @param hasPersonalAuth shi-personal-auth(개인 식별) 플러그인 사용 여부
 * @param updateTime      수정 시각(epoch 초). 없으면 생성 시각, 둘 다 없으면 null
 */
public record ConsumerSummary(
        String username,
        String desc,
        List<String> groups,
        List<Contact> contacts,
        boolean hasJwtAuth,
        boolean hasPersonalAuth,
        Long updateTime) {

    public record Contact(String name, String dept) {
    }
}

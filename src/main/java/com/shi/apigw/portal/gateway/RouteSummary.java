package com.shi.apigw.portal.gateway;

import java.util.List;

/**
 * Route 목록 한 줄. 로그인한 모든 사용자에게 보여 준다.
 *
 * <p>게이트웨이 원본(raw)·플러그인 설정은 담지 않는다 — 플러그인에 헤더 값 등 비밀이 들어 있을 수 있다.
 *
 * @param uri             {@code uri}, 없으면 {@code uris} 를 ", " 로 이은 값
 * @param status          1 = 활성, 0 = 비활성 (없으면 1)
 * @param upstreamId      Route 가 직접 참조하는 {@code upstream_id} (없으면 "" — Service 의 upstream 을 쓴다)
 * @param rewrite         {@code plugins.proxy-rewrite.uri}
 * @param rewriteRegex    {@code plugins.proxy-rewrite.regex_uri} (패턴, 치환 순서의 배열 그대로)
 * @param groups          허용 그룹 ({@code plugins.shi-auth.allowed_groups} 등)
 * @param hasAuth         권한 검사 플러그인이 붙어 있는가. false 면 그룹 제한 없이 호출할 수 있다.
 *                        true 인데 groups 가 비어 있으면 어떤 Consumer 도 호출할 수 없다.
 * @param internal        게이트웨이 내부용 Route ({@code name} 이 {@code internal-} 로 시작) — 목록에서 기본으로 숨긴다
 * @param updateTime      수정 시각(epoch 초), 없으면 생성 시각
 */
public record RouteSummary(
        String id,
        String name,
        String uri,
        String desc,
        List<String> methods,
        int status,
        String serviceId,
        String upstreamId,
        String rewrite,
        List<String> rewriteRegex,
        List<String> groups,
        boolean hasAuth,
        boolean hasPersonalAuth,
        boolean internal,
        Long updateTime) {
}

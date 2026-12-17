package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/**
 * Service 목록 한 줄 (기존 매니저의 {@code ServiceView}). 로그인한 모두에게 보여 준다.
 * 플러그인은 <b>이름만</b> 담는다 — 설정값에 비밀이 있을 수 있다.
 *
 * @param upstreamId     {@code upstream_id} (문자/숫자)
 * @param inlineUpstream 인라인 {@code upstream} 이 있으면 그 노드 표시(예: 10.0.0.1:8080 외 1), 없으면 ""
 * @param specUrl        {@code labels.spec_url} — API 명세 문서 주소
 * @param namePrefix     {@code labels.name_prefix} — 이 Service 의 Route 이름 접두어 규약
 * @param pathPrefix     {@code labels.path_prefix} — 이 Service 의 Route 경로 접두사 (새 Route with Spec 의 기본값)
 * @param logKey         {@code plugins.shi-log.key}
 * @param plugins        붙어 있는 플러그인 이름 (게이트웨이 순서)
 */
public record ServiceSummary(
        String id,
        String name,
        String desc,
        String upstreamId,
        String inlineUpstream,
        String specUrl,
        String namePrefix,
        String pathPrefix,
        String logKey,
        boolean hasJwtAuth,
        boolean hasPersonalAuth,
        List<String> plugins,
        Long updateTime) {

    public static ServiceSummary of(JsonNode v) {
        JsonNode plugins = v.get("plugins");
        JsonNode labels = v.get("labels");
        List<String> names = new ArrayList<>();
        if (plugins != null && plugins.isObject()) {
            plugins.fieldNames().forEachRemaining(names::add);
        }
        JsonNode shiLog = plugins == null ? null : plugins.get("shi-log");
        Long ts = ConsumerMapper.unix(v, "update_time");
        if (ts == null) {
            ts = ConsumerMapper.unix(v, "create_time");
        }
        JsonNode inline = v.get("upstream");
        return new ServiceSummary(
                RouteMapper.idOf(v.get("id")),
                ConsumerMapper.text(v, "name"),
                ConsumerMapper.text(v, "desc"),
                RouteMapper.idOf(v.get("upstream_id")),
                inline != null && inline.isObject() ? UpstreamSummary.nodeLabel(UpstreamSummary.nodes(inline)) : "",
                labels == null ? "" : ConsumerMapper.text(labels, "spec_url").trim(),
                labels == null ? "" : ConsumerMapper.text(labels, "name_prefix").trim(),
                labels == null ? "" : ConsumerMapper.text(labels, "path_prefix").trim(),
                shiLog == null ? "" : ConsumerMapper.text(shiLog, "key"),
                plugins != null && plugins.has("jwt-auth"),
                plugins != null && plugins.has(ConsumerMapper.PERSONAL_AUTH_PLUGIN),
                List.copyOf(names),
                ts);
    }
}

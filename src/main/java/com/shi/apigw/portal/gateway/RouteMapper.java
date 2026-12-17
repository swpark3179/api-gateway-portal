package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * APISIX Route → {@link RouteSummary} (기존 api-gateway-manager 의 {@code RouteView::from_value}).
 */
public final class RouteMapper {

    /** Route 의 권한 검사 플러그인. 게이트웨이는 이 플러그인이 붙어 있으면 allowed_groups ∩ Consumer 의 auth_groups 를 본다. */
    static final String ROUTE_AUTH_PLUGIN = "shi-auth";
    static final String ROUTE_GROUPS_KEY = "allowed_groups";
    /** 목록에서 숨기는 게이트웨이 내부용 Route 의 name 접두사 (대소문자 무시) */
    static final String INTERNAL_PREFIX = "internal-";

    private RouteMapper() {
    }

    public static RouteSummary toSummary(JsonNode v) {
        JsonNode plugins = v.get("plugins");
        JsonNode rewrite = plugins == null ? null : plugins.get("proxy-rewrite");
        ConsumerMapper.GroupsFound loc = ConsumerMapper.locateGroups(v, ROUTE_AUTH_PLUGIN, ROUTE_GROUPS_KEY);
        Long ts = ConsumerMapper.unix(v, "update_time");
        if (ts == null) {
            ts = ConsumerMapper.unix(v, "create_time");
        }
        String name = ConsumerMapper.text(v, "name");
        JsonNode status = v.get("status");
        return new RouteSummary(
                idOf(v.get("id")),
                name,
                uriOf(v),
                ConsumerMapper.text(v, "desc"),
                strings(v.get("methods")),
                status != null && status.isIntegralNumber() ? status.asInt() : 1,
                idOf(v.get("service_id")),
                idOf(v.get("upstream_id")),
                rewrite == null ? "" : ConsumerMapper.text(rewrite, "uri"),
                rewrite == null ? List.of() : strings(rewrite.get("regex_uri")),
                List.copyOf(loc.groups()),
                ConsumerMapper.groupsSlotPresent(v, loc),
                plugins != null && plugins.has(ConsumerMapper.PERSONAL_AUTH_PLUGIN),
                name.toLowerCase(Locale.ROOT).startsWith(INTERNAL_PREFIX),
                ts);
    }

    /** {@code uri} 가 없으면 {@code uris} 를 ", " 로 잇는다 */
    static String uriOf(JsonNode v) {
        JsonNode uri = v.get("uri");
        if (uri != null && uri.isTextual()) {
            return uri.asText();
        }
        return String.join(", ", strings(v.get("uris")));
    }

    /** APISIX 의 id 는 문자열 또는 정수로 온다 */
    public static String idOf(JsonNode id) {
        if (id == null || id.isNull()) {
            return "";
        }
        return id.isTextual() || id.isNumber() ? id.asText() : "";
    }

    private static List<String> strings(JsonNode arr) {
        List<String> out = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            arr.forEach(x -> {
                if (x.isTextual()) {
                    out.add(x.asText());
                }
            });
        }
        return List.copyOf(out);
    }
}

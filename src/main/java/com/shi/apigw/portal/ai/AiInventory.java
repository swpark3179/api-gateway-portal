package com.shi.apigw.portal.ai;

import com.shi.apigw.portal.gateway.CachedListService;
import com.shi.apigw.portal.gateway.ConsumerService;
import com.shi.apigw.portal.gateway.ConsumerSummary;
import com.shi.apigw.portal.gateway.GatewayEnv;
import com.shi.apigw.portal.gateway.GatewayProperties;
import com.shi.apigw.portal.gateway.RouteService;
import com.shi.apigw.portal.gateway.RouteSummary;
import com.shi.apigw.portal.gateway.ServiceListService;
import com.shi.apigw.portal.gateway.ServiceSummary;
import com.shi.apigw.portal.gateway.UpstreamService;
import com.shi.apigw.portal.gateway.UpstreamSummary;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.springframework.stereotype.Service;

/**
 * AI 가 참고할 '현재 등록 정보' — 개발·운영 게이트웨이의 목록 요약을 한 줄씩 적은 글.
 *
 * <p>목록 화면과 같은 요약(누구나 볼 수 있는 값)만 쓴다. 비밀값은 원래 없고, Consumer 담당자(이름·부서)는 넣지 않는다.
 * 기준 서버를 먼저 적고, {@code portal.ai.max-inventory-chars} 를 넘으면 그 뒤는 건수만 적는다.
 */
@Service
public class AiInventory {

    private static final DateTimeFormatter AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Seoul"));

    private final ConsumerService consumers;
    private final RouteService routes;
    private final ServiceListService services;
    private final UpstreamService upstreams;
    private final GatewayProperties gatewayProperties;
    private final AiProperties props;

    public AiInventory(ConsumerService consumers, RouteService routes, ServiceListService services,
                       UpstreamService upstreams, GatewayProperties gatewayProperties, AiProperties props) {
        this.consumers = consumers;
        this.routes = routes;
        this.services = services;
        this.upstreams = upstreams;
        this.gatewayProperties = gatewayProperties;
        this.props = props;
    }

    public String build(GatewayEnv first) {
        Budget budget = new Budget(props.maxInventoryChars());
        StringBuilder sb = new StringBuilder();
        List<GatewayEnv> order = new ArrayList<>(List.of(first));
        for (GatewayEnv e : GatewayEnv.values()) {
            if (e != first) {
                order.add(e);
            }
        }
        for (GatewayEnv env : order) {
            sb.append("## ").append(gatewayProperties.label(env)).append(" 서버 (env=").append(env.key()).append(")")
                    .append(env == first ? " — 기준 서버" : "").append('\n');
            section(sb, budget, "Consumer", "username | desc | 권한그룹 | 개인식별", () -> consumers.list(env, false),
                    AiInventory::consumerLine);
            section(sb, budget, "Route", "id | name | methods | uri | service_id | 권한 | status | proxy-rewrite", () -> routes.list(env, false),
                    AiInventory::routeLine);
            section(sb, budget, "Service", "id | name | upstream | name_prefix | path_prefix | spec_url | jwt-auth", () -> services.list(env, false),
                    AiInventory::serviceLine);
            section(sb, budget, "Upstream", "id | name | nodes | 헬스체크", () -> upstreams.list(env, false),
                    AiInventory::upstreamLine);
            sb.append('\n');
        }
        return sb.toString();
    }

    private static <T> void section(StringBuilder sb, Budget budget, String title, String columns,
                                    java.util.function.Supplier<CachedListService.Snapshot<T>> load,
                                    Function<T, String> line) {
        CachedListService.Snapshot<T> snap;
        try {
            snap = load.get();
        } catch (RuntimeException e) {
            sb.append("### ").append(title).append(" — 조회 실패: ").append(oneLine(e.getMessage())).append('\n');
            return;
        }
        sb.append("### ").append(title).append(' ').append(snap.items().size()).append("개 (조회 ")
                .append(AT.format(snap.fetchedAt())).append(") — ").append(columns).append('\n');
        int omitted = 0;
        for (T item : snap.items()) {
            String l = "- " + line.apply(item) + '\n';
            if (!budget.take(l.length())) {
                omitted++;
                continue;
            }
            sb.append(l);
        }
        if (omitted > 0) {
            sb.append("- … 이하 ").append(omitted).append("건은 길이 제한으로 생략 (필요하면 조회 액션으로 확인)\n");
        }
    }

    static String consumerLine(ConsumerSummary c) {
        return String.join(" | ", c.username(), cell(c.desc()), groups(c.groups()), c.hasPersonalAuth() ? "Y" : "N");
    }

    static String routeLine(RouteSummary r) {
        String auth = !r.hasAuth() ? "전체 허용(권한 검사 없음)"
                : r.groups().isEmpty() ? "허용 그룹 없음(아무도 호출 못함)" : "그룹 " + String.join(",", r.groups());
        String rewrite = r.rewriteRegex() != null && r.rewriteRegex().size() >= 2
                ? "regex " + r.rewriteRegex().get(0) + " → " + r.rewriteRegex().get(1)
                : r.rewrite() == null || r.rewrite().isEmpty() ? "-" : "uri " + r.rewrite();
        return String.join(" | ", r.id(), cell(r.name()) + (r.internal() ? " (내부용)" : ""),
                r.methods() == null || r.methods().isEmpty() ? "전체" : String.join(",", r.methods()),
                cell(r.uri()), dash(r.serviceId()) + (r.upstreamId() == null || r.upstreamId().isEmpty() ? "" : " (upstream " + r.upstreamId() + ")"),
                auth, r.status() == 1 ? "활성" : "비활성", cell(rewrite))
                + (r.hasPersonalAuth() ? " | 개인식별" : "")
                + (r.desc() == null || r.desc().isBlank() ? "" : " | desc " + cell(r.desc()));
    }

    static String serviceLine(ServiceSummary s) {
        return String.join(" | ", s.id(), cell(s.name()),
                !dash(s.upstreamId()).equals("-") ? s.upstreamId() : s.inlineUpstream().isEmpty() ? "-" : "인라인 " + s.inlineUpstream(),
                dash(s.namePrefix()), dash(s.pathPrefix()), dash(s.specUrl()), s.hasJwtAuth() ? "Y" : "N");
    }

    static String upstreamLine(UpstreamSummary u) {
        String nodes = u.serviceName() != null && !u.serviceName().isEmpty()
                ? u.discoveryType() + " " + u.serviceName() : dash(u.nodeLabel());
        String checks = u.activeCheck() && u.passiveCheck() ? "active+passive" : u.activeCheck() ? "active" : u.passiveCheck() ? "passive" : "없음";
        return String.join(" | ", u.id(), cell(u.name()), cell(nodes), checks);
    }

    private static String groups(List<String> g) {
        return g == null || g.isEmpty() ? "없음" : String.join(",", g);
    }

    private static String dash(String s) {
        return s == null || s.isBlank() ? "-" : s;
    }

    /** 표 칸 안전하게: 줄바꿈·| 를 없애고 120자 */
    private static String cell(String s) {
        if (s == null || s.isBlank()) {
            return "-";
        }
        String t = s.replaceAll("[\\r\\n|]+", " ").trim();
        return t.length() > 120 ? t.substring(0, 120) + "…" : t;
    }

    private static String oneLine(String s) {
        return s == null ? "알 수 없는 오류" : cell(s);
    }

    private static final class Budget {
        private int left;

        Budget(int max) {
            this.left = max;
        }

        boolean take(int n) {
            if (n > left) {
                left = 0;
                return false;
            }
            left -= n;
            return true;
        }
    }
}

package com.shi.apigw.portal.oas;

import com.shi.apigw.portal.gateway.CachedListService;
import com.shi.apigw.portal.gateway.GatewayEnv;
import com.shi.apigw.portal.gateway.RouteService;
import com.shi.apigw.portal.gateway.RouteSummary;
import com.shi.apigw.portal.gateway.ServiceListService;
import com.shi.apigw.portal.gateway.ServiceSummary;
import com.shi.apigw.portal.oas.OasParser.OasOp;
import com.shi.apigw.portal.web.ApiException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;

/**
 * 스펙의 API 목록과 게이트웨이 Route 를 비교한다 (기존 매니저 db::compare 와 같은 규칙).
 *
 * <ul>
 *   <li>선택한 Service 에 묶인 Route(service_id 가 같은 것)하고만 비교한다</li>
 *   <li>경로(정규화) + 메서드로 짝을 찾는다. methods 가 없는 Route 는 모든 메서드를 받는다.
 *       경로가 같아도 메서드가 다르면 미등록이다.</li>
 *   <li>정확히 같은 경로가 끝이 * 인 Route(접두 일치)보다 먼저다</li>
 *   <li>짝이 있으면 name · uri · proxy-rewrite · desc 를 비교해 일치 / 속성 차이를 정한다
 *       (methods · status · 권한그룹은 비교하지 않는다)</li>
 *   <li>내부용(internal-) Route 도 비교에 들어간다</li>
 * </ul>
 */
@Service
public class OasCompareService {

    public static final String SAME = "SAME";
    public static final String DIFF = "DIFF";
    public static final String UNREGISTERED = "UNREGISTERED";

    private final RouteService routes;
    private final ServiceListService services;

    public OasCompareService(RouteService routes, ServiceListService services) {
        this.routes = routes;
        this.services = services;
    }

    public CompareResult compare(GatewayEnv env, String label, String serviceId, String rawPrefix, List<OasOp> ops) {
        if (serviceId == null || serviceId.isBlank()) {
            throw ApiException.badRequest("비교할 Service 를 고르세요.");
        }
        if (ops == null || ops.isEmpty()) {
            throw ApiException.badRequest("비교할 API 가 없습니다. 스펙을 먼저 불러오세요.");
        }
        if (ops.size() > OasParser.MAX_OPS) {
            throw ApiException.badRequest("API 가 너무 많습니다. (최대 " + OasParser.MAX_OPS + "개)");
        }
        ServiceSummary svc = services.list(env, false).items().stream()
                .filter(s -> serviceId.equals(s.id()))
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("Service '" + serviceId + "' 를 찾을 수 없습니다."));
        // 비교 직전에 Route 를 다시 읽는다 (최소 간격 안이면 캐시) — 방금 등록한 Route 가 미등록으로 보이지 않게
        CachedListService.Snapshot<RouteSummary> snap = routes.list(env, true);
        List<Candidate> candidates = snap.items().stream()
                .filter(r -> serviceId.equals(r.serviceId()))
                .map(Candidate::of)
                .toList();

        String prefix = OasRules.cleanPrefix(rawPrefix);
        List<Draft> drafts = new ArrayList<>();
        for (OasOp op : ops) {
            drafts.add(draft(op, prefix, svc.namePrefix(), candidates));
        }

        Map<String, Integer> perRoute = new HashMap<>();
        Map<String, Integer> unregisteredNames = new HashMap<>();
        for (Draft d : drafts) {
            if (d.route != null) {
                perRoute.merge(d.route.summary.id(), 1, Integer::sum);
            } else {
                unregisteredNames.merge(d.spec.name(), 1, Integer::sum);
            }
        }
        List<CompareRow> rows = new ArrayList<>();
        int same = 0;
        int diff = 0;
        int unregistered = 0;
        for (Draft d : drafts) {
            CompareRow row = d.toRow(
                    d.route == null ? 0 : perRoute.get(d.route.summary.id()) - 1,
                    d.route == null && unregisteredNames.get(d.spec.name()) > 1);
            switch (row.verdict()) {
                case SAME -> same++;
                case DIFF -> diff++;
                default -> unregistered++;
            }
            rows.add(row);
        }
        return new CompareResult(env, label, ServiceInfo.of(svc), prefix, snap.fetchedAt(), candidates.size(),
                List.copyOf(rows), new Counts(rows.size(), same, diff, unregistered));
    }

    /**
     * 새 Route 가 받을 경로 × 메서드 중 이 Service 에 이미 등록된 것 (새 Route with Spec 신규 등록 검사).
     * 비교와 같은 규칙으로 찾는다: 정규화한 경로가 같거나, 끝이 * 인 Route 의 접두에 걸리고, 메서드를 받는 Route.
     *
     * @param uris    새 Route 의 uri · uris
     * @param methods 새 Route 의 methods (비었으면 모든 메서드 — 같은 경로의 Route 가 하나라도 있으면 등록된 것으로 본다)
     * @return "GET /path → Route id(name)" 형식의 설명 목록 (없으면 빈 목록)
     */
    public List<String> findRegistered(GatewayEnv env, String serviceId, List<String> uris, List<String> methods) {
        List<Candidate> candidates = routes.list(env, true).items().stream()
                .filter(r -> serviceId.equals(r.serviceId()))
                .map(Candidate::of)
                .toList();
        List<String> out = new ArrayList<>();
        for (String uri : uris) {
            String norm = OasRules.normalize(uri).norm();
            for (Candidate c : candidates) {
                boolean pathHit = c.norms.stream().anyMatch(n -> n.matches(norm));
                if (!pathHit) {
                    continue;
                }
                boolean methodHit = methods == null || methods.isEmpty()
                        || methods.stream().anyMatch(m -> c.accepts(m.trim().toUpperCase(Locale.ROOT)));
                if (methodHit) {
                    RouteSummary r = c.summary;
                    out.add(uri + " → Route " + r.id() + (r.name() == null || r.name().isBlank() ? "" : " (" + r.name() + ")"));
                }
            }
        }
        return out;
    }

    private static Draft draft(OasOp op, String prefix, String servicePrefix, List<Candidate> candidates) {
        String method = op.method() == null ? "" : op.method().trim().toUpperCase(Locale.ROOT);
        String fullPath = OasRules.joinPath(prefix, op.path());
        String norm = OasRules.normalize(fullPath).norm();
        List<String> regex = OasRules.toRewriteRegex(prefix, op.path());
        Attrs spec = new Attrs(
                OasRules.suggestedName(servicePrefix, prefix, op.path()),
                OasRules.toApisixUri(fullPath),
                OasRules.specDesc(op.summary()),
                regex == null ? OasRules.leadingSlash(op.path()) : "",
                regex == null ? List.of() : regex);

        Candidate best = null;
        boolean bestExact = false;
        for (Candidate c : candidates) {
            if (!c.accepts(method)) {
                continue;
            }
            for (OasRules.Norm n : c.norms) {
                if (n.norm().equals(norm)) {
                    if (best == null || !bestExact) {
                        best = c;
                        bestExact = true;
                    }
                } else if (n.wildcard() && norm.startsWith(n.prefix()) && best == null) {
                    best = c;
                }
            }
        }
        return new Draft(op, method, fullPath, spec, best, best != null && !bestExact);
    }

    // ------------------------------------------------------------------------------------------

    private record Candidate(RouteSummary summary, List<OasRules.Norm> norms) {
        static Candidate of(RouteSummary r) {
            List<OasRules.Norm> norms = Arrays.stream(nz(r.uri()).split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(OasRules::normalize)
                    .toList();
            return new Candidate(r, norms);
        }

        boolean accepts(String method) {
            return summary.methods() == null || summary.methods().isEmpty() || summary.methods().contains(method);
        }
    }

    private record Draft(OasOp op, String method, String fullPath, Attrs spec, Candidate route, boolean wildcard) {
        CompareRow toRow(int siblings, boolean dupName) {
            if (route == null) {
                return new CompareRow(method, op.path(), fullPath, nz(op.operationId()), nz(op.summary()),
                        UNREGISTERED, List.of(), false, 0, dupName, spec, null);
            }
            RouteSummary r = route.summary;
            Attrs current = new Attrs(nz(r.name()), nz(r.uri()), nz(r.desc()), nz(r.rewrite()),
                    r.rewriteRegex() == null ? List.of() : r.rewriteRegex());
            List<String> changed = new ArrayList<>();
            if (!current.name().equals(spec.name())) {
                changed.add("name");
            }
            if (!current.uri().equals(spec.uri())) {
                changed.add("uri");
            }
            if (!current.rewrite().equals(spec.rewrite()) || !current.rewriteRegex().equals(spec.rewriteRegex())) {
                changed.add("rewrite");
            }
            if (!current.desc().equals(spec.desc())) {
                changed.add("desc");
            }
            RouteRef ref = new RouteRef(r.id(), current, r.status(), r.methods() == null ? List.of() : r.methods(),
                    r.internal());
            return new CompareRow(method, op.path(), fullPath, nz(op.operationId()), nz(op.summary()),
                    changed.isEmpty() ? SAME : DIFF, List.copyOf(changed), wildcard, siblings, false, spec, ref);
        }
    }

    private static String nz(String s) {
        return Objects.requireNonNullElse(s, "");
    }

    // ── 응답 ────────────────────────────────────────────────────

    /**
     * 비교에 쓰는 네 값.
     *
     * @param rewrite      proxy-rewrite.uri (regex 를 쓰면 "")
     * @param rewriteRegex proxy-rewrite.regex_uri (없으면 [])
     */
    public record Attrs(String name, String uri, String desc, String rewrite, List<String> rewriteRegex) {
    }

    /** 짝이 된 Route. attrs 는 게이트웨이의 현재 값 */
    public record RouteRef(String id, Attrs attrs, int status, List<String> methods, boolean internal) {
    }

    /**
     * 스펙 API 한 줄.
     *
     * @param verdict  SAME(일치) · DIFF(속성 차이) · UNREGISTERED(미등록)
     * @param changed  DIFF 일 때 다른 항목 (name · uri · rewrite · desc)
     * @param wildcard 끝이 * 인 Route 에 접두 일치로 걸렸다
     * @param siblings 같은 Route 에 함께 걸린 다른 스펙 API 수
     * @param dupName  미등록 API 끼리 제안 이름이 겹친다
     * @param spec     스펙대로 만들 때의 값
     * @param route    짝이 된 Route (미등록이면 null)
     */
    public record CompareRow(String method, String path, String fullPath, String operationId, String summary,
                             String verdict, List<String> changed, boolean wildcard, int siblings, boolean dupName,
                             Attrs spec, RouteRef route) {
    }

    /** @param pathPrefix labels.path_prefix — 경로 접두사 기본값 (비었으면 화면이 스펙의 servers[0].url 경로를 쓴다) */
    public record ServiceInfo(String id, String name, String namePrefix, String pathPrefix, String specUrl) {
        public static ServiceInfo of(ServiceSummary s) {
            return new ServiceInfo(s.id(), nz(s.name()), nz(s.namePrefix()), nz(s.pathPrefix()), nz(s.specUrl()));
        }
    }

    public record Counts(int total, int same, int diff, int unregistered) {
    }

    /**
     * @param prefix     비교에 쓴 경로 접두사 (정리된 값)
     * @param routeCount 이 Service 에 묶인 Route 수
     */
    public record CompareResult(GatewayEnv env, String label, ServiceInfo service, String prefix,
                                Instant routesFetchedAt, int routeCount, List<CompareRow> rows, Counts counts) {
    }
}

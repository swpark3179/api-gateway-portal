import { useMemo, useState } from "react";
import { useNavigate, useSearchParams } from "react-router";
import BadgeList from "../components/BadgeList";
import { IconPlus } from "../components/Icons";
import { EnvTabs, FetchMeta, ListError, matchAll, SearchBox } from "../components/ListParts";
import { Empty, Loading, Notice } from "../components/StateBlock";
import { fmtEpoch } from "../lib/format";
import { routesForGroups } from "../lib/routeAccess";
import type { ConsumerList, Env, ResourceList, RouteSummary, ServiceSummary } from "../lib/types";
import { useAuxList, useGatewayList } from "../lib/useGatewayList";

type StatusChip = "all" | "on" | "off";
/** Service 필터: "" = 전체, "-" = Service 없음, 그 밖 = service_id */
const NO_SERVICE = "-";

/**
 * Route 목록 — 로그인한 모두가 본다.
 * 조회 조건: Service(?service=<id>), Consumer(?consumer=<username> — 그 Consumer 가 권한그룹으로 호출할 수 있는 Route).
 * 게이트웨이 내부용(name 이 internal- 로 시작) Route 는 기본으로 숨긴다.
 */
export default function RoutesScreen() {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const env: Env = params.get("env") === "prod" ? "prod" : "dev";
  const service = params.get("service") ?? "";
  const consumer = params.get("consumer") ?? "";
  const { list, all, error, loading, reload } = useGatewayList<ResourceList<RouteSummary>>("routes", env);
  const services = useAuxList<ResourceList<ServiceSummary>>("services", env);
  const consumers = useAuxList<ConsumerList>("consumers", env);
  const [q, setQ] = useState("");
  const [chip, setChip] = useState<StatusChip>("all");
  const [showInternal, setShowInternal] = useState(false);

  const setQuery = (e: Env, svc: string, cons: string) => {
    const next: Record<string, string> = {};
    if (e !== "dev") next.env = e;
    if (svc) next.service = svc;
    if (cons) next.consumer = cons;
    setParams(next, { replace: true });
  };

  const items = useMemo(() => list?.items ?? [], [list]);
  const consumerGroups = consumers?.items.find((c) => c.username === consumer)?.groups ?? [];
  // Consumer 조건 — Consumer 상세의 '접근 가능 Route' 탭과 같은 규칙
  const allowed = useMemo(
    () => (consumer ? new Set(routesForGroups(items, consumerGroups).map((r) => r.id)) : null),
    [consumer, items, consumerGroups],
  );
  const internalCount = items.filter((r) => r.internal).length;
  // chip 건수는 검색어·Service·Consumer·내부용 조건까지 반영하고 chip 자체만 뺀 값이다
  const base = items.filter(
    (r) =>
      (showInternal || !r.internal) &&
      (service === "" || (service === NO_SERVICE ? !r.serviceId : r.serviceId === service)) &&
      (!allowed || allowed.has(r.id)) &&
      matchAll([r.name, r.uri, r.desc, r.id, r.serviceId, ...r.groups, ...r.methods], q),
  );
  const counts = { all: base.length, on: base.filter((r) => r.status === 1).length, off: base.filter((r) => r.status !== 1).length };
  const rows = chip === "all" ? base : base.filter((r) => (chip === "on" ? r.status === 1 : r.status !== 1));
  const visibleTotal = showInternal ? items.length : items.length - internalCount;
  const canView = !!list?.permissions.view;

  return (
    <div className="main-inner wide">
      <div className="page-header" style={{ marginBottom: 16 }}>
        <div>
          <h1 className="page-title">Route 목록</h1>
          <p className="page-sub">
            개발·운영 API Gateway 에 등록된 Route 입니다.
            {canView ? " 행을 누르면 상세 화면으로 이동합니다." : " 상세 화면은 'Route 상세조회' 권한이 있어야 볼 수 있습니다."}
          </p>
        </div>
        <div className="page-actions toolbar" style={{ margin: 0 }}>
          <FetchMeta fetchedAt={list?.fetchedAt} version={list?.gatewayVersion} loading={loading} onRefresh={() => void reload()} />
          <button
            className="btn md outline"
            title="API 스펙(OpenAPI 3)으로 Service 의 미등록 API 를 새 Route 로 등록하거나, 속성이 다른 Route 를 수정합니다"
            onClick={() => {
              const p = new URLSearchParams();
              if (env !== "dev") p.set("env", env);
              if (service && service !== NO_SERVICE) p.set("service", service);
              navigate(`/routes/import${p.size ? `?${p}` : ""}`);
            }}
          >
            새 Route with Spec
          </button>
          {list?.permissions.create && (
            <button className="btn md solid-primary" onClick={() => navigate(`/routes/${env}/new`)}>
              <IconPlus /> 새 Route
            </button>
          )}
        </div>
      </div>

      <EnvTabs env={env} onChange={(e) => setQuery(e, "", "")} count={(e) => all[e]?.items.filter((r) => !r.internal).length} />

      <div className="toolbar compact" style={{ flexWrap: "wrap" }}>
        <SearchBox value={q} onChange={setQ} placeholder="name · uri · desc · 그룹 · id 검색" />
        {(
          [
            ["all", `전체 (${counts.all})`],
            ["on", `활성 (${counts.on})`],
            ["off", `비활성 (${counts.off})`],
          ] as [StatusChip, string][]
        ).map(([k, label]) => (
          <span key={k} className={"chip" + (chip === k ? " on" : "")} onClick={() => setChip(k)}>
            {label}
          </span>
        ))}
        <select className="text-input" style={{ width: 200, height: 32, fontSize: 13 }} value={service}
          onChange={(e) => setQuery(env, e.target.value, consumer)} aria-label="Service" title="연결된 Service(service_id)로 걸러 봅니다">
          <option value="">Service: 전체</option>
          <option value={NO_SERVICE}>Service 없음</option>
          {(services?.items ?? []).map((s) => (
            <option key={s.id} value={s.id}>
              {s.id}
              {s.name ? ` · ${s.name}` : ""}
            </option>
          ))}
          {service && service !== NO_SERVICE && services && !services.items.some((s) => s.id === service) && <option value={service}>{service} (목록에 없음)</option>}
        </select>
        <select className="text-input" style={{ width: 230, height: 32, fontSize: 13 }} value={consumer}
          onChange={(e) => setQuery(env, service, e.target.value)} aria-label="Consumer"
          title="그 Consumer 가 권한그룹으로 호출할 수 있는 Route 만 봅니다">
          <option value="">Consumer: 전체</option>
          {(consumers?.items ?? []).map((c) => (
            <option key={c.username} value={c.username}>
              {c.username}
              {c.groups.length ? ` (${c.groups.join(", ")})` : " (그룹 없음)"}
            </option>
          ))}
          {consumer && consumers && !consumers.items.some((c) => c.username === consumer) && <option value={consumer}>{consumer} (목록에 없음)</option>}
        </select>
        <label className="switch-row" style={{ fontSize: 12, fontWeight: 400, color: "var(--gray-600)" }} title="name 이 internal- 로 시작하는 게이트웨이 내부용 Route">
          <input type="checkbox" checked={showInternal} onChange={(e) => setShowInternal(e.target.checked)} />
          내부용 포함{internalCount > 0 ? ` (${internalCount})` : ""}
        </label>
      </div>

      {consumer && (
        <div style={{ marginBottom: 12 }}>
          <Notice kind="info">
            <div>
              <b>{consumer}</b> 의 권한그룹({consumerGroups.join(", ") || "없음"})과 허용 그룹이 겹쳐 호출할 수 있는 Route 입니다.
              권한 검사가 없는 Route(전체 허용)는 넣지 않았습니다.
            </div>
          </Notice>
        </div>
      )}
      <ListError error={error} hasList={!!list} />

      <div className="table-scroll">
        {/* name 은 고정폭으로 보장한다. uri 는 나머지 폭 — 표 최소폭 아래로는 가로 스크롤 */}
        <table className="kw-table one-line" style={{ minWidth: 1080 }}>
          <colgroup>
            <col style={{ width: 320 }} />
            <col />
            <col style={{ width: 150 }} />
            <col style={{ width: 180 }} />
            <col style={{ width: 96 }} />
            <col style={{ width: 162 }} />
          </colgroup>
          <thead>
            <tr>
              <th>name</th>
              <th>uri</th>
              <th>methods</th>
              <th title="plugins.shi-auth.allowed_groups">권한그룹</th>
              <th>status</th>
              <th>수정일시</th>
            </tr>
          </thead>
          <tbody>
            {!list && loading && (
              <tr>
                <td colSpan={6}>
                  <Loading message="Route 목록을 불러오는 중…" />
                </td>
              </tr>
            )}
            {list && rows.length === 0 && (
              <tr>
                <td colSpan={6}>
                  <Empty message={visibleTotal === 0 ? "등록된 Route 가 없습니다." : "조건에 맞는 Route 가 없습니다."} />
                </td>
              </tr>
            )}
            {rows.map((r) => (
              <tr
                key={r.id || r.name}
                className={canView ? "click" : undefined}
                onClick={canView ? () => navigate(`/routes/${env}/${encodeURIComponent(r.id)}`) : undefined}
                title={canView ? `id ${r.id}${r.serviceId ? ` · service ${r.serviceId}` : ""}` : "상세조회 권한이 없습니다"}
              >
                <td title={r.name ? (r.desc ? `${r.name}\n${r.desc}` : r.name) : "(이름 없음)"}>
                  <span className="cell-1">
                    <span className="name">{r.name || <span className="muted">(이름 없음)</span>}</span>
                    {r.internal && (
                      <span className="badge neutral" style={{ marginLeft: 6 }}>
                        내부용
                      </span>
                    )}
                  </span>
                  {r.desc && <span className="cell-sub">{r.desc}</span>}
                </td>
                <td className="mono" title={r.uri} style={{ color: "var(--gray-800)" }}>
                  {r.uri || <span className="muted">—</span>}
                </td>
                <td>
                  {r.methods.length ? (
                    <BadgeList items={r.methods} mono max={2} />
                  ) : (
                    <span className="badge neutral" title="methods 가 없으면 모든 메서드를 받습니다">
                      ALL
                    </span>
                  )}
                </td>
                <td>
                  {!r.hasAuth ? (
                    <span className="badge warning" title="plugins · shi-auth 가 없습니다 — 그룹 제한 없이 호출할 수 있습니다">
                      <span className="dot" />
                      전체 허용
                    </span>
                  ) : r.groups.length === 0 ? (
                    <span className="badge error" title="shi-auth 는 있는데 허용 그룹이 비어 있습니다 — 어떤 Consumer 도 호출할 수 없습니다">
                      <span className="dot" />
                      허용 그룹 없음
                    </span>
                  ) : (
                    <BadgeList items={r.groups} variant="primary" mono max={2} />
                  )}
                </td>
                <td>
                  <span className={"badge " + (r.status === 1 ? "success" : "neutral")}>
                    <span className="dot" />
                    {r.status === 1 ? "활성" : "비활성"}
                  </span>
                </td>
                <td className="mono">{fmtEpoch(r.updateTime)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <div className="footer-meta">
        <span>
          {list ? (rows.length !== visibleTotal ? `${rows.length} / ${visibleTotal}건` : `총 ${visibleTotal}건`) : ""}
          {list && !showInternal && internalCount > 0 ? ` · 내부용 ${internalCount}건 숨김` : ""}
        </span>
        <span>GET /apisix/admin/routes · {env === "dev" ? "개발" : "운영"}</span>
      </div>
    </div>
  );
}

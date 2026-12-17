import { useMemo, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router";
import { EnvTabs, FetchMeta, ListError, matchAll, SearchBox } from "../components/ListParts";
import { IconPlus } from "../components/Icons";
import { Empty, Loading } from "../components/StateBlock";
import { fmtEpoch } from "../lib/format";
import type { Env, ResourceList, RouteSummary, ServiceSummary } from "../lib/types";
import { useAuxList, useGatewayList } from "../lib/useGatewayList";

/**
 * Service 목록 — 로그인한 모두가 본다. upstream · 플러그인은 상세 화면에서 본다.
 * Route 수를 누르면 그 Service 의 Route 만 걸러 본 Route 목록으로 간다.
 */
export default function ServicesScreen() {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const env: Env = params.get("env") === "prod" ? "prod" : "dev";
  const { list, all, error, loading, reload } = useGatewayList<ResourceList<ServiceSummary>>("services", env);
  const routes = useAuxList<ResourceList<RouteSummary>>("routes", env);
  const [q, setQ] = useState("");

  const routeCount = useMemo(() => {
    const m = new Map<string, number>();
    for (const r of routes?.items ?? []) if (r.serviceId) m.set(r.serviceId, (m.get(r.serviceId) ?? 0) + 1);
    return m;
  }, [routes]);
  const items = useMemo(() => list?.items ?? [], [list]);
  const rows = items.filter((s) => matchAll([s.id, s.name, s.desc, s.namePrefix, s.logKey, s.specUrl], q));
  const canView = !!list?.permissions.view;
  const routesLink = (id: string) => `/routes?${env === "dev" ? "" : `env=${env}&`}service=${encodeURIComponent(id)}`;

  return (
    <div className="main-inner wide">
      <div className="page-header" style={{ marginBottom: 16 }}>
        <div>
          <h1 className="page-title">Service 목록</h1>
          <p className="page-sub">
            여러 Route 가 함께 쓰는 Upstream·플러그인 묶음입니다.
            {canView ? " 행을 누르면 상세 화면으로 이동합니다." : " 상세 화면은 'Service 상세조회' 권한이 있어야 볼 수 있습니다."}
          </p>
        </div>
        <div className="page-actions">
          {list?.permissions.create && (
            <button className="btn md solid-primary" onClick={() => navigate(`/services/${env}/new`)}>
              <IconPlus /> 새 Service
            </button>
          )}
        </div>
      </div>

      <EnvTabs env={env} onChange={(e) => setParams(e === "dev" ? {} : { env: e }, { replace: true })} count={(e) => all[e]?.total} />

      <div className="toolbar">
        <SearchBox value={q} onChange={setQ} placeholder="id · name · 접두어 · log-key 검색" />
        <FetchMeta fetchedAt={list?.fetchedAt} version={list?.gatewayVersion} loading={loading} onRefresh={() => void reload()} />
      </div>
      <ListError error={error} hasList={!!list} />

      <div className="table-scroll">
        <table className="kw-table one-line" style={{ minWidth: 900 }}>
          <colgroup>
            <col style={{ width: 160 }} />
            <col />
            <col style={{ width: 150 }} />
            <col style={{ width: 120 }} />
            <col style={{ width: 90 }} />
            <col style={{ width: 160 }} />
          </colgroup>
          <thead>
            <tr>
              <th>id</th>
              <th>name</th>
              <th title="labels.name_prefix — 이 Service 의 Route 이름 접두어">name 접두어</th>
              <th title="plugins.shi-log.key">log-key</th>
              <th title="service_id 로 이 Service 를 쓰는 Route — 누르면 Route 목록으로">Route</th>
              <th>수정일시</th>
            </tr>
          </thead>
          <tbody>
            {!list && loading && (
              <tr>
                <td colSpan={6}>
                  <Loading message="Service 목록을 불러오는 중…" />
                </td>
              </tr>
            )}
            {list && rows.length === 0 && (
              <tr>
                <td colSpan={6}>
                  <Empty message={items.length === 0 ? "등록된 Service 가 없습니다." : "조건에 맞는 Service 가 없습니다."} />
                </td>
              </tr>
            )}
            {rows.map((s) => (
              <tr key={s.id} className={canView ? "click" : undefined} onClick={canView ? () => navigate(`/services/${env}/${encodeURIComponent(s.id)}`) : undefined}
                title={canView ? undefined : "상세조회 권한이 없습니다"}>
                <td className="mono" style={{ color: "var(--gray-800)" }} title={s.id}>{s.id}</td>
                <td>
                  <span className="cell-1 name">{s.name || <span className="muted">(이름 없음)</span>}</span>
                  {s.desc && <span className="cell-sub">{s.desc}</span>}
                </td>
                <td className="mono">{s.namePrefix || <span className="muted">—</span>}</td>
                <td className="mono">{s.logKey || <span className="muted">—</span>}</td>
                <td className="mono">
                  {routeCount.get(s.id) ? (
                    <Link to={routesLink(s.id)} onClick={(e) => e.stopPropagation()} title="이 Service 의 Route 보기">
                      {routeCount.get(s.id)}
                    </Link>
                  ) : (
                    <span className="muted">0</span>
                  )}
                </td>
                <td className="mono">{fmtEpoch(s.updateTime)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="footer-meta">
        <span>{list ? (rows.length === items.length ? `총 ${items.length}건` : `${rows.length} / ${items.length}건`) : ""}</span>
        <span>GET /apisix/admin/services · {env === "dev" ? "개발" : "운영"}</span>
      </div>
    </div>
  );
}

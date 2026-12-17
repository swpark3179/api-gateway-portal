import { useMemo, useState } from "react";
import { useNavigate, useSearchParams } from "react-router";
import { EnvTabs, FetchMeta, ListError, matchAll, SearchBox } from "../components/ListParts";
import { IconPlus } from "../components/Icons";
import { Empty, Loading, Notice } from "../components/StateBlock";
import { fmtClock, fmtEpoch } from "../lib/format";
import { api, ApiError } from "../lib/http";
import type { Env, HealthChecker, HealthList, ResourceList, UpstreamSummary } from "../lib/types";
import { useGatewayList } from "../lib/useGatewayList";

export const isHealthy = (s: string) => s === "healthy" || s === "mostly_healthy";

/** 헬스 상태 배지 — 체커가 본 노드 중 healthy 수 */
export function HealthBadge({ checker }: { checker: HealthChecker | undefined }) {
  if (!checker) return <span className="badge neutral" title="게이트웨이에 헬스체커가 아직 없습니다 (요청이 들어오면 생깁니다)">체커 없음</span>;
  const ok = checker.nodes.filter((n) => isHealthy(n.status)).length;
  const total = checker.nodes.length;
  const cls = ok === total ? "success" : ok === 0 ? "error" : "warning";
  const label = ok === total ? "정상" : ok === 0 ? "이상" : "일부 이상";
  return (
    <span className={"badge " + cls} title={checker.nodes.map((n) => `${n.host}:${n.port ?? ""} ${n.status}`).join("\n")}>
      <span className="dot" />
      {label} {ok}/{total}
    </span>
  );
}

/**
 * Upstream 목록 — 로그인한 모두가 본다. 헬스 상태는 Control API 로 조회한다 (버튼).
 * timeout · type · 사용처는 상세 화면에서 본다.
 */
export default function UpstreamsScreen() {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const env: Env = params.get("env") === "prod" ? "prod" : "dev";
  const { list, all, error, loading, reload } = useGatewayList<ResourceList<UpstreamSummary>>("upstreams", env);
  const [q, setQ] = useState("");
  const [health, setHealth] = useState<Partial<Record<Env, HealthList>>>({});
  const [healthError, setHealthError] = useState<string | null>(null);
  const [checking, setChecking] = useState(false);

  const items = useMemo(() => list?.items ?? [], [list]);
  const rows = items.filter((u) =>
    matchAll([u.id, u.name, u.desc, u.type, u.nodeLabel, u.serviceName, ...u.nodes.map((n) => `${n.host}:${n.port ?? ""}`)], q),
  );
  const checkers = useMemo(() => new Map((health[env]?.checkers ?? []).map((c) => [c.srcId, c])), [health, env]);
  const canView = !!list?.permissions.view;

  const checkHealth = async () => {
    setChecking(true);
    setHealthError(null);
    try {
      const h = await api<HealthList>(`/api/gateways/${env}/upstreams/health`);
      setHealth((m) => ({ ...m, [env]: h }));
    } catch (e) {
      setHealthError(e instanceof ApiError ? e.message : String(e));
    } finally {
      setChecking(false);
    }
  };

  return (
    <div className="main-inner wide">
      <div className="page-header" style={{ marginBottom: 16 }}>
        <div>
          <h1 className="page-title">Upstream 목록</h1>
          <p className="page-sub">
            Route·Service 가 요청을 넘기는 백엔드 노드 묶음입니다.
            {canView ? " 행을 누르면 상세 화면으로 이동합니다." : " 상세 화면은 'Upstream 상세조회' 권한이 있어야 볼 수 있습니다."}
          </p>
        </div>
        <div className="page-actions">
          {list?.permissions.create && (
            <button className="btn md solid-primary" onClick={() => navigate(`/upstreams/${env}/new`)}>
              <IconPlus /> 새 Upstream
            </button>
          )}
        </div>
      </div>

      <EnvTabs env={env} onChange={(e) => setParams(e === "dev" ? {} : { env: e }, { replace: true })} count={(e) => all[e]?.total} />

      <div className="toolbar">
        <SearchBox value={q} onChange={setQ} placeholder="id · name · 노드 검색" />
        <button className="btn sm outline" onClick={() => void checkHealth()} disabled={checking} title="Control API(/v1/healthcheck)로 노드 상태를 읽습니다">
          {checking ? "조회 중…" : "헬스 상태 조회"}
        </button>
        {health[env] && <span className="muted" style={{ fontSize: 12 }}>헬스 {fmtClock(health[env]!.checkedAt)}</span>}
        <FetchMeta fetchedAt={list?.fetchedAt} version={list?.gatewayVersion} loading={loading} onRefresh={() => void reload()} />
      </div>

      {healthError && (
        <div style={{ marginBottom: 12 }}>
          <Notice kind="warning">
            <div>
              <b>헬스 상태를 읽지 못했습니다.</b>
              <div>{healthError}</div>
            </div>
          </Notice>
        </div>
      )}
      <ListError error={error} hasList={!!list} />

      <div className="table-scroll">
        <table className="kw-table one-line" style={{ minWidth: 860 }}>
          <colgroup>
            <col style={{ width: 170 }} />
            <col />
            <col style={{ width: 280 }} />
            <col style={{ width: 160 }} />
            <col style={{ width: 160 }} />
          </colgroup>
          <thead>
            <tr>
              <th>id</th>
              <th>name</th>
              <th>nodes</th>
              <th title="checks 설정 · 헬스 상태 (Control API)">헬스체크</th>
              <th>수정일시</th>
            </tr>
          </thead>
          <tbody>
            {!list && loading && (
              <tr>
                <td colSpan={5}>
                  <Loading message="Upstream 목록을 불러오는 중…" />
                </td>
              </tr>
            )}
            {list && rows.length === 0 && (
              <tr>
                <td colSpan={5}>
                  <Empty message={items.length === 0 ? "등록된 Upstream 이 없습니다." : "조건에 맞는 Upstream 이 없습니다."} />
                </td>
              </tr>
            )}
            {rows.map((u) => {
              const checks = u.activeCheck || u.passiveCheck;
              return (
                <tr key={u.id} className={canView ? "click" : undefined} onClick={canView ? () => navigate(`/upstreams/${env}/${encodeURIComponent(u.id)}`) : undefined}
                  title={canView ? undefined : "상세조회 권한이 없습니다"}>
                  <td className="mono" style={{ color: "var(--gray-800)" }} title={u.id}>{u.id}</td>
                  <td>
                    <span className="cell-1 name">{u.name || <span className="muted">(이름 없음)</span>}</span>
                    {u.desc && <span className="cell-sub">{u.desc}</span>}
                  </td>
                  <td className="mono" title={u.serviceName ? `${u.discoveryType} · ${u.serviceName}` : u.nodes.map((n) => `${n.host}:${n.port ?? ""} (weight ${n.weight ?? "-"})`).join("\n")}>
                    {u.serviceName ? (
                      <span><span className="badge info">{u.discoveryType || "discovery"}</span> {u.serviceName}</span>
                    ) : (
                      <>
                        {u.scheme && u.scheme !== "http" && <span className="badge neutral" style={{ marginRight: 4 }}>{u.scheme}</span>}
                        {u.nodeLabel || <span className="muted">—</span>}
                      </>
                    )}
                  </td>
                  <td>
                    {!checks ? (
                      <span className="muted">없음</span>
                    ) : health[env] ? (
                      <HealthBadge checker={checkers.get(u.id)} />
                    ) : (
                      <span className="badge-row">
                        {u.activeCheck && <span className="badge primary">active</span>}
                        {u.passiveCheck && <span className="badge primary">passive</span>}
                      </span>
                    )}
                  </td>
                  <td className="mono">{fmtEpoch(u.updateTime)}</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      <div className="footer-meta">
        <span>{list ? (rows.length === items.length ? `총 ${items.length}건` : `${rows.length} / ${items.length}건`) : ""}</span>
        <span>GET /apisix/admin/upstreams · {env === "dev" ? "개발" : "운영"}</span>
      </div>
    </div>
  );
}

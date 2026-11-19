import { useEffect, useState } from "react";
import { Link } from "react-router";
import { IconX } from "../components/Icons";
import ResourceDetail, { type FormProps } from "../components/ResourceDetail";
import { Empty, Loading, Notice } from "../components/StateBlock";
import { api, ApiError } from "../lib/http";
import { UPSTREAM_TYPES, upstreamAdapter, type UpstreamForm } from "../lib/resourceForms";
import type { Env, HealthReport, ResourceDetail as Detail, ResourceList, RouteList, ServiceSummary } from "../lib/types";
import { isHealthy } from "./UpstreamsScreen";

function Label({ text, req, chg }: { text: string; req?: boolean; chg?: boolean }) {
  return (
    <label className="field-label">
      {text}
      {req && <span className="req">*</span>}
      {chg && <span className="chg">변경</span>}
    </label>
  );
}

function UpstreamFormView({ form, patch, changed, readOnly, isNew, raw }: FormProps<UpstreamForm>) {
  const cls = (k: string, extra = "") => "text-input " + extra + (changed.has(k) ? " changed" : "");
  const discovery = typeof raw.service_name === "string" && raw.service_name !== "";
  const checks = typeof raw.checks === "object" && raw.checks !== null ? (raw.checks as Record<string, unknown>) : null;
  const setNode = (i: number, p: Partial<UpstreamForm["nodes"][number]>) =>
    patch({ nodes: form.nodes.map((n, j) => (j === i ? { ...n, ...p } : n)) });

  return (
    <div style={{ display: "grid", gap: 16 }}>
      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">Upstream 정보</h3>
        <div className="form-grid">
          <div>
            <Label text="id" chg={changed.has("id")} />
            <input className={cls("id", "mono")} value={form.id} readOnly={!isNew || readOnly} placeholder={isNew ? "비워 두면 게이트웨이가 정합니다" : ""}
              onChange={(e) => patch({ id: e.target.value })} />
            <div className="field-hint">{isNew ? "영문·숫자·-·_·. 1~64자. 등록 후에는 바꿀 수 없습니다." : "id 는 바꿀 수 없습니다."}</div>
          </div>
          <div>
            <Label text="name" chg={changed.has("name")} />
            <input className={cls("name")} value={form.name} readOnly={readOnly} onChange={(e) => patch({ name: e.target.value })} placeholder="ERP 수주 서버" />
          </div>
          <div className="full">
            <Label text="desc" chg={changed.has("desc")} />
            <input className={cls("desc")} value={form.desc} readOnly={readOnly} onChange={(e) => patch({ desc: e.target.value })} />
          </div>
          <div>
            <Label text="type (로드밸런싱)" chg={changed.has("type")} />
            <select className={cls("type")} value={form.type} disabled={readOnly} onChange={(e) => patch({ type: e.target.value })}>
              {UPSTREAM_TYPES.map((t) => (
                <option key={t} value={t}>{t}</option>
              ))}
            </select>
            {form.type === "chash" && <div className="field-hint">chash 는 hash_on · key 설정이 필요합니다 — JSON 탭에서 편집하세요.</div>}
          </div>
          <div>
            <Label text="scheme" chg={changed.has("scheme")} />
            <select className={cls("scheme")} value={form.scheme} disabled={readOnly} onChange={(e) => patch({ scheme: e.target.value })}>
              <option value="">(기본: http)</option>
              {["http", "https", "grpc", "grpcs", "tcp", "tls", "udp", "kafka"].map((s) => (
                <option key={s} value={s}>{s}</option>
              ))}
            </select>
          </div>
        </div>
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">
          노드
          {changed.has("nodes") && <span className="badge primary">변경</span>}
        </h3>
        {discovery ? (
          <Notice kind="info">
            서비스 디스커버리를 씁니다 — <b>{String(raw.discovery_type ?? "")}</b> · <span style={{ fontFamily: "var(--font-mono)" }}>{String(raw.service_name)}</span>.
            노드는 게이트웨이가 찾습니다. 바꾸려면 JSON 탭에서 편집하세요.
          </Notice>
        ) : (
          <>
            <div className="contact-row" style={{ gridTemplateColumns: "1fr 120px 100px 32px", marginBottom: 4 }}>
              <span className="field-label" style={{ margin: 0 }}>host</span>
              <span className="field-label" style={{ margin: 0 }}>port</span>
              <span className="field-label" style={{ margin: 0 }}>weight</span>
              <span />
            </div>
            {form.nodes.map((n, i) => (
              <div key={i} className="contact-row" style={{ gridTemplateColumns: "1fr 120px 100px 32px" }}>
                <input className="text-input mono" value={n.host} placeholder="10.0.0.1 또는 도메인" readOnly={readOnly} onChange={(e) => setNode(i, { host: e.target.value })} />
                <input className="text-input mono" value={n.port} placeholder="8080" inputMode="numeric" readOnly={readOnly} onChange={(e) => setNode(i, { port: e.target.value })} />
                <input className="text-input mono" value={n.weight} placeholder="1" inputMode="numeric" readOnly={readOnly} onChange={(e) => setNode(i, { weight: e.target.value })} />
                {!readOnly && (
                  <button className="icon-btn" title="행 삭제" onClick={() => patch({ nodes: form.nodes.filter((_, j) => j !== i) })}>
                    <IconX />
                  </button>
                )}
              </div>
            ))}
            {form.nodes.length === 0 && <div className="muted" style={{ fontSize: 13, marginBottom: 8 }}>노드가 없습니다.</div>}
            {!readOnly && (
              <button className="btn sm outline" onClick={() => patch({ nodes: [...form.nodes, { host: "", port: "", weight: "1" }] })}>
                노드 추가
              </button>
            )}
            <div className="field-hint">노드를 바꿔 저장하면 [{"{host, port, weight}"}] 배열 표기로 저장됩니다.</div>
          </>
        )}
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">timeout (초)</h3>
        <div className="form-grid" style={{ gridTemplateColumns: "repeat(3, 1fr)" }}>
          {(["connect", "send", "read"] as const).map((k) => (
            <div key={k}>
              <Label text={k} chg={changed.has(k)} />
              <input className={cls(k, "mono")} value={form[k]} placeholder="기본값" readOnly={readOnly} onChange={(e) => patch({ [k]: e.target.value } as Partial<UpstreamForm>)} />
            </div>
          ))}
        </div>
        <div className="field-hint">비우면 APISIX 기본값을 씁니다.</div>
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">헬스체크 (checks)</h3>
        {checks ? (
          <div className="badge-wrap">
            {"active" in checks && <span className="badge primary">active — 게이트웨이가 주기적으로 노드를 검사</span>}
            {"passive" in checks && <span className="badge primary">passive — 실제 요청 결과로 판단</span>}
          </div>
        ) : (
          <span className="muted" style={{ fontSize: 13 }}>설정되어 있지 않습니다.</span>
        )}
        <div className="field-hint">checks 의 세부 값은 JSON 탭에서 편집합니다. 노드 상태는 '헬스 상태' 탭에서 봅니다.</div>
      </div>
    </div>
  );
}

function HealthTab({ detail }: { detail: Detail }) {
  const [report, setReport] = useState<HealthReport | null>(null);
  const [error, setError] = useState<string | null>(null);
  const load = () => {
    setError(null);
    setReport(null);
    api<HealthReport>(`/api/gateways/${detail.env}/upstreams/${encodeURIComponent(detail.id)}/health`)
      .then(setReport)
      .catch((e) => setError(e instanceof ApiError ? e.message : String(e)));
  };
  useEffect(load, [detail.env, detail.id]);

  return (
    <div className="card-surface" style={{ padding: 24 }}>
      <div className="section-title" style={{ marginBottom: 12 }}>
        <h3 className="card-title" style={{ margin: 0 }}>
          노드 헬스 상태 {report?.checker && <span className="badge neutral" style={{ fontFamily: "var(--font-mono)" }}>{report.checker.kind || "?"}</span>}
        </h3>
        <button className="btn sm outline" onClick={load}>다시 조회</button>
      </div>
      {error && <Notice kind="warning">{error}</Notice>}
      {!error && !report && <Loading />}
      {report && !report.checker && <Notice kind="info">{report.message}</Notice>}
      {report?.checker && (
        <table className="kw-table">
          <thead>
            <tr>
              <th>노드</th>
              <th>상태</th>
              <th title="연속 성공">success</th>
              <th>http 실패</th>
              <th>tcp 실패</th>
              <th>timeout 실패</th>
            </tr>
          </thead>
          <tbody>
            {report.checker.nodes.map((n) => (
              <tr key={`${n.ip}:${n.port}`}>
                <td className="mono" style={{ color: "var(--gray-800)" }}>
                  {n.host}:{n.port ?? ""}
                  {n.host !== n.ip && <span className="cell-sub">{n.ip}</span>}
                </td>
                <td>
                  <span className={"badge " + (isHealthy(n.status) ? "success" : n.status === "unknown" ? "neutral" : "error")}>
                    <span className="dot" />
                    {n.status}
                  </span>
                </td>
                <td className="mono">{n.success ?? "—"}</td>
                <td className="mono">{n.httpFailure ?? "—"}</td>
                <td className="mono">{n.tcpFailure ?? "—"}</td>
                <td className="mono">{n.timeoutFailure ?? "—"}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <div className="field-hint">게이트웨이 Control API(/v1/healthcheck/upstreams/{detail.id})가 보고한 상태입니다.</div>
    </div>
  );
}

function UsageTab({ detail }: { detail: Detail }) {
  const [services, setServices] = useState<ServiceSummary[] | null>(null);
  const [routes, setRoutes] = useState<RouteList | null>(null);
  useEffect(() => {
    api<ResourceList<ServiceSummary>>(`/api/gateways/${detail.env}/services`).then((l) => setServices(l.items)).catch(() => setServices([]));
    api<RouteList>(`/api/gateways/${detail.env}/routes`).then(setRoutes).catch(() => setRoutes(null));
  }, [detail.env]);
  const svc = (services ?? []).filter((s) => s.upstreamId === detail.id);
  const rts = (routes?.items ?? []).filter((r) => r.upstreamId === detail.id);
  const env: Env = detail.env;
  if (!services) return <Loading />;
  return (
    <div style={{ display: "grid", gap: 16 }}>
      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">이 Upstream 을 쓰는 Service <span className="badge neutral">{svc.length}</span></h3>
        {svc.length === 0 ? <Empty message="없습니다." /> : (
          <ul className="error-list" style={{ fontSize: 13 }}>
            {svc.map((s) => (
              <li key={s.id}>
                <Link to={`/services/${env}/${encodeURIComponent(s.id)}`} style={{ fontFamily: "var(--font-mono)" }}>{s.id}</Link> {s.name}
              </li>
            ))}
          </ul>
        )}
      </div>
      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">upstream_id 로 직접 쓰는 Route <span className="badge neutral">{rts.length}</span></h3>
        {rts.length === 0 ? <Empty message="없습니다." /> : (
          <ul className="error-list" style={{ fontSize: 13 }}>
            {rts.map((r) => <li key={r.id}><span style={{ fontFamily: "var(--font-mono)" }}>{r.name}</span> {r.uri}</li>)}
          </ul>
        )}
        <div className="field-hint">쓰는 곳이 있으면 게이트웨이가 삭제를 거절합니다.</div>
      </div>
    </div>
  );
}

export default function UpstreamDetailScreen() {
  return (
    <ResourceDetail
      adapter={upstreamAdapter}
      renderForm={(p) => <UpstreamFormView {...p} />}
      extraTabs={[
        { key: "health", label: "헬스 상태", render: (d) => <HealthTab detail={d} /> },
        { key: "usage", label: "사용처", render: (d) => <UsageTab detail={d} /> },
      ]}
    />
  );
}

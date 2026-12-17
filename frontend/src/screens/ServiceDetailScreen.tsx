import { useEffect, useState } from "react";
import { Link, useParams } from "react-router";
import ResourceDetail, { type FormProps } from "../components/ResourceDetail";
import { Empty, Loading, Notice } from "../components/StateBlock";
import { api } from "../lib/http";
import { serviceAdapter, type ServiceForm } from "../lib/resourceForms";
import type { Env, ResourceDetail as Detail, ResourceList, RouteList, UpstreamSummary } from "../lib/types";

function Label({ text, chg }: { text: string; chg?: boolean }) {
  return (
    <label className="field-label">
      {text}
      {chg && <span className="chg">변경</span>}
    </label>
  );
}

function ServiceFormView({ form, patch, changed, readOnly, isNew, raw, upstreams }: FormProps<ServiceForm> & { upstreams: UpstreamSummary[] | null }) {
  const cls = (k: string, extra = "") => "text-input " + extra + (changed.has(k) ? " changed" : "");
  const inline = typeof raw.upstream === "object" && raw.upstream !== null;
  const known = upstreams?.some((u) => u.id === form.upstreamId);
  const env: Env = useParams().env === "prod" ? "prod" : "dev";

  return (
    <div style={{ display: "grid", gap: 16 }}>
      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">Service 정보</h3>
        <div className="form-grid">
          <div>
            <Label text="id" chg={changed.has("id")} />
            <input className={cls("id", "mono")} value={form.id} readOnly={!isNew || readOnly} placeholder={isNew ? "비워 두면 게이트웨이가 정합니다" : ""}
              onChange={(e) => patch({ id: e.target.value })} />
            <div className="field-hint">{isNew ? "영문·숫자·-·_·. 1~64자. 등록 후에는 바꿀 수 없습니다." : "id 는 바꿀 수 없습니다."}</div>
          </div>
          <div>
            <Label text="name" chg={changed.has("name")} />
            <input className={cls("name")} value={form.name} readOnly={readOnly} onChange={(e) => patch({ name: e.target.value })} placeholder="ERP" />
          </div>
          <div className="full">
            <Label text="desc" chg={changed.has("desc")} />
            <input className={cls("desc")} value={form.desc} readOnly={readOnly} onChange={(e) => patch({ desc: e.target.value })} />
          </div>
        </div>
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">Upstream</h3>
        <Label text="upstream_id" chg={changed.has("upstreamId")} />
        <select className={cls("upstreamId", "mono")} value={form.upstreamId} disabled={readOnly || !upstreams} onChange={(e) => patch({ upstreamId: e.target.value })}>
          <option value="">(지정 안 함)</option>
          {form.upstreamId && upstreams && !known && <option value={form.upstreamId}>{form.upstreamId} (목록에 없음)</option>}
          {(upstreams ?? []).map((u) => (
            <option key={u.id} value={u.id}>
              {u.id}{u.name ? ` · ${u.name}` : ""}{u.nodeLabel ? ` (${u.nodeLabel})` : u.serviceName ? ` (${u.serviceName})` : ""}
            </option>
          ))}
        </select>
        {form.upstreamId && known && (
          <div className="field-hint">
            <Link to={`/upstreams/${env}/${encodeURIComponent(form.upstreamId)}`}>Upstream '{form.upstreamId}' 상세 보기</Link>
          </div>
        )}
        {inline && (
          <div style={{ marginTop: 12 }}>
            <Notice kind="info">이 Service 는 인라인 upstream 을 가지고 있습니다. 인라인 upstream 은 JSON 탭에서 편집하세요.</Notice>
          </div>
        )}
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">labels</h3>
        <div className="form-grid">
          <div className="full">
            <Label text="spec_url — API 명세(OpenAPI) 문서 주소" chg={changed.has("specUrl")} />
            <input className={cls("specUrl", "mono")} value={form.specUrl} readOnly={readOnly} placeholder="http://erp.internal/v3/api-docs" onChange={(e) => patch({ specUrl: e.target.value })} />
          </div>
          <div>
            <Label text="name_prefix — Route 이름 접두어" chg={changed.has("namePrefix")} />
            <input className={cls("namePrefix", "mono")} value={form.namePrefix} readOnly={readOnly} placeholder="EP_ERP_" onChange={(e) => patch({ namePrefix: e.target.value })} />
          </div>
          <div>
            <Label text="path_prefix — Route 경로 접두사" chg={changed.has("pathPrefix")} />
            <input className={cls("pathPrefix", "mono")} value={form.pathPrefix} readOnly={readOnly} placeholder="/api/v1/erp" onChange={(e) => patch({ pathPrefix: e.target.value })} />
            <div className="field-hint">새 Route with Spec 에서 경로 접두사 기본값으로 씁니다 (Route uri = 접두사 + 스펙 경로).</div>
          </div>
        </div>
        <div className="field-hint">labels 값에는 공백을 넣을 수 없습니다 (게이트웨이 제약). 다른 라벨은 그대로 둡니다.</div>
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">플러그인</h3>
        <div style={{ display: "grid", gap: 12 }}>
          <label className="switch-row">
            <input type="checkbox" checked={form.jwtAuth} disabled={readOnly} onChange={(e) => patch({ jwtAuth: e.target.checked })} />
            jwt-auth — 이 Service 의 Route 는 Consumer JWT 토큰이 있어야 호출할 수 있다
            {changed.has("jwtAuth") && <span className="badge primary">변경</span>}
          </label>
          <label className="switch-row">
            <input type="checkbox" checked={form.personalAuth} disabled={readOnly} onChange={(e) => patch({ personalAuth: e.target.checked })} />
            개인 식별기능 (shi-personal-auth)
            {changed.has("personalAuth") && <span className="badge primary">변경</span>}
          </label>
          <div>
            <Label text="log-key (plugins.shi-log.key)" chg={changed.has("logKey")} />
            <input className={cls("logKey", "mono")} style={{ maxWidth: 320 }} value={form.logKey} readOnly={readOnly} placeholder="비우면 shi-log 를 뗍니다" onChange={(e) => patch({ logKey: e.target.value })} />
          </div>
        </div>
        <div className="field-hint">켤 때 이미 설정이 있으면 그 값은 그대로 둡니다. 다른 플러그인은 JSON 탭에서 편집합니다.</div>
      </div>
    </div>
  );
}

function RoutesTab({ detail }: { detail: Detail }) {
  const [routes, setRoutes] = useState<RouteList | null>(null);
  useEffect(() => {
    api<RouteList>(`/api/gateways/${detail.env}/routes`).then(setRoutes).catch(() => setRoutes(null));
  }, [detail.env]);
  if (!routes) return <Loading />;
  const rows = routes.items.filter((r) => r.serviceId === detail.id);
  return (
    <div className="card-surface" style={{ padding: 24 }}>
      <div className="section-title">
        <h3 className="card-title" style={{ margin: 0 }}>이 Service 를 쓰는 Route <span className="badge neutral">{rows.length}</span></h3>
        <Link to={`/routes?${detail.env === "dev" ? "" : `env=${detail.env}&`}service=${encodeURIComponent(detail.id)}`}>Route 목록에서 보기</Link>
      </div>
      {rows.length === 0 ? (
        <Empty message="이 Service 를 쓰는 Route 가 없습니다." />
      ) : (
        <table className="kw-table one-line">
          <thead>
            <tr><th>name</th><th>uri</th><th style={{ width: 120 }}>status</th></tr>
          </thead>
          <tbody>
            {rows.map((r) => (
              <tr key={r.id}>
                <td className="name"><Link to={`/routes/${detail.env}/${encodeURIComponent(r.id)}`}>{r.name}</Link></td>
                <td className="mono">{r.uri}</td>
                <td><span className={"badge " + (r.status === 1 ? "success" : "neutral")}><span className="dot" />{r.status === 1 ? "활성" : "비활성"}</span></td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <div className="field-hint">Route 가 쓰고 있는 Service 는 게이트웨이가 삭제를 거절합니다.</div>
    </div>
  );
}

export default function ServiceDetailScreen() {
  const env: Env = useParams().env === "prod" ? "prod" : "dev";
  const [upstreams, setUpstreams] = useState<UpstreamSummary[] | null>(null);
  useEffect(() => {
    api<ResourceList<UpstreamSummary>>(`/api/gateways/${env}/upstreams`).then((l) => setUpstreams(l.items)).catch(() => setUpstreams([]));
  }, [env]);
  return (
    <ResourceDetail
      adapter={serviceAdapter}
      renderForm={(p) => <ServiceFormView {...p} upstreams={upstreams} />}
      extraTabs={[{ key: "routes", label: "Route", render: (d) => <RoutesTab detail={d} /> }]}
    />
  );
}

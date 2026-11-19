import { useEffect, useState } from "react";
import { Link, useParams } from "react-router";
import { IconX } from "../components/Icons";
import ResourceDetail, { type FormProps } from "../components/ResourceDetail";
import { Notice } from "../components/StateBlock";
import { api } from "../lib/http";
import { METHODS, routeAdapter, type RouteForm } from "../lib/resourceForms";
import type { ConsumerList, Env, ResourceList, ServiceSummary, UpstreamSummary } from "../lib/types";

function Label({ text, req, chg }: { text: string; req?: boolean; chg?: boolean }) {
  return (
    <label className="field-label">
      {text}
      {req && <span className="req">*</span>}
      {chg && <span className="chg">변경</span>}
    </label>
  );
}

interface Aux {
  services: ServiceSummary[] | null;
  upstreams: UpstreamSummary[] | null;
  groupHints: string[];
}

function RouteFormView({ form, patch, changed, readOnly, isNew, raw, aux }: FormProps<RouteForm> & { aux: Aux }) {
  const env: Env = useParams().env === "prod" ? "prod" : "dev";
  const [groupInput, setGroupInput] = useState("");
  const cls = (k: string, extra = "") => "text-input " + extra + (changed.has(k) ? " changed" : "");
  const svc = aux.services?.find((s) => s.id === form.serviceId);
  const upId = typeof raw.upstream_id === "string" || typeof raw.upstream_id === "number" ? String(raw.upstream_id) : "";
  const up = aux.upstreams?.find((u) => u.id === (upId || svc?.upstreamId));
  const inline = typeof raw.upstream === "object" && raw.upstream !== null;
  const addGroups = (text: string) => {
    const add = text.split(/[,\s]+/).map((s) => s.trim()).filter(Boolean).filter((g) => !form.groups.includes(g));
    if (add.length) patch({ groups: [...form.groups, ...add] });
    setGroupInput("");
  };
  const toggleMethod = (m: string) =>
    patch({ methods: form.methods.includes(m) ? form.methods.filter((x) => x !== m) : [...form.methods, m] });

  return (
    <div style={{ display: "grid", gap: 16 }}>
      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">Route 정보</h3>
        <div className="form-grid">
          <div>
            <Label text="id" chg={changed.has("id")} />
            <input className={cls("id", "mono")} value={form.id} readOnly={!isNew || readOnly} placeholder={isNew ? "비워 두면 게이트웨이가 정합니다" : ""}
              onChange={(e) => patch({ id: e.target.value })} />
          </div>
          <div>
            <Label text="name" chg={changed.has("name")} />
            <input className={cls("name", "mono")} value={form.name} readOnly={readOnly} onChange={(e) => patch({ name: e.target.value })}
              placeholder={svc?.namePrefix ? `${svc.namePrefix}…` : "EP_ERP_ORDER_LIST"} />
            {svc?.namePrefix && !form.name.startsWith(svc.namePrefix) && (
              <div className="field-hint">Service '{svc.id}' 의 이름 접두어는 <b style={{ fontFamily: "var(--font-mono)" }}>{svc.namePrefix}</b> 입니다.</div>
            )}
          </div>
          <div className="full">
            <Label text="desc" chg={changed.has("desc")} />
            <input className={cls("desc")} value={form.desc} readOnly={readOnly} onChange={(e) => patch({ desc: e.target.value })} />
          </div>
          <div>
            <label className="switch-row">
              <input type="checkbox" checked={form.enabled} disabled={readOnly} onChange={(e) => patch({ enabled: e.target.checked })} />
              status — {form.enabled ? "활성 (1)" : "비활성 (0) · 요청을 받지 않음"}
              {changed.has("enabled") && <span className="badge primary">변경</span>}
            </label>
          </div>
        </div>
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">경로</h3>
        <Label text="uri (여러 개면 콤마로 구분)" req chg={changed.has("uri")} />
        <input className={cls("uri", "mono")} value={form.uri} readOnly={readOnly} onChange={(e) => patch({ uri: e.target.value })} placeholder="/api/v1/erp/orders/*" />
        <div style={{ marginTop: 14 }}>
          <Label text="methods (하나도 고르지 않으면 모든 메서드)" chg={changed.has("methods")} />
          <div className="badge-wrap" style={{ gap: 12 }}>
            {METHODS.map((m) => (
              <label key={m} className="switch-row" style={{ fontFamily: "var(--font-mono)", fontSize: 12 }}>
                <input type="checkbox" checked={form.methods.includes(m)} disabled={readOnly} onChange={() => toggleMethod(m)} />
                {m}
              </label>
            ))}
          </div>
        </div>
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">연결</h3>
        <Label text="service_id" chg={changed.has("serviceId")} />
        <select className={cls("serviceId", "mono")} value={form.serviceId} disabled={readOnly || !aux.services} onChange={(e) => patch({ serviceId: e.target.value })}>
          <option value="">(지정 안 함)</option>
          {form.serviceId && aux.services && !svc && <option value={form.serviceId}>{form.serviceId} (목록에 없음)</option>}
          {(aux.services ?? []).map((s) => (
            <option key={s.id} value={s.id}>{s.id}{s.name ? ` · ${s.name}` : ""}</option>
          ))}
        </select>
        <div className="field-hint" style={{ display: "flex", gap: 12, flexWrap: "wrap" }}>
          {svc && <Link to={`/services/${env}/${encodeURIComponent(svc.id)}`}>Service '{svc.id}' 상세</Link>}
          {up && (
            <span>
              요청이 가는 곳: <Link to={`/upstreams/${env}/${encodeURIComponent(up.id)}`} style={{ fontFamily: "var(--font-mono)" }}>{up.id}</Link>{" "}
              <span style={{ fontFamily: "var(--font-mono)" }}>{up.nodeLabel || up.serviceName}</span>
              {upId ? " (Route 의 upstream_id)" : " (Service 의 upstream)"}
            </span>
          )}
        </div>
        {(upId || inline) && (
          <div style={{ marginTop: 12 }}>
            <Notice kind="info">이 Route 는 {upId ? `upstream_id(${upId})` : "인라인 upstream"} 를 직접 지정합니다. 바꾸려면 JSON 탭에서 편집하세요.</Notice>
          </div>
        )}
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">
          proxy-rewrite
          {["rewriteMode", "rewriteUri", "regexFrom", "regexTo"].some((k) => changed.has(k)) && <span className="badge primary">변경</span>}
        </h3>
        <div className="badge-wrap" style={{ gap: 16, marginBottom: 12 }}>
          {([["none", "없음 (받은 경로 그대로)"], ["uri", "uri 로 바꾸기"], ["regex", "정규식(regex_uri)"]] as const).map(([k, label]) => (
            <label key={k} className="switch-row">
              <input type="radio" name="rewrite" checked={form.rewriteMode === k} disabled={readOnly} onChange={() => patch({ rewriteMode: k })} />
              {label}
            </label>
          ))}
        </div>
        {form.rewriteMode === "uri" && (
          <input className={cls("rewriteUri", "mono")} value={form.rewriteUri} readOnly={readOnly} placeholder="/orders" onChange={(e) => patch({ rewriteUri: e.target.value })} />
        )}
        {form.rewriteMode === "regex" && (
          <div className="form-grid">
            <div>
              <Label text="패턴" chg={changed.has("regexFrom")} />
              <input className={cls("regexFrom", "mono")} value={form.regexFrom} readOnly={readOnly} placeholder="^/api/v1/erp/(.*)" onChange={(e) => patch({ regexFrom: e.target.value })} />
            </div>
            <div>
              <Label text="치환" chg={changed.has("regexTo")} />
              <input className={cls("regexTo", "mono")} value={form.regexTo} readOnly={readOnly} placeholder="/$1" onChange={(e) => patch({ regexTo: e.target.value })} />
            </div>
          </div>
        )}
        <div className="field-hint">headers · host 등 다른 proxy-rewrite 설정은 그대로 둡니다. 정규식이 여러 쌍이면 첫 쌍만 여기서 고칩니다.</div>
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">
          권한 (shi-auth)
          {(changed.has("authMode") || changed.has("groups")) && <span className="badge primary">변경</span>}
        </h3>
        <div className="badge-wrap" style={{ gap: 16, marginBottom: 12 }}>
          <label className="switch-row">
            <input type="radio" name="auth" checked={form.authMode === "groups"} disabled={readOnly} onChange={() => patch({ authMode: "groups" })} />
            권한그룹 지정 — 그룹이 겹치는 Consumer 만 호출
          </label>
          <label className="switch-row">
            <input type="radio" name="auth" checked={form.authMode === "public"} disabled={readOnly} onChange={() => patch({ authMode: "public" })} />
            전체 허용 — 권한 검사 없음
          </label>
        </div>
        {form.authMode === "public" ? (
          <Notice kind="warning">
            저장하면 <span style={{ fontFamily: "var(--font-mono)" }}>plugins.shi-auth</span> 를 지웁니다. 권한그룹과 관계없이 호출할 수 있게 됩니다.
          </Notice>
        ) : (
          <>
            <div className={"chips-input" + (changed.has("groups") ? " changed" : "")}>
              {form.groups.map((g) => (
                <span key={g} className="chip-tag">
                  {g}
                  {!readOnly && (
                    <button onClick={() => patch({ groups: form.groups.filter((x) => x !== g) })} title="빼기">
                      <IconX size={12} />
                    </button>
                  )}
                </span>
              ))}
              {!readOnly && (
                <input list="route-group-hints" value={groupInput} placeholder={form.groups.length ? "" : "그룹 입력 후 Enter"}
                  onChange={(e) => (/[,\s]$/.test(e.target.value) ? addGroups(e.target.value) : setGroupInput(e.target.value))}
                  onKeyDown={(e) => {
                    if (e.key === "Enter") {
                      e.preventDefault();
                      addGroups(groupInput);
                    } else if (e.key === "Backspace" && !groupInput && form.groups.length) patch({ groups: form.groups.slice(0, -1) });
                  }}
                  onBlur={() => groupInput && addGroups(groupInput)} />
              )}
              {readOnly && form.groups.length === 0 && <span className="muted" style={{ fontSize: 13 }}>없음</span>}
            </div>
            <datalist id="route-group-hints">
              {aux.groupHints.filter((g) => !form.groups.includes(g)).map((g) => <option key={g} value={g} />)}
            </datalist>
            {form.groups.length === 0 && (
              <div className="field-hint" style={{ color: "var(--red-700)" }}>허용 그룹이 비어 있으면 어떤 Consumer 도 호출할 수 없습니다.</div>
            )}
          </>
        )}
        <label className="switch-row" style={{ marginTop: 14 }}>
          <input type="checkbox" checked={form.personalAuth} disabled={readOnly} onChange={(e) => patch({ personalAuth: e.target.checked })} />
          개인 식별기능 (shi-personal-auth)
          {changed.has("personalAuth") && <span className="badge primary">변경</span>}
        </label>
      </div>
    </div>
  );
}

export default function RouteDetailScreen() {
  const env: Env = useParams().env === "prod" ? "prod" : "dev";
  const [aux, setAux] = useState<Aux>({ services: null, upstreams: null, groupHints: [] });
  useEffect(() => {
    api<ResourceList<ServiceSummary>>(`/api/gateways/${env}/services`).then((l) => setAux((a) => ({ ...a, services: l.items }))).catch(() => setAux((a) => ({ ...a, services: [] })));
    api<ResourceList<UpstreamSummary>>(`/api/gateways/${env}/upstreams`).then((l) => setAux((a) => ({ ...a, upstreams: l.items }))).catch(() => undefined);
    // 권한그룹 후보: Consumer 들이 가진 그룹
    api<ConsumerList>(`/api/gateways/${env}/consumers`)
      .then((l) => setAux((a) => ({ ...a, groupHints: [...new Set(l.items.flatMap((c) => c.groups))].sort() })))
      .catch(() => undefined);
  }, [env]);
  return <ResourceDetail adapter={routeAdapter} renderForm={(p) => <RouteFormView {...p} aux={aux} />} />;
}

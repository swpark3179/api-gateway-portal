import { useEffect, useMemo, useState } from "react";
import JsonDiffEditor from "../components/JsonDiffEditor";
import { Loading, Notice } from "../components/StateBlock";
import { useToast } from "../components/Toast";
import { pretty } from "../lib/consumerForm";
import { api, ApiError } from "../lib/http";
import { routeAdapter, type RouteForm } from "../lib/resourceForms";
import type { Env, JsonObject, OasAttrs, OasField, OasRow, ResourceDetail } from "../lib/types";

export const FIELD_LABEL: Record<OasField, string> = { name: "name", uri: "uri", rewrite: "proxy-rewrite", desc: "desc" };
const FIELDS: OasField[] = ["name", "uri", "rewrite", "desc"];

function rewriteText(a: OasAttrs): string {
  if (a.rewriteRegex.length >= 2) return `regex_uri: ${a.rewriteRegex[0]} → ${a.rewriteRegex[1]}`;
  if (a.rewrite) return `uri: ${a.rewrite}`;
  return "";
}
const valueOf = (a: OasAttrs, k: OasField) => (k === "rewrite" ? rewriteText(a) : a[k]);

/** 고른 항목만 스펙 값으로 바꾼 폼 — 나머지(methods · status · 권한그룹 · 다른 플러그인)는 그대로 */
function applySelection(base: RouteForm, spec: OasAttrs, sel: Set<OasField>): RouteForm {
  const f: RouteForm = { ...base };
  if (sel.has("name")) f.name = spec.name;
  if (sel.has("uri")) f.uri = spec.uri;
  if (sel.has("desc")) f.desc = spec.desc;
  if (sel.has("rewrite")) {
    if (spec.rewriteRegex.length >= 2) {
      f.rewriteMode = "regex";
      f.regexFrom = spec.rewriteRegex[0];
      f.regexTo = spec.rewriteRegex[1];
    } else if (spec.rewrite) {
      f.rewriteMode = "uri";
      f.rewriteUri = spec.rewrite;
    } else {
      f.rewriteMode = "none";
    }
  }
  return f;
}

interface Props {
  env: Env;
  row: OasRow;
  canWrite: boolean;
  onClose: () => void;
  onSaved: () => void;
  onOpenDetail: () => void;
}

/** 속성 차이 행 — 바꿀 항목을 골라 기존 Route 에 저장한다 (기존 매니저 ImportDiffScreen) */
export default function SpecDiffPanel({ env, row, canWrite, onClose, onSaved, onOpenDetail }: Props) {
  const toast = useToast();
  const route = row.route!;
  const [detail, setDetail] = useState<ResourceDetail | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [sel, setSel] = useState<Set<OasField>>(() => new Set(row.changed));
  const [errors, setErrors] = useState<string[]>([]);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    api<ResourceDetail>(`/api/gateways/${env}/routes/${encodeURIComponent(route.id)}`)
      .then(setDetail)
      .catch((e) => setLoadError(e instanceof ApiError ? e.message : String(e)));
  }, [env, route.id]);

  const raw = detail?.raw ?? null;
  const base = useMemo(() => (raw ? routeAdapter.fromRaw(raw) : null), [raw]);
  const applied = useMemo<JsonObject | null>(() => {
    if (!raw || !base) return null;
    return routeAdapter.apply(raw, base, applySelection(base, row.spec, sel), false);
  }, [raw, base, row.spec, sel]);
  const origText = raw ? pretty(raw) : "";
  const nextText = applied ? pretty(applied) : "";

  const toggle = (k: OasField) =>
    setSel((s) => {
      const n = new Set(s);
      if (n.has(k)) n.delete(k);
      else n.add(k);
      return n;
    });

  const notes = (k: OasField): { note?: string; warn?: string } => {
    if (k === "uri") {
      if (row.wildcard) return { note: "끝이 * 인 Route 에 접두 일치로 걸렸습니다. 적용하면 이 API 전용 경로가 됩니다." };
      if (route.attrs.uri.includes(",")) return { warn: "이 Route 는 uris 가 여러 개입니다. 적용하면 하나로 바뀝니다." };
    }
    if (k === "rewrite" && row.spec.rewriteRegex.length >= 2 !== route.attrs.rewriteRegex.length >= 2) {
      return { note: row.spec.rewriteRegex.length >= 2 ? "uri 방식 → regex_uri 방식으로 바뀝니다." : "regex_uri 방식 → uri 방식으로 바뀝니다." };
    }
    return {};
  };

  const save = async () => {
    if (!applied || !raw) return;
    setErrors([]);
    const je = routeAdapter.validateJson(applied);
    if (je.length) {
      setErrors(je);
      return;
    }
    setSaving(true);
    try {
      await api(`/api/gateways/${env}/routes/${encodeURIComponent(route.id)}`, {
        method: "PUT",
        body: { resource: applied, baseUpdateTime: typeof raw.update_time === "number" ? raw.update_time : undefined },
      });
      toast(`Route '${route.id}' 에 스펙 값을 반영했습니다.`);
      onSaved();
    } catch (e) {
      if (e instanceof ApiError && e.body?.details?.length) setErrors(e.body.details);
      else setErrors([e instanceof ApiError ? e.message : String(e)]);
    } finally {
      setSaving(false);
    }
  };

  return (
    <div style={{ display: "grid", gap: 16 }}>
      <div className="card-surface" style={{ padding: 20 }}>
        <div className="section-title" style={{ marginBottom: 12, alignItems: "flex-start", gap: 12 }}>
          <div style={{ minWidth: 0 }}>
            <h3 style={{ fontSize: 15 }}>
              <span className="badge neutral" style={{ fontFamily: "var(--font-mono)", marginRight: 8 }}>{row.method}</span>
              <span style={{ fontFamily: "var(--font-mono)" }}>{row.fullPath}</span>
            </h3>
            <div className="field-hint">
              대상 Route <b style={{ fontFamily: "var(--font-mono)" }}>{route.id}</b> · {route.attrs.name} — 다른 항목 {row.changed.length}개.
              {row.siblings > 0 && ` 이 Route 에는 스펙 API ${row.siblings}개가 더 걸려 있습니다 (uri 를 바꾸면 그 API 들은 미등록이 될 수 있습니다).`}
            </div>
          </div>
          <div style={{ display: "flex", gap: 8, flexShrink: 0 }}>
            <button className="btn md outline" onClick={onOpenDetail}>적용 없이 상세로</button>
            <button className="btn md outline" onClick={onClose}>비교 결과로</button>
            {canWrite && (
              <button className="btn md solid-primary" onClick={() => void save()} disabled={saving || sel.size === 0 || !applied}>
                {saving ? "저장 중…" : "저장"}
              </button>
            )}
          </div>
        </div>

        {loadError && <Notice kind="error">{loadError}</Notice>}
        {errors.length > 0 && (
          <div style={{ marginBottom: 12 }}>
            <Notice kind="error">
              <div>
                <b>저장할 수 없습니다.</b>
                <ul className="error-list">{errors.map((e) => <li key={e}>{e}</li>)}</ul>
              </div>
            </Notice>
          </div>
        )}
        {!canWrite && <Notice kind="info">'Route 등록·수정' 권한이 없어 차이만 볼 수 있습니다.</Notice>}

        <table className="kw-table" style={{ marginTop: 8 }}>
          <colgroup>
            <col style={{ width: 190 }} />
            <col />
            <col />
            <col style={{ width: 140 }} />
          </colgroup>
          <thead>
            <tr>
              <th>항목</th>
              <th>현재 (게이트웨이)</th>
              <th>스펙 적용 시</th>
              <th>적용</th>
            </tr>
          </thead>
          <tbody>
            {FIELDS.map((k) => {
              const same = !row.changed.includes(k);
              const { note, warn } = notes(k);
              return (
                <tr key={k}>
                  <td>
                    <span style={{ fontFamily: "var(--font-mono)", fontSize: 12 }}>{FIELD_LABEL[k]}</span>{" "}
                    <span className={"badge " + (same ? "success" : "warning")}>{same ? "같음" : "다름"}</span>
                  </td>
                  <td className="mono" style={{ overflowWrap: "anywhere", whiteSpace: "normal" }}>{valueOf(route.attrs, k) || <span className="muted">(없음)</span>}</td>
                  <td className="mono" style={{ overflowWrap: "anywhere", whiteSpace: "normal", color: same ? undefined : "var(--purple-700)" }}>
                    {valueOf(row.spec, k) || <span className="muted">(없음)</span>}
                    {note && !same && <span className="cell-sub" style={{ whiteSpace: "normal" }}>{note}</span>}
                    {warn && !same && <span className="cell-sub" style={{ whiteSpace: "normal", color: "var(--red-700)" }}>{warn}</span>}
                  </td>
                  <td>
                    {same ? (
                      <span className="muted">—</span>
                    ) : (
                      <label className="switch-row" style={{ fontSize: 12, whiteSpace: "nowrap" }}>
                        <input type="checkbox" checked={sel.has(k)} disabled={!canWrite} onChange={() => toggle(k)} />
                        스펙 값 적용
                      </label>
                    )}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
        <div className="field-hint">methods · status · service_id · 권한그룹(shi-auth) · 다른 플러그인은 바꾸지 않습니다.</div>
      </div>

      <div className="card-surface" style={{ padding: 20 }}>
        <div className="section-title" style={{ marginBottom: 12 }}>
          <h3>저장할 요청 본문</h3>
          <div className="legend">
            <span><i className="form" />스펙 값으로 바뀌는 줄</span>
            <span><i className="del" />지워진 줄 위치</span>
          </div>
        </div>
        {!detail && !loadError && <Loading message="Route 원본을 불러오는 중…" />}
        {applied && <JsonDiffEditor value={nextText} originalText={origText} formText={nextText} readOnly height={380} />}
        {sel.size === 0 && <div className="field-hint">적용할 항목을 하나 이상 고르세요.</div>}
      </div>
    </div>
  );
}

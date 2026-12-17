import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { useLocation, useNavigate, useParams } from "react-router";
import { pretty, parseJson } from "../lib/consumerForm";
import { fmtEpoch, fmtIso } from "../lib/format";
import { api, ApiError } from "../lib/http";
import type { Env, JsonObject, ResourceDetail as Detail, ResourceList, ResourcePermissions } from "../lib/types";
import { IconRefresh } from "./Icons";
import JsonDiffEditor from "./JsonDiffEditor";
import { Empty, Loading, Notice } from "./StateBlock";
import { useToast } from "./Toast";

/**
 * Route · Upstream · Service 상세 화면 공통 틀 (Consumer 상세와 같은 동작).
 *
 *  - 폼에서 바꾸면 JSON 에 바로 반영되고 보라색, JSON 에서 직접 바꾼 부분은 주황색으로 보인다.
 *  - JSON 에서 직접 바꾼 내용이 있으면 저장(또는 되돌리기)하기 전에는 폼 탭으로 갈 수 없다.
 *  - 새로 등록할 때 id 를 비우면 게이트웨이가 정한다.
 *  - 저장할 때 화면을 연 시점의 update_time 을 함께 보내 동시 수정을 막는다.
 */
export interface ResourceAdapter<F> {
  /** API 경로 조각 (upstreams · services) */
  kind: "routes" | "upstreams" | "services";
  /** 화면 표시 이름 (Upstream · Service) */
  label: string;
  template(): JsonObject;
  fromRaw(raw: JsonObject): F;
  /** raw 에서 base 와 달라진 필드만 반영한다 — 아무것도 안 바꾸면 raw 그대로 */
  apply(raw: JsonObject, base: F, form: F, isNew: boolean): JsonObject;
  changed(base: F, form: F): Set<string>;
  validateForm(form: F, isNew: boolean): string[];
  validateJson(v: unknown): string[];
  /** JSON 탭 아래 안내 */
  jsonHint: string;
}

export interface FormProps<F> {
  form: F;
  patch: (p: Partial<F>) => void;
  changed: Set<string>;
  readOnly: boolean;
  isNew: boolean;
  raw: JsonObject;
}

export interface ExtraTab {
  key: string;
  label: string;
  render: (detail: Detail) => ReactNode;
}

interface Props<F> {
  adapter: ResourceAdapter<F>;
  renderForm: (p: FormProps<F>) => ReactNode;
  extraTabs?: ExtraTab[];
  /** 새로 등록할 때 템플릿 위에 미리 넣는 값 (예: 개발 Route 의 기본 권한그룹). 다른 화면이 넘긴 prefill 이 더 우선이다 */
  newDefaults?: (env: Env) => Partial<F>;
}

const NO_PERMS: ResourcePermissions = { view: false, create: false, write: false, delete: false };

/**
 * 다른 화면에서 새로 등록하러 올 때 넘기는 값 (navigate state).
 * 예: 새 Route with Spec 의 미등록 API → 스펙 값으로 채운 새 Route, 등록하면 비교 화면으로 돌아간다.
 */
export interface DetailNavState<F> {
  prefill?: Partial<F>;
  returnTo?: string;
  returnLabel?: string;
  /**
   * 등록 요청을 보낼 다른 API (예: /api/gateways/dev/oas/routes — 'Route 등록' 권한 없이 '새 Route with Spec 신규 등록' 권한으로).
   * 주면 등록 권한이 없어도 등록 버튼을 보이고, 권한 검사는 그 API 가 한다.
   */
  createPath?: string;
}

export default function ResourceDetail<F>({ adapter, renderForm, extraTabs = [], newDefaults }: Props<F>) {
  const params = useParams();
  const env: Env = params.env === "prod" ? "prod" : "dev";
  const isNew = params.id === "new";
  const navigate = useNavigate();
  const toast = useToast();
  const listPath = `/${adapter.kind}` + (env === "dev" ? "" : `?env=${env}`);
  const navState = (useLocation().state ?? null) as DetailNavState<F> | null;
  const prefill = useRef(isNew ? navState?.prefill : undefined);
  const defaults = useRef(newDefaults);
  const returnTo = navState?.returnTo;
  const createPath = isNew ? navState?.createPath : undefined;

  const [detail, setDetail] = useState<Detail | null>(null);
  const [perms, setPerms] = useState<ResourcePermissions | null>(null);
  const [raw, setRaw] = useState<JsonObject | null>(null);
  const [base, setBase] = useState<F | null>(null);
  const [form, setForm] = useState<F | null>(null);
  const [jsonOverride, setJsonOverride] = useState<string | null>(null);
  const [tab, setTab] = useState<string>("form");
  const [loadError, setLoadError] = useState<ApiError | null>(null);
  const [errors, setErrors] = useState<string[]>([]);
  const [conflict, setConflict] = useState<string | null>(null);
  const [blocked, setBlocked] = useState(false);
  const [saving, setSaving] = useState(false);

  const apply = useCallback(
    (r: JsonObject) => {
      const b = adapter.fromRaw(r);
      setRaw(r);
      setBase(b);
      setForm(b);
      setJsonOverride(null);
      setErrors([]);
      setConflict(null);
      setBlocked(false);
    },
    [adapter],
  );

  const fetchDetail = useCallback(async () => {
    setLoadError(null);
    if (isNew) {
      apply(adapter.template());
      // 기본값 · 미리 채운 값은 '폼에서 바꾼 것' 으로 보인다 (JSON 탭에 보라색)
      const pre = { ...(defaults.current?.(env) ?? {}), ...(prefill.current ?? {}) };
      if (Object.keys(pre).length) setForm((f) => (f ? { ...f, ...pre } : f));
      try {
        const list = await api<ResourceList<unknown>>(`/api/gateways/${env}/${adapter.kind}`);
        setPerms(list.permissions);
      } catch {
        setPerms(NO_PERMS);
      }
      return;
    }
    try {
      const d = await api<Detail>(`/api/gateways/${env}/${adapter.kind}/${encodeURIComponent(params.id ?? "")}`);
      setDetail(d);
      setPerms(d.permissions);
      apply(d.raw);
    } catch (e) {
      if (e instanceof ApiError) setLoadError(e);
    }
  }, [adapter, apply, env, isNew, params.id]);

  useEffect(() => {
    void fetchDetail();
  }, [fetchDetail]);

  const origText = useMemo(() => (raw ? pretty(raw) : ""), [raw]);
  const formObj = useMemo(() => (raw && base && form ? adapter.apply(raw, base, form, isNew) : null), [adapter, raw, base, form, isNew]);
  const formText = useMemo(() => (formObj ? pretty(formObj) : ""), [formObj]);
  const jsonText = jsonOverride ?? formText;
  const jsonOnly = jsonOverride !== null && jsonOverride !== formText;
  const dirty = !!raw && jsonText !== origText;
  const canWrite = isNew ? !!perms?.create || !!createPath : !!perms?.write;
  const changed = base && form ? adapter.changed(base, form) : new Set<string>();

  useEffect(() => {
    if (!dirty) return;
    const h = (e: BeforeUnloadEvent) => e.preventDefault();
    window.addEventListener("beforeunload", h);
    return () => window.removeEventListener("beforeunload", h);
  }, [dirty]);

  const goList = () => {
    if (dirty && !window.confirm("저장하지 않은 변경이 있습니다. 목록으로 갈까요?")) return;
    navigate(listPath);
  };
  const goBack = () => {
    if (dirty && !window.confirm("저장하지 않은 변경이 있습니다. 돌아갈까요?")) return;
    navigate(returnTo ?? listPath);
  };

  const switchTab = (t: string) => {
    if (t === tab) return;
    if (t === "form" && jsonOnly) {
      setBlocked(true);
      return;
    }
    setBlocked(false);
    setTab(t);
  };

  const save = async () => {
    if (!raw || !form) return;
    setErrors([]);
    setConflict(null);
    let body: unknown;
    if (tab === "json" || jsonOnly) {
      const parsed = parseJson(jsonText);
      if (parsed.error) {
        setErrors([parsed.error]);
        return;
      }
      body = parsed.value;
    } else {
      const fe = adapter.validateForm(form, isNew);
      if (fe.length) {
        setErrors(fe);
        return;
      }
      body = formObj;
    }
    const je = adapter.validateJson(body);
    if (je.length) {
      setErrors(je);
      return;
    }
    const obj = body as JsonObject;
    if (!isNew && obj.id !== undefined && String(obj.id) !== String(raw.id)) {
      setErrors(["id 는 바꿀 수 없습니다. 다른 id 가 필요하면 새로 등록하세요."]);
      return;
    }
    setSaving(true);
    try {
      const baseUpdateTime = typeof raw.update_time === "number" ? raw.update_time : undefined;
      const d = isNew
        ? await api<Detail>(createPath ?? `/api/gateways/${env}/${adapter.kind}`, { method: "POST", body: { resource: obj } })
        : await api<Detail>(`/api/gateways/${env}/${adapter.kind}/${encodeURIComponent(String(raw.id))}`, {
            method: "PUT",
            body: { resource: obj, baseUpdateTime },
          });
      toast(isNew ? `${adapter.label} '${d.id}' 를 등록했습니다.` : "저장했습니다.");
      setDetail(d);
      setPerms(d.permissions);
      apply(d.raw);
      if (isNew && returnTo) navigate(returnTo, { replace: true });
      else if (isNew) navigate(`/${adapter.kind}/${env}/${encodeURIComponent(d.id)}`, { replace: true });
    } catch (e) {
      if (e instanceof ApiError) {
        if (e.code === "MODIFIED") setConflict(e.message);
        else if (e.body?.details?.length) setErrors(e.body.details);
        else setErrors([e.message]);
      }
    } finally {
      setSaving(false);
    }
  };

  const remove = async () => {
    if (!detail) return;
    if (!window.confirm(`${adapter.label} '${detail.id}' 를 ${detail.label} 게이트웨이에서 삭제할까요?`)) return;
    try {
      await api<void>(`/api/gateways/${env}/${adapter.kind}/${encodeURIComponent(detail.id)}`, { method: "DELETE" });
      toast(`${adapter.label} '${detail.id}' 를 삭제했습니다.`);
      navigate(listPath, { replace: true });
    } catch (e) {
      // 다른 리소스가 쓰고 있으면 게이트웨이가 거절한다 — 사유를 그대로 보여 준다
      setErrors([e instanceof ApiError ? e.message : String(e)]);
    }
  };

  const reload = () => {
    if (dirty && !window.confirm("저장하지 않은 변경을 버리고 게이트웨이에서 다시 읽을까요?")) return;
    void fetchDetail();
  };

  if (loadError) {
    return (
      <div className="main-inner">
        <Empty
          title={loadError.status === 403 ? "상세조회 권한이 없습니다." : loadError.status === 404 ? `${adapter.label} 를 찾을 수 없습니다.` : "불러오지 못했습니다."}
          message={loadError.message}
        >
          <button className="btn md outline" onClick={() => navigate(listPath)}>
            목록으로
          </button>
        </Empty>
      </div>
    );
  }
  if (!raw || !form || !perms) {
    return (
      <div className="main-inner">
        <Loading />
      </div>
    );
  }
  if (isNew && !canWrite) {
    return (
      <div className="main-inner">
        <Empty title="등록 권한이 없습니다." message={`포털 관리자에게 '${adapter.label} ${adapter.kind === "routes" ? "등록" : "등록·수정"}' 권한을 요청하세요.`} />
      </div>
    );
  }

  const envLabel = detail?.label ?? (env === "dev" ? "개발" : "운영");
  const name = typeof (formObj ?? raw).name === "string" ? String((formObj ?? raw).name) : "";
  const title = isNew ? `새 ${adapter.label}` : String(raw.id ?? "");
  const tabs = [{ key: "form", label: "폼 편집" }, { key: "json", label: "JSON" }, ...(isNew ? [] : extraTabs)];

  return (
    <div className="main-inner wide">
      <div className="detail-head">
        <div style={{ minWidth: 0 }}>
          <div className="crumb">
            <a onClick={goList}>{adapter.label} 목록</a>
            <span className="muted">/</span>
            {returnTo && (
              <>
                <a onClick={goBack}>{navState?.returnLabel ?? "이전 화면"}</a>
                <span className="muted">/</span>
              </>
            )}
            <span>{envLabel}</span>
          </div>
          <h1>
            {title}
            {name && <span style={{ font: "500 18px/26px var(--font-sans)", color: "var(--gray-500)", marginLeft: 12 }}>{name}</span>}
          </h1>
          <div className="sub">
            <span className={"badge " + (env === "prod" ? "warning" : "info")}>{envLabel} 서버</span>
            {!isNew && (
              <span>
                수정 {fmtEpoch(typeof raw.update_time === "number" ? raw.update_time : null)} · 조회 {fmtIso(detail?.fetchedAt, true)}
              </span>
            )}
            {!canWrite && <span className="badge neutral">읽기 전용</span>}
            {dirty && <span className="dirty-dot">저장하지 않은 변경</span>}
          </div>
        </div>
        <div className="page-actions">
          {isNew && returnTo && (
            <button className="btn md outline" onClick={goBack} disabled={saving}>
              취소
            </button>
          )}
          {!isNew && (
            <button className="icon-btn" title="게이트웨이에서 다시 읽기" onClick={reload}>
              <IconRefresh />
            </button>
          )}
          {!isNew && perms.delete && (
            <button className="btn md danger" onClick={() => void remove()} disabled={saving}>
              삭제
            </button>
          )}
          {canWrite && (tab === "form" || tab === "json") && (
            <button className="btn md solid-primary" onClick={() => void save()} disabled={!dirty || saving}>
              {saving ? "저장 중…" : isNew ? "등록" : "저장"}
            </button>
          )}
        </div>
      </div>

      <div className="tabs" style={{ marginBottom: 16 }}>
        {tabs.map((t) => (
          <div
            key={t.key}
            className={"tab" + (tab === t.key ? " on" : "") + (t.key === "form" && jsonOnly && tab !== "form" ? " disabled" : "")}
            onClick={() => switchTab(t.key)}
            title={t.key === "form" && jsonOnly ? "JSON 에서 직접 바꾼 내용이 있어 저장하기 전에는 갈 수 없습니다" : undefined}
          >
            {t.label}
            {t.key === "json" && jsonOnly && <span className="badge warning">직접 수정</span>}
          </div>
        ))}
      </div>

      {blocked && (
        <div style={{ marginBottom: 12 }}>
          <Notice kind="warning">
            <div>
              <b>JSON 탭에서 직접 바꾼 내용이 있어 폼 편집으로 갈 수 없습니다.</b>
              <div>저장하거나 'JSON 변경 되돌리기' 로 직접 바꾼 내용을 취소하세요.</div>
            </div>
          </Notice>
        </div>
      )}
      {conflict && (
        <div style={{ marginBottom: 12 }}>
          <Notice kind="error">
            <div style={{ flex: 1 }}>
              <b>{conflict}</b>
              <div>
                <button className="btn sm outline" style={{ marginTop: 6 }} onClick={() => void fetchDetail()}>
                  최신 내용 다시 읽기 (내 변경은 사라집니다)
                </button>
              </div>
            </div>
          </Notice>
        </div>
      )}
      {errors.length > 0 && (
        <div style={{ marginBottom: 12 }}>
          <Notice kind="error">
            <div>
              <b>처리할 수 없습니다.</b>
              <ul className="error-list">
                {errors.map((e) => (
                  <li key={e}>{e}</li>
                ))}
              </ul>
            </div>
          </Notice>
        </div>
      )}

      {tab === "form" && base && renderForm({ form, patch: (p) => setForm((f) => (f ? { ...f, ...p } : f)), changed, readOnly: !canWrite, isNew, raw })}
      {tab === "json" && (
        <div className="card-surface" style={{ padding: 20 }}>
          <div className="section-title" style={{ marginBottom: 12 }}>
            <div className="legend">
              <span><i className="form" />폼 편집에서 바꾼 부분</span>
              <span><i className="json" />JSON 에서 직접 바꾼 부분</span>
              <span><i className="del" />지워진 줄 위치</span>
            </div>
            {jsonOnly && canWrite && (
              <button className="btn sm outline" onClick={() => { setJsonOverride(null); setBlocked(false); }}>
                JSON 변경 되돌리기
              </button>
            )}
          </div>
          <JsonDiffEditor value={jsonText} originalText={origText} formText={formText} readOnly={!canWrite}
            onChange={(v) => setJsonOverride(v === formText ? null : v)} />
          <div className="field-hint" style={{ lineHeight: "18px" }}>
            {isNew ? `새 ${adapter.label} 의 요청 본문입니다.` : "게이트웨이에서 읽은 원본 그대로입니다."} {adapter.jsonHint}
            <br />
            id · create_time · update_time 은 게이트웨이가 관리하므로 저장 요청에서는 빠집니다 (id 는 주소로 갑니다).
          </div>
        </div>
      )}
      {detail && extraTabs.filter((t) => t.key === tab).map((t) => <div key={t.key}>{t.render(detail)}</div>)}
    </div>
  );
}

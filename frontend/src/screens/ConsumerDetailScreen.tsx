import { useCallback, useEffect, useMemo, useState } from "react";
import { Link, useNavigate, useParams } from "react-router";
import BadgeList from "../components/BadgeList";
import { IconRefresh, IconX } from "../components/Icons";
import JsonDiffEditor from "../components/JsonDiffEditor";
import { Empty, Loading, Notice } from "../components/StateBlock";
import { useToast } from "../components/Toast";
import { copyText } from "../lib/clipboard";
import {
  applyForm,
  changedFields,
  fromRaw,
  genSecret,
  newConsumerTemplate,
  parseJson,
  pretty,
  validateConsumerJson,
  validateForm,
  type ConsumerForm,
  type GroupsLocation,
} from "../lib/consumerForm";
import { fmtEpoch, fmtIso } from "../lib/format";
import { api, ApiError } from "../lib/http";
import { routesForGroups, sharedGroups } from "../lib/routeAccess";
import type { ConsumerDetail, ConsumerList, ConsumerPermissions, ConsumerProdStatus, Env, JsonObject, JwtToken, ReissueResult, RouteList } from "../lib/types";

type Tab = "form" | "json" | "token" | "routes";

interface Loaded {
  raw: JsonObject;
  base: ConsumerForm;
  loc: GroupsLocation;
}

const load = (raw: JsonObject): Loaded => {
  const { form, loc } = fromRaw(raw);
  return { raw, base: form, loc };
};

const NO_PERMS: ConsumerPermissions = { view: false, write: false, delete: false, token: false };

/**
 * Consumer 상세 — 폼 편집 / JSON(게이트웨이 원본) / JWT 토큰.
 *
 *  - 폼에서 바꾸면 JSON 에 바로 반영되고, 바뀐 부분은 보라색으로 보인다.
 *  - JSON 에서 직접 바꾼 부분은 주황색이다. 폼으로 옮길 수 없는 변경이 있으면 저장(또는 되돌리기)하기 전에는 폼 탭으로 갈 수 없다.
 *  - JSON 탭에서 저장하면 형식과 필수 키(desc, id, username, plugins.jwt-auth.exp·key·secret)를 검사한다.
 */
export default function ConsumerDetailScreen() {
  const params = useParams();
  const env: Env = params.env === "prod" ? "prod" : "dev";
  const isNew = params.username === "new";
  const navigate = useNavigate();
  const toast = useToast();

  const [detail, setDetail] = useState<ConsumerDetail | null>(null);
  const [perms, setPerms] = useState<ConsumerPermissions | null>(null);
  const [groupHints, setGroupHints] = useState<string[]>([]);
  /** 개발 Consumer 일 때 운영 서버에 같은 username 이 있는지 (운영서버 토큰 생성 버튼) */
  const [prod, setProd] = useState<ConsumerProdStatus | null>(null);
  const [prodError, setProdError] = useState<string | null>(null);
  const [prodBusy, setProdBusy] = useState(false);
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [form, setForm] = useState<ConsumerForm | null>(null);
  /** JSON 탭에서 직접 고친 글. null 이면 폼 결과를 그대로 따른다 */
  const [jsonOverride, setJsonOverride] = useState<string | null>(null);
  const [tab, setTab] = useState<Tab>("form");
  const [loadError, setLoadError] = useState<ApiError | null>(null);
  const [errors, setErrors] = useState<string[]>([]);
  const [conflict, setConflict] = useState<string | null>(null);
  const [blocked, setBlocked] = useState(false);
  const [saving, setSaving] = useState(false);

  const apply = useCallback((raw: JsonObject) => {
    const l = load(raw);
    setLoaded(l);
    setForm(l.base);
    setJsonOverride(null);
    setErrors([]);
    setConflict(null);
    setBlocked(false);
  }, []);

  const fetchDetail = useCallback(async () => {
    setLoadError(null);
    if (isNew) {
      apply(newConsumerTemplate());
      return;
    }
    try {
      const d = await api<ConsumerDetail>(`/api/gateways/${env}/consumers/${encodeURIComponent(params.username ?? "")}`);
      setDetail(d);
      setPerms(d.permissions);
      apply(d.raw);
    } catch (e) {
      if (e instanceof ApiError) setLoadError(e);
    }
  }, [apply, env, isNew, params.username]);

  useEffect(() => {
    void fetchDetail();
    // 권한그룹 후보와 (새 등록일 때의) 권한은 목록 API 에서 받는다 — 서버에 30초 캐시가 있다
    api<ConsumerList>(`/api/gateways/${env}/consumers`)
      .then((list) => {
        setGroupHints([...new Set(list.items.flatMap((c) => c.groups))].sort());
        if (isNew) setPerms(list.permissions);
      })
      .catch(() => {
        if (isNew) setPerms(NO_PERMS);
      });
  }, [env, fetchDetail, isNew]);

  const origText = useMemo(() => (loaded ? pretty(loaded.raw) : ""), [loaded]);
  const formObj = useMemo(
    () => (loaded && form ? applyForm(loaded.raw, loaded.base, form, loaded.loc, isNew) : null),
    [loaded, form, isNew],
  );
  const formText = useMemo(() => (formObj ? pretty(formObj) : ""), [formObj]);
  const jsonText = jsonOverride ?? formText;
  const jsonOnly = jsonOverride !== null && jsonOverride !== formText;
  const dirty = !!loaded && jsonText !== origText;
  const canWrite = !!perms?.write;
  const changed = loaded && form ? changedFields(loaded.base, form) : new Set<keyof ConsumerForm>();

  // 저장하지 않은 변경이 있으면 새로고침·창 닫기를 확인한다
  useEffect(() => {
    if (!dirty) return;
    const h = (e: BeforeUnloadEvent) => {
      e.preventDefault();
    };
    window.addEventListener("beforeunload", h);
    return () => window.removeEventListener("beforeunload", h);
  }, [dirty]);

  const goList = () => {
    if (dirty && !window.confirm("저장하지 않은 변경이 있습니다. 목록으로 갈까요?")) return;
    navigate(env === "dev" ? "/consumers" : `/consumers?env=${env}`);
  };

  const switchTab = (t: Tab) => {
    if (t === tab) return;
    if (t === "form" && jsonOnly) {
      setBlocked(true);
      return;
    }
    if ((t === "token" || t === "routes") && isNew) return;
    setBlocked(false);
    setTab(t);
  };

  const patch = (p: Partial<ConsumerForm>) => setForm((f) => (f ? { ...f, ...p } : f));

  const save = async () => {
    if (!loaded || !form) return;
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
      const fe = validateForm(form);
      if (fe.length) {
        setErrors(fe);
        return;
      }
      body = formObj;
    }
    const je = validateConsumerJson(body);
    if (je.length) {
      setErrors(je);
      return;
    }
    if (!isNew && (body as JsonObject).username !== loaded.raw.username) {
      setErrors(["username 은 바꿀 수 없습니다. 다른 이름이 필요하면 새로 등록하세요."]);
      return;
    }

    setSaving(true);
    try {
      const baseUpdateTime = typeof loaded.raw.update_time === "number" ? loaded.raw.update_time : undefined;
      const d = isNew
        ? await api<ConsumerDetail>(`/api/gateways/${env}/consumers`, { method: "POST", body: { consumer: body } })
        : await api<ConsumerDetail>(`/api/gateways/${env}/consumers/${encodeURIComponent(String(loaded.raw.username))}`, {
            method: "PUT",
            body: { consumer: body, baseUpdateTime },
          });
      toast(isNew ? `Consumer '${d.username}' 를 등록했습니다.` : "저장했습니다.");
      setDetail(d);
      setPerms(d.permissions);
      apply(d.raw);
      if (isNew) navigate(`/consumers/${env}/${encodeURIComponent(d.username)}`, { replace: true });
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
    if (!window.confirm(`Consumer '${detail.username}' 를 ${detail.label} 게이트웨이에서 삭제할까요?\n이 Consumer 로 호출하던 시스템은 즉시 인증에 실패합니다.`)) return;
    try {
      await api<void>(`/api/gateways/${env}/consumers/${encodeURIComponent(detail.username)}`, { method: "DELETE" });
      toast(`Consumer '${detail.username}' 를 삭제했습니다.`);
      navigate(env === "dev" ? "/consumers" : `/consumers?env=${env}`, { replace: true });
    } catch (e) {
      toast(e instanceof ApiError ? e.message : String(e), "error");
    }
  };

  const reload = () => {
    if (dirty && !window.confirm("저장하지 않은 변경을 버리고 게이트웨이에서 다시 읽을까요?")) return;
    void fetchDetail();
    void fetchProd();
  };

  // ── 운영서버 토큰 생성 (개발 탭 상세에서만) ─────────────────
  const devUser = env === "dev" && !isNew ? (params.username ?? "") : "";
  const fetchProd = useCallback(async () => {
    if (!devUser) return;
    setProdError(null);
    try {
      setProd(await api<ConsumerProdStatus>(`/api/gateways/dev/consumers/${encodeURIComponent(devUser)}/prod`));
    } catch (e) {
      setProd(null);
      setProdError(e instanceof ApiError ? e.message : String(e));
    }
  }, [devUser]);
  useEffect(() => {
    setProd(null);
    void fetchProd();
  }, [fetchProd]);

  const personalSecret = (() => {
    const pl = loaded?.raw.plugins;
    const pa = pl && typeof pl === "object" && !Array.isArray(pl) ? (pl as JsonObject)["shi-personal-auth"] : undefined;
    return !!pa && typeof pa === "object" && !Array.isArray(pa) && "secret" in pa;
  })();
  const prodBlocked = !prod
    ? prodError ?? "운영 서버를 확인하는 중입니다."
    : prod.exists
      ? `운영 서버에 같은 Consumer 가 이미 있습니다.`
      : !prod.canCreate
        ? `운영 서버 'Consumer 등록·수정' 권한이 없습니다. 포털 관리자에게 요청하세요.`
        : dirty
          ? "저장하지 않은 변경이 있습니다. 저장한 내용으로 만들 수 있도록 먼저 저장하세요."
          : null;

  const createInProd = async () => {
    if (!devUser || prodBlocked) return;
    const msg =
      `운영 서버에 Consumer '${devUser}' 를 만들까요?

` +
      `개발 서버와 같은 정보(key · exp · 권한그룹 · labels · 다른 플러그인)로 만들고, ` +
      `jwt-auth secret${personalSecret ? " 과 개인 식별(shi-personal-auth) secret" : ""} 만 새 난수로 만듭니다.
` +
      `운영 토큰은 개발 토큰과 다르므로, 운영 상세의 'JWT 토큰' 탭에서 받아 전달해야 합니다.`;
    if (!window.confirm(msg)) return;
    setProdBusy(true);
    try {
      await api(`/api/gateways/dev/consumers/${encodeURIComponent(devUser)}/prod`, { method: "POST" });
      toast(`운영 서버에 Consumer '${devUser}' 를 만들었습니다. (secret 새로 생성)`);
      await fetchProd();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : String(e), "error");
      void fetchProd();
    } finally {
      setProdBusy(false);
    }
  };

  // ── 렌더 ──────────────────────────────────────────────────

  if (loadError) {
    return (
      <div className="main-inner">
        <Empty
          title={loadError.status === 403 ? "상세조회 권한이 없습니다." : loadError.status === 404 ? "Consumer 를 찾을 수 없습니다." : "불러오지 못했습니다."}
          message={loadError.message}
        >
          <button className="btn md outline" onClick={() => navigate(env === "dev" ? "/consumers" : `/consumers?env=${env}`)}>
            목록으로
          </button>
        </Empty>
      </div>
    );
  }
  if (!loaded || !form || (isNew && !perms)) {
    return (
      <div className="main-inner">
        <Loading />
      </div>
    );
  }
  if (isNew && !canWrite) {
    return (
      <div className="main-inner">
        <Empty title="등록·수정 권한이 없습니다." message="포털 관리자에게 'Consumer 등록·수정' 권한을 요청하세요." />
      </div>
    );
  }

  const envLabel = detail?.label ?? (env === "dev" ? "개발" : "운영");
  const title = isNew ? form.username.trim() || "새 Consumer" : String(loaded.raw.username ?? "");

  return (
    <div className="main-inner wide">
      <div className="detail-head">
        <div style={{ minWidth: 0 }}>
          <div className="crumb">
            <a onClick={goList}>Consumer 목록</a>
            <span className="muted">/</span>
            <span>{envLabel}</span>
          </div>
          <h1>{title}</h1>
          <div className="sub">
            <span className={"badge " + (env === "prod" ? "warning" : "info")}>{envLabel} 서버</span>
            {!isNew && (
              <span>
                수정 {fmtEpoch(typeof loaded.raw.update_time === "number" ? loaded.raw.update_time : null)} · 조회 {fmtIso(detail?.fetchedAt, true)}
              </span>
            )}
            {!canWrite && <span className="badge neutral">읽기 전용</span>}
            {dirty && <span className="dirty-dot">저장하지 않은 변경</span>}
            {devUser && (
              <span title={prodError ?? undefined}>
                운영 서버:{" "}
                {!prod ? (
                  <span className="muted">{prodError ? "확인 못함" : "확인 중…"}</span>
                ) : prod.exists ? (
                  <>
                    <span className="badge success">있음</span>
                    {prod.canView && (
                      <>
                        {" "}
                        <Link to={`/consumers/prod/${encodeURIComponent(devUser)}`}>운영 상세 · 토큰 보기</Link>
                      </>
                    )}
                  </>
                ) : (
                  <span className="badge neutral">없음</span>
                )}
              </span>
            )}
          </div>
        </div>
        <div className="page-actions">
          {!isNew && (
            <button className="icon-btn" title="게이트웨이에서 다시 읽기" onClick={reload}>
              <IconRefresh />
            </button>
          )}
          {devUser && (
            <button className="btn md outline" onClick={() => void createInProd()} disabled={!!prodBlocked || prodBusy || saving}
              title={prodBlocked ?? "같은 정보로 운영 서버에 Consumer 를 만들고 secret 만 새로 만듭니다"}>
              {prodBusy ? "운영 생성 중…" : "운영서버 토큰 생성"}
            </button>
          )}
          {!isNew && perms?.delete && (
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
        <div className={"tab" + (tab === "form" ? " on" : "") + (jsonOnly && tab !== "form" ? " disabled" : "")} onClick={() => switchTab("form")}
          title={jsonOnly ? "JSON 에서 직접 바꾼 내용이 있어 저장하기 전에는 갈 수 없습니다" : undefined}>
          폼 편집
        </div>
        <div className={"tab" + (tab === "json" ? " on" : "")} onClick={() => switchTab("json")}>
          JSON
          {jsonOnly && <span className="badge warning">직접 수정</span>}
        </div>
        {!isNew && (
          <div className={"tab" + (tab === "token" ? " on" : "")} onClick={() => switchTab("token")}>
            JWT 토큰
          </div>
        )}
        {!isNew && (
          <div className={"tab" + (tab === "routes" ? " on" : "")} onClick={() => switchTab("routes")}>
            접근 가능 Route
          </div>
        )}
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
              <b>저장할 수 없습니다.</b>
              <ul className="error-list">
                {errors.map((e) => (
                  <li key={e}>{e}</li>
                ))}
              </ul>
            </div>
          </Notice>
        </div>
      )}

      {tab === "form" && (
        <FormTab form={form} patch={patch} changed={changed} readOnly={!canWrite} isNew={isNew} groupHints={groupHints} id={String(formObj?.id ?? "")} />
      )}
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
          <JsonDiffEditor
            value={jsonText}
            originalText={origText}
            formText={formText}
            readOnly={!canWrite}
            onChange={(v) => setJsonOverride(v === formText ? null : v)}
          />
          <div className="field-hint" style={{ lineHeight: "18px" }}>
            {isNew ? "새 Consumer 의 요청 본문입니다." : "게이트웨이에서 읽은 원본 그대로입니다."} 저장할 때 형식과 필수 키(desc, id, username, plugins.jwt-auth 의 exp·key·secret)를 검사합니다.
            <br />
            id · create_time · update_time 은 게이트웨이가 관리하므로 저장 요청에서는 빠집니다.
          </div>
        </div>
      )}
      {tab === "routes" && detail && (
        <ConsumerRoutesTab env={env} username={detail.username} groups={loaded.base.groups}
          unsavedGroups={changed.has("groups")} />
      )}
      {tab === "token" && detail && (
        <TokenTab env={env} username={detail.username} perms={perms ?? NO_PERMS} dirty={dirty}
          baseUpdateTime={typeof loaded.raw.update_time === "number" ? loaded.raw.update_time : undefined}
          onReissued={(d) => { setDetail(d); setPerms(d.permissions); apply(d.raw); }} />
      )}
    </div>
  );
}

// ── 폼 편집 탭 ──────────────────────────────────────────────

function Label({ text, req, chg }: { text: string; req?: boolean; chg?: boolean }) {
  return (
    <label className="field-label">
      {text}
      {req && <span className="req">*</span>}
      {chg && <span className="chg">변경</span>}
    </label>
  );
}

function FormTab({
  form,
  patch,
  changed,
  readOnly,
  isNew,
  groupHints,
  id,
}: {
  form: ConsumerForm;
  patch: (p: Partial<ConsumerForm>) => void;
  changed: Set<keyof ConsumerForm>;
  readOnly: boolean;
  isNew: boolean;
  groupHints: string[];
  id: string;
}) {
  const [groupInput, setGroupInput] = useState("");
  const cls = (k: keyof ConsumerForm, extra = "") => "text-input " + extra + (changed.has(k) ? " changed" : "");

  const addGroups = (text: string) => {
    const add = text.split(/[,\s]+/).map((s) => s.trim()).filter(Boolean).filter((g) => !form.groups.includes(g));
    if (add.length) patch({ groups: [...form.groups, ...add] });
    setGroupInput("");
  };

  return (
    <div style={{ display: "grid", gap: 16 }}>
      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">Consumer 정보</h3>
        <div className="form-grid">
          <div>
            <Label text="username" req chg={changed.has("username")} />
            <input className={cls("username", "mono")} value={form.username} readOnly={!isNew || readOnly}
              onChange={(e) => patch({ username: e.target.value })} placeholder="erp_order_client" />
            <div className="field-hint">{isNew ? "영문·숫자·_·- 만 쓸 수 있습니다. 등록 후에는 바꿀 수 없습니다." : "username 은 식별자라 바꿀 수 없습니다."}</div>
          </div>
          <div>
            <Label text="id" />
            <input className="text-input mono" value={id} readOnly />
            <div className="field-hint">게이트웨이가 관리합니다 (username 과 같음).</div>
          </div>
          <div className="full">
            <Label text="desc" chg={changed.has("desc")} />
            <input className={cls("desc")} value={form.desc} readOnly={readOnly} onChange={(e) => patch({ desc: e.target.value })} placeholder="ERP 수주 시스템 연동" />
          </div>
          <div>
            <Label text="plugins · jwt-auth.key" req chg={changed.has("key")} />
            <input className={cls("key", "mono")} value={form.key} readOnly={readOnly} onChange={(e) => patch({ key: e.target.value })} />
          </div>
          <div>
            <Label text="plugins · jwt-auth.exp (초)" req chg={changed.has("exp")} />
            <input className={cls("exp", "mono")} value={form.exp} readOnly={readOnly} inputMode="numeric" onChange={(e) => patch({ exp: e.target.value })} />
          </div>
          <div className="full">
            <Label text="plugins · jwt-auth.secret" req chg={changed.has("secret")} />
            <div style={{ display: "flex", gap: 8 }}>
              <input className={cls("secret", "mono")} value={form.secret} readOnly={readOnly} onChange={(e) => patch({ secret: e.target.value })} />
              {!readOnly && (
                <button className="btn md outline" onClick={() => patch({ secret: genSecret() })} title="32자 난수로 새로 만듭니다">
                  생성
                </button>
              )}
            </div>
            {!isNew && changed.has("secret") && <div className="field-hint" style={{ color: "var(--yellow-700)" }}>secret 을 바꿔 저장하면 기존 토큰은 쓸 수 없게 됩니다.</div>}
          </div>
        </div>
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">
          권한그룹
          {changed.has("groups") && <span className="badge primary">변경</span>}
        </h3>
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
            <input
              list="group-hints"
              value={groupInput}
              placeholder={form.groups.length ? "" : "그룹 입력 후 Enter"}
              onChange={(e) => {
                const v = e.target.value;
                if (/[,\s]$/.test(v)) addGroups(v);
                else setGroupInput(v);
              }}
              onKeyDown={(e) => {
                if (e.key === "Enter") {
                  e.preventDefault();
                  addGroups(groupInput);
                } else if (e.key === "Backspace" && !groupInput && form.groups.length) {
                  patch({ groups: form.groups.slice(0, -1) });
                }
              }}
              onBlur={() => groupInput && addGroups(groupInput)}
            />
          )}
          {readOnly && form.groups.length === 0 && <span className="muted" style={{ fontSize: 13 }}>없음</span>}
        </div>
        <datalist id="group-hints">
          {groupHints.filter((g) => !form.groups.includes(g)).map((g) => (
            <option key={g} value={g} />
          ))}
        </datalist>
        <div className="field-hint">Route 의 shi-auth.allowed_groups 와 겹치는 그룹이 있어야 그 Route 를 호출할 수 있습니다.</div>
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">
          담당자
          {changed.has("contacts") && <span className="badge primary">변경</span>}
        </h3>
        {form.contacts.length === 0 && <div className="muted" style={{ fontSize: 13, marginBottom: 8 }}>등록된 담당자가 없습니다.</div>}
        {form.contacts.map((c, i) => (
          <div key={i} className="contact-row">
            <input className="text-input" value={c.name} placeholder="성명" readOnly={readOnly}
              onChange={(e) => patch({ contacts: form.contacts.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)) })} />
            <input className="text-input" value={c.dept} placeholder="부서" readOnly={readOnly}
              onChange={(e) => patch({ contacts: form.contacts.map((x, j) => (j === i ? { ...x, dept: e.target.value } : x)) })} />
            {!readOnly && (
              <button className="icon-btn" title="행 삭제" onClick={() => patch({ contacts: form.contacts.filter((_, j) => j !== i) })}>
                <IconX />
              </button>
            )}
          </div>
        ))}
        {!readOnly && (
          <button className="btn sm outline" onClick={() => patch({ contacts: [...form.contacts, { name: "", dept: "" }] })}>
            담당자 추가
          </button>
        )}
        <div className="field-hint">labels 의 name1/dept1, name2/dept2 … 로 저장됩니다. 공백은 넣을 수 없습니다 (게이트웨이 제약).</div>
      </div>

      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">
          개인 식별기능 (shi-personal-auth)
          {(changed.has("personalAuth") || changed.has("personalSecret")) && <span className="badge primary">변경</span>}
        </h3>
        <label className="switch-row">
          <input type="checkbox" checked={form.personalAuth} disabled={readOnly}
            onChange={(e) => patch({ personalAuth: e.target.checked, personalSecret: e.target.checked && !form.personalSecret ? genSecret() : form.personalSecret })} />
          개인 식별기능 적용
        </label>
        {form.personalAuth && (
          <div style={{ marginTop: 12 }}>
            <Label text="secret" req chg={changed.has("personalSecret")} />
            <div style={{ display: "flex", gap: 8 }}>
              <input className={cls("personalSecret", "mono")} value={form.personalSecret} readOnly={readOnly}
                onChange={(e) => patch({ personalSecret: e.target.value })} />
              {!readOnly && (
                <button className="btn md outline" onClick={() => patch({ personalSecret: genSecret() })}>
                  생성
                </button>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}

// ── JWT 토큰 탭 ─────────────────────────────────────────────

function TokenTab({
  env,
  username,
  perms,
  dirty,
  baseUpdateTime,
  onReissued,
}: {
  env: Env;
  username: string;
  perms: ConsumerPermissions;
  dirty: boolean;
  baseUpdateTime?: number;
  onReissued: (d: ConsumerDetail) => void;
}) {
  const toast = useToast();
  const [token, setToken] = useState<JwtToken | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    api<JwtToken>(`/api/gateways/${env}/consumers/${encodeURIComponent(username)}/token`)
      .then((t) => {
        setToken(t);
        setError(null);
      })
      .catch((e) => setError(e instanceof ApiError ? e.message : String(e)));
  }, [env, username]);

  const reissue = async () => {
    if (dirty) {
      toast("저장하지 않은 변경이 있습니다. 먼저 저장하거나 되돌린 뒤 재발급하세요.", "error");
      return;
    }
    if (!window.confirm("토큰을 재발급할까요?\n\njwt-auth secret 을 새로 만들어 게이트웨이에 저장합니다. 지금 쓰고 있는 토큰은 즉시 인증에 실패하므로, 새 토큰을 사용하는 시스템에 바로 전달해야 합니다.")) return;
    setBusy(true);
    try {
      const r = await api<ReissueResult>(`/api/gateways/${env}/consumers/${encodeURIComponent(username)}/token`, {
        method: "POST",
        body: { baseUpdateTime },
      });
      setToken(r.token);
      onReissued(r.detail);
      toast("토큰을 재발급했습니다. 기존 토큰은 더 이상 쓸 수 없습니다.");
    } catch (e) {
      toast(e instanceof ApiError ? e.message : String(e), "error");
    } finally {
      setBusy(false);
    }
  };

  const copy = async () => {
    if (token && (await copyText(token.token))) toast("토큰을 복사했습니다.");
    else toast("복사하지 못했습니다. 토큰을 직접 선택해 복사하세요.", "error");
  };

  return (
    <div style={{ display: "grid", gap: 16 }}>
      <div className="card-surface" style={{ padding: 24 }}>
        <div className="section-title" style={{ marginBottom: 14 }}>
          <h3 className="card-title" style={{ margin: 0 }}>
            발급 토큰 <span className="badge primary" style={{ fontFamily: "var(--font-mono)" }}>{token?.alg ?? "HS256"}</span>
          </h3>
          <div style={{ display: "flex", gap: 8 }}>
            {perms.token && (
              <button className="btn sm outline" onClick={() => void reissue()} disabled={busy}>
                {busy ? "재발급 중…" : "토큰 재발급"}
              </button>
            )}
            <button className="btn sm solid-primary" onClick={() => void copy()} disabled={!token}>
              복사
            </button>
          </div>
        </div>
        {error ? <Notice kind="error">{error}</Notice> : !token ? <Loading /> : <div className="token-box">{token.token}</div>}
        {token && (
          <div className="token-cards">
            <div>
              <div className="k">nbf</div>
              <div className="v">{token.nbf}</div>
              <div className="h">{fmtEpoch(token.nbf)}</div>
            </div>
            <div>
              <div className="k">exp</div>
              <div className="v">{token.exp}</div>
              <div className="h">{fmtEpoch(token.exp)}</div>
            </div>
            <div>
              <div className="k">key</div>
              <div className="v">{token.key}</div>
            </div>
          </div>
        )}
        {dirty && (
          <div className="field-hint" style={{ color: "var(--yellow-700)" }}>
            화면에서 바꾼 key·secret 은 저장 전이라 이 토큰에 반영되지 않았습니다. 이 토큰은 게이트웨이에 저장된 값으로 만든 것입니다.
          </div>
        )}
      </div>
      <div className="card-surface" style={{ padding: 24 }}>
        <h3 className="card-title">payload</h3>
        <pre className="code-box">{token?.payload ?? "{}"}</pre>
        <div style={{ marginTop: 12 }}>
          <Notice kind="info">
            호출 시 <span style={{ fontFamily: "var(--font-mono)" }}>Authorization: Bearer &lt;token&gt;</span> 형태로 전달합니다.
            {perms.token ? " 재발급하면 secret 이 바뀌어 기존 토큰은 즉시 무효가 됩니다." : " 토큰 재발급은 '토큰 재발급' 권한이 있어야 합니다."}
          </Notice>
        </div>
      </div>
    </div>
  );
}

// ── 접근 가능 Route 탭 ──────────────────────────────────────

/** 이 Consumer 의 권한그룹으로 호출할 수 있는 Route — Route 목록의 Consumer 조건과 같은 규칙(lib/routeAccess) */
function ConsumerRoutesTab({ env, username, groups, unsavedGroups }: { env: Env; username: string; groups: string[]; unsavedGroups: boolean }) {
  const [routes, setRoutes] = useState<RouteList | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    api<RouteList>(`/api/gateways/${env}/routes`)
      .then(setRoutes)
      .catch((e) => setError(e instanceof ApiError ? e.message : String(e)));
  }, [env]);
  const rows = routes ? routesForGroups(routes.items.filter((r) => !r.internal), groups) : [];
  const canView = !!routes?.permissions.view;
  const listLink = `/routes?${env === "dev" ? "" : `env=${env}&`}consumer=${encodeURIComponent(username)}`;

  return (
    <div className="card-surface" style={{ padding: 24 }}>
      <div className="section-title" style={{ marginBottom: 12 }}>
        <h3 className="card-title" style={{ margin: 0 }}>
          권한그룹으로 호출할 수 있는 Route <span className="badge neutral">{routes ? rows.length : "…"}</span>
        </h3>
        <Link to={listLink}>Route 목록에서 보기</Link>
      </div>
      <div style={{ marginBottom: 12 }}>
        <Notice kind="info">
          <div>
            이 Consumer 의 권한그룹({groups.length ? groups.join(", ") : "없음"})과 Route 의 허용 그룹(shi-auth)이 하나라도 겹치는 Route 입니다.
            권한 검사가 없는 Route(전체 허용)와 내부용 Route 는 넣지 않았습니다.
            {unsavedGroups && <b> 폼에서 바꾼 권한그룹은 저장한 뒤에 반영됩니다.</b>}
          </div>
        </Notice>
      </div>
      {error && <Notice kind="error">{error}</Notice>}
      {!routes && !error && <Loading />}
      {routes && rows.length === 0 && <Empty message={groups.length ? "권한그룹이 겹치는 Route 가 없습니다." : "권한그룹이 없어 호출할 수 있는 Route 가 없습니다."} />}
      {rows.length > 0 && (
        <table className="kw-table one-line">
          <colgroup>
            <col style={{ width: "30%" }} />
            <col />
            <col style={{ width: 180 }} />
            <col style={{ width: 170 }} />
            <col style={{ width: 96 }} />
          </colgroup>
          <thead>
            <tr>
              <th>name</th>
              <th>uri</th>
              <th>methods</th>
              <th title="Consumer 와 Route 가 겹치는 그룹">겹치는 그룹</th>
              <th>status</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((r) => (
              <tr key={r.id}>
                <td className="name" title={r.desc}>
                  {canView ? <Link to={`/routes/${env}/${encodeURIComponent(r.id)}`}>{r.name || r.id}</Link> : r.name || r.id}
                </td>
                <td className="mono" title={r.uri}>{r.uri}</td>
                <td>{r.methods.length ? <BadgeList items={r.methods} mono max={2} /> : <span className="badge neutral">ALL</span>}</td>
                <td><BadgeList items={sharedGroups(r, groups)} variant="primary" mono max={2} /></td>
                <td>
                  <span className={"badge " + (r.status === 1 ? "success" : "neutral")}>
                    <span className="dot" />
                    {r.status === 1 ? "활성" : "비활성"}
                  </span>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </div>
  );
}

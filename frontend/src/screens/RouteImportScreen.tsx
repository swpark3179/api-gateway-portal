import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useNavigate, useSearchParams } from "react-router";
import { EnvTabs, matchAll, SearchBox } from "../components/ListParts";
import { Empty, Loading, Notice } from "../components/StateBlock";
import { useToast } from "../components/Toast";
import { fmtIso } from "../lib/format";
import { api, ApiError } from "../lib/http";
import type { RouteForm } from "../lib/resourceForms";
import type { Env, OasCompareResult, OasContext, OasParseResponse, OasRow, OasVerdict } from "../lib/types";
import SpecDiffPanel, { FIELD_LABEL } from "./SpecDiffPanel";

const MAX_BYTES = 8 * 1024 * 1024;
type Filter = "all" | OasVerdict;

/** 화면을 떠났다 돌아와도(새 Route 등록 후 등) 불러온 스펙과 조건이 남도록 탭 세션에 둔다 */
interface Saved {
  serviceId: string;
  prefix: string;
  parsed: OasParseResponse | null;
}
const storeKey = (env: Env) => `oas-import:${env}`;
function loadSaved(env: Env): Saved | null {
  try {
    const s = sessionStorage.getItem(storeKey(env));
    return s ? (JSON.parse(s) as Saved) : null;
  } catch {
    return null;
  }
}
function save(env: Env, v: Saved) {
  try {
    sessionStorage.setItem(storeKey(env), JSON.stringify(v));
  } catch {
    /* 저장 공간이 없으면 남기지 않는다 */
  }
}

const VERDICT: Record<OasVerdict, { label: string; cls: string }> = {
  SAME: { label: "일치", cls: "success" },
  DIFF: { label: "속성 차이", cls: "warning" },
  UNREGISTERED: { label: "미등록", cls: "info" },
};

/** 스펙 행 → 새 Route 폼 미리 채우기 (기존 매니저 routeFormFromOas 와 같음) */
export function prefillFromSpec(row: OasRow, serviceId: string): Partial<RouteForm> {
  const s = row.spec;
  const rewrite: Partial<RouteForm> =
    s.rewriteRegex.length >= 2
      ? { rewriteMode: "regex", regexFrom: s.rewriteRegex[0], regexTo: s.rewriteRegex[1] }
      : s.rewrite
        ? { rewriteMode: "uri", rewriteUri: s.rewrite }
        : { rewriteMode: "none" };
  // 권한그룹은 넣지 않는다 — 새 Route 화면의 기본값(개발: shiitpart)을 따른다
  return { name: s.name, uri: s.uri, desc: s.desc, methods: [row.method], serviceId, enabled: true, authMode: "groups", ...rewrite };
}

/**
 * 새 Route with Spec — OpenAPI 3 문서를 읽어 Service 의 Route 와 비교한다 (기존 매니저의 API 스펙 Import).
 *  - 진행 순서: ① Service 선택 → ② 스펙 불러오기(파일 · spec_url) → ③ 경로 접두사(Service 의 path_prefix 가 기본값) → 결과
 *  - 결과는 '미등록' 카드가 기본이다.
 *  - 미등록 행 → 새 Route 화면(스펙 값으로 채움), 속성 차이 행 → 바꿀 항목을 골라 저장, 일치 행 → Route 상세
 *  - 비교는 OAS_IMPORT 또는 OAS_ROUTE_CREATE. 등록은 'Route 등록'(또는 미등록 API 만 'OAS_ROUTE_CREATE'), 수정은 'Route 수정'.
 */
export default function RouteImportScreen() {
  const navigate = useNavigate();
  const toast = useToast();
  const [params, setParams] = useSearchParams();
  const env: Env = params.get("env") === "prod" ? "prod" : "dev";
  const fileRef = useRef<HTMLInputElement>(null);

  const [ctx, setCtx] = useState<OasContext | null>(null);
  const [ctxError, setCtxError] = useState<string | null>(null);
  const [serviceId, setServiceId] = useState("");
  const [prefix, setPrefix] = useState("");
  const [parsed, setParsed] = useState<OasParseResponse | null>(null);
  const [result, setResult] = useState<OasCompareResult | null>(null);
  const [busy, setBusy] = useState<"" | "parse" | "compare">("");
  const [error, setError] = useState<string | null>(null);
  const [filter, setFilter] = useState<Filter>("UNREGISTERED");
  const [q, setQ] = useState("");
  const [dragOver, setDragOver] = useState(false);
  const [diffRow, setDiffRow] = useState<OasRow | null>(null);
  const compareSeq = useRef(0);

  // 환경이 바뀌면 그 환경의 화면 준비 정보와 남겨 둔 스펙을 다시 읽는다
  useEffect(() => {
    setCtx(null);
    setCtxError(null);
    setResult(null);
    setDiffRow(null);
    setError(null);
    const saved = loadSaved(env);
    const fromQuery = params.get("service") ?? "";
    setServiceId(fromQuery || saved?.serviceId || "");
    setPrefix(saved?.prefix ?? "");
    setParsed(saved?.parsed ?? null);
    api<OasContext>(`/api/gateways/${env}/oas`)
      .then(setCtx)
      .catch((e) => setCtxError(e instanceof ApiError ? e.message : String(e)));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [env]);

  useEffect(() => {
    save(env, { serviceId, prefix, parsed });
  }, [env, serviceId, prefix, parsed]);

  const service = ctx?.services.find((s) => s.id === serviceId);

  const compare = useCallback(async () => {
    if (!parsed || !serviceId || !ctx?.canImport) return;
    const seq = ++compareSeq.current;
    setBusy("compare");
    setError(null);
    try {
      const r = await api<OasCompareResult>(`/api/gateways/${env}/oas/compare`, {
        method: "POST",
        body: { serviceId, prefix, ops: parsed.doc.ops },
      });
      if (seq === compareSeq.current) setResult(r);
    } catch (e) {
      if (seq === compareSeq.current) {
        setResult(null);
        setError(e instanceof ApiError ? e.message : String(e));
      }
    } finally {
      if (seq === compareSeq.current) setBusy("");
    }
  }, [ctx?.canImport, env, parsed, prefix, serviceId]);

  // 스펙 · Service · 접두사가 바뀌면 다시 비교 (접두사는 입력이 멈춘 뒤)
  useEffect(() => {
    if (!parsed || !serviceId) {
      setResult(null);
      return;
    }
    const t = window.setTimeout(() => void compare(), 350);
    return () => window.clearTimeout(t);
  }, [compare, parsed, serviceId]);

  const parse = async (body: { spec?: string; fileName?: string }) => {
    setBusy("parse");
    setError(null);
    try {
      const p = await api<OasParseResponse>(`/api/gateways/${env}/oas/parse`, { method: "POST", body: { serviceId, ...body } });
      setParsed(p);
      // 경로 접두사: Service 의 path_prefix 가 먼저, 없으면 스펙의 servers[0].url 경로
      setPrefix(service?.pathPrefix || p.doc.serverPrefix);
      setFilter("UNREGISTERED");
      setDiffRow(null);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : String(e));
    } finally {
      setBusy("");
    }
  };

  const readFile = async (file: File | undefined) => {
    if (!file) return;
    if (file.size > MAX_BYTES) {
      setError("스펙 파일이 너무 큽니다. (최대 8 MiB)");
      return;
    }
    await parse({ spec: await file.text(), fileName: file.name });
  };

  const changeEnv = (e: Env) => setParams(e === "dev" ? {} : { env: e }, { replace: true });
  const changeService = (id: string) => {
    if (id === serviceId) return;
    setServiceId(id);
    // 스펙은 Service 에 딸린 것이므로 Service 를 바꾸면 처음부터 다시 불러온다
    setParsed(null);
    setResult(null);
    setPrefix("");
    setError(null);
    const next: Record<string, string> = {};
    if (env !== "dev") next.env = env;
    if (id) next.service = id;
    setParams(next, { replace: true });
  };

  const returnTo = `/routes/import?${new URLSearchParams({ ...(env !== "dev" ? { env } : {}), ...(serviceId ? { service: serviceId } : {}) })}`;

  const canRegister = !!ctx && (ctx.routes.create || ctx.canSpecCreate);

  const openRow = (row: OasRow) => {
    if (!ctx) return;
    if (row.verdict === "UNREGISTERED") {
      if (!canRegister) {
        toast("'Route 등록' 또는 '새 Route with Spec 신규 등록' 권한이 없어 등록할 수 없습니다.", "error");
        return;
      }
      navigate(`/routes/${env}/new`, {
        state: {
          prefill: prefillFromSpec(row, serviceId),
          returnTo,
          returnLabel: "새 Route with Spec",
          // 'Route 등록' 권한이 없으면 신규 등록 전용 API 로 보낸다 (이미 등록된 경로면 서버가 막는다)
          createPath: ctx.routes.create ? undefined : `/api/gateways/${env}/oas/routes`,
        },
      });
    } else if (!ctx.routes.view) {
      toast("'Route 상세조회' 권한이 없어 열 수 없습니다.", "error");
    } else if (row.verdict === "DIFF") {
      setDiffRow(row);
      window.scrollTo({ top: 0 });
    } else {
      navigate(`/routes/${env}/${encodeURIComponent(row.route!.id)}`);
    }
  };

  const rows = useMemo(() => {
    const all = result?.rows ?? [];
    return all.filter(
      (r) =>
        (filter === "all" || r.verdict === filter) &&
        matchAll([r.method, r.fullPath, r.path, r.operationId, r.summary, r.route?.attrs.name, r.spec.name], q),
    );
  }, [result, filter, q]);
  const dupCount = result?.rows.filter((r) => r.dupName).length ?? 0;

  if (ctxError) {
    return (
      <div className="main-inner">
        <Empty title="불러오지 못했습니다." message={ctxError} />
      </div>
    );
  }

  const step: 1 | 2 | 3 = !serviceId ? 1 : !parsed ? 2 : 3;
  const prefixFrom =
    service?.pathPrefix && prefix === service.pathPrefix
      ? "Service 의 path_prefix"
      : parsed && prefix === parsed.doc.serverPrefix
        ? "스펙의 servers[0].url"
        : "직접 입력";
  const stepCls = (n: number) => "step-card card-surface" + (step === n ? " active" : step > n ? " done" : " locked");

  return (
    <div className="main-inner wide">
      <div className="detail-head">
        <div style={{ minWidth: 0 }}>
          <div className="crumb">
            <a onClick={() => navigate("/routes" + (env === "dev" ? "" : `?env=${env}`))}>Route 목록</a>
            <span className="muted">/</span>
            <span>새 Route with Spec</span>
          </div>
          <h1 style={{ fontFamily: "var(--font-sans)" }}>새 Route with Spec</h1>
          <div className="sub">
            Service 를 고르고 OpenAPI 3 스펙을 불러오면, 스펙의 API(경로 × 메서드)를 그 Service 의 Route 와 비교합니다. 미등록 API 는 스펙 값으로 새 Route 를 만들고, 속성이 다른 Route 는 바꿀 항목만 골라 저장합니다.
          </div>
        </div>
      </div>

      <EnvTabs env={env} onChange={changeEnv} count={() => undefined} />

      {!ctx && <Loading />}
      {ctx && !ctx.canImport && (
        <Empty title="새 Route with Spec 권한이 없습니다." message={`포털 관리자에게 '${ctx.label}' 서버의 '새 Route with Spec' 또는 '새 Route with Spec 신규 등록' 권한을 요청하세요.`} />
      )}

      {ctx?.canImport && diffRow && result && (
        <SpecDiffPanel
          env={env}
          row={diffRow}
          canWrite={ctx.routes.write}
          onClose={() => setDiffRow(null)}
          onSaved={() => {
            setDiffRow(null);
            void compare();
          }}
          onOpenDetail={() => navigate(`/routes/${env}/${encodeURIComponent(diffRow.route!.id)}`)}
        />
      )}

      {ctx?.canImport && !diffRow && (
        <>
          <div className="step-grid">
            {/* ① Service */}
            <div className={stepCls(1)}>
              <h3 className="card-title">
                <span className="step-no">{step > 1 ? "✓" : "1"}</span>Service 선택
              </h3>
              <select className="text-input mono" value={serviceId} onChange={(e) => changeService(e.target.value)} aria-label="Service">
                <option value="">(Service 선택)</option>
                {ctx.services.map((s) => (
                  <option key={s.id} value={s.id}>
                    {s.id}
                    {s.name ? ` · ${s.name}` : ""}
                  </option>
                ))}
              </select>
              <div className="field-hint">
                이 Service 에 묶인 Route(service_id)하고만 비교합니다.
                {service && (
                  <>
                    <br />
                    이름 접두어 <b style={{ fontFamily: "var(--font-mono)" }}>{service.namePrefix || "(없음 — 경로 접두사로 만듦)"}</b>
                    <br />
                    경로 접두사 <b style={{ fontFamily: "var(--font-mono)" }}>{service.pathPrefix || "(없음 — 스펙 servers 로 채움)"}</b>
                  </>
                )}
              </div>
            </div>

            {/* ② 스펙 */}
            <div className={stepCls(2)}>
              <h3 className="card-title">
                <span className="step-no">{step > 2 ? "✓" : "2"}</span>스펙 불러오기
              </h3>
              <div
                className={"drop-zone" + (dragOver ? " over" : "")}
                onDragOver={(e) => {
                  e.preventDefault();
                  if (serviceId) setDragOver(true);
                }}
                onDragLeave={() => setDragOver(false)}
                onDrop={(e) => {
                  e.preventDefault();
                  setDragOver(false);
                  if (serviceId) void readFile(e.dataTransfer.files[0]);
                }}
              >
                <div>{serviceId ? "YAML · JSON 스펙 파일을 끌어다 놓거나" : "먼저 Service 를 고르세요."}</div>
                <div style={{ display: "flex", gap: 8, justifyContent: "center", marginTop: 10, flexWrap: "wrap" }}>
                  <button className="btn sm outline" onClick={() => fileRef.current?.click()} disabled={!serviceId || busy !== ""}>
                    파일 선택
                  </button>
                  <button
                    className="btn sm outline"
                    onClick={() => void parse({})}
                    disabled={!serviceId || busy !== "" || !service?.specUrl}
                    title={!serviceId ? "먼저 Service 를 고르세요" : service?.specUrl ? service.specUrl : "선택한 Service 에 spec_url(labels.spec_url)이 없습니다"}
                  >
                    spec_url 에서 불러오기
                  </button>
                </div>
                <input ref={fileRef} type="file" accept=".yaml,.yml,.json" style={{ display: "none" }}
                  onChange={(e) => {
                    void readFile(e.target.files?.[0]);
                    e.target.value = "";
                  }} />
              </div>
              {busy === "parse" && <div className="field-hint">스펙을 읽는 중…</div>}
              {parsed && (
                <div className="field-hint" style={{ display: "flex", gap: 8, alignItems: "center", flexWrap: "wrap" }}>
                  <span className="badge primary">{parsed.source.kind === "file" ? "파일" : "spec_url"}</span>
                  <span style={{ fontFamily: "var(--font-mono)", overflowWrap: "anywhere" }}>{parsed.source.name}</span>
                  <span>
                    · {parsed.doc.title || "(제목 없음)"} {parsed.doc.version && `v${parsed.doc.version}`} · OpenAPI {parsed.doc.openapi} · API {parsed.doc.ops.length}건
                  </span>
                  <button className="btn sm ghost" onClick={() => { setParsed(null); setResult(null); }}>지우기</button>
                </div>
              )}
            </div>

            {/* ③ 경로 접두사 */}
            <div className={stepCls(3)}>
              <h3 className="card-title">
                <span className="step-no">3</span>경로 접두사
              </h3>
              <input className="text-input mono" value={prefix} placeholder={parsed ? "/api/v1/erp (비우면 접두사 없음)" : "스펙을 불러오면 채워집니다"}
                disabled={!parsed} onChange={(e) => setPrefix(e.target.value)} aria-label="경로 접두사" />
              <div className="field-hint">
                {parsed && <><span className="badge neutral">{prefixFrom}</span>{" "}</>}
                Route uri = 접두사 + 스펙 경로. Service 의 path_prefix 가 기본값이고(없으면 스펙 servers[0].url 경로), 고치면 다시 비교합니다. proxy-rewrite 는 접두사를 떼고 백엔드로 보냅니다.
                {parsed && service?.pathPrefix && prefix !== service.pathPrefix && (
                  <>
                    {" "}
                    <a onClick={() => setPrefix(service.pathPrefix)}>Service 값({service.pathPrefix})으로 되돌리기</a>
                  </>
                )}
              </div>
            </div>
          </div>

          {error && (
            <div style={{ margin: "12px 0" }}>
              <Notice kind="error">{error}</Notice>
            </div>
          )}
          {parsed?.doc.warnings.map((w) => (
            <div key={w} style={{ margin: "12px 0" }}>
              <Notice kind="warning">{w}</Notice>
            </div>
          ))}

          {!serviceId && !error && <Empty title="① 비교할 Service 를 고르세요." message="Service 를 고르면 스펙을 불러올 수 있습니다." />}
          {serviceId && !parsed && !error && <Empty title="② 스펙을 불러오세요." message="스펙 파일을 올리거나, Service 에 spec_url 이 있으면 'spec_url 에서 불러오기' 를 누르세요." />}
          {parsed && serviceId && !result && busy === "compare" && <Loading message="Route 와 비교하는 중…" />}

          {result && (
            <>
              <div className="verdict-cards">
                {(
                  [
                    ["all", "전체", result.counts.total, "neutral"],
                    ["SAME", "일치", result.counts.same, "success"],
                    ["DIFF", "속성 차이", result.counts.diff, "warning"],
                    ["UNREGISTERED", "미등록", result.counts.unregistered, "info"],
                  ] as [Filter, string, number, string][]
                ).map(([k, label, n, tone]) => (
                  <button key={k} className={"verdict-card " + tone + (filter === k ? " on" : "")} onClick={() => setFilter(k)} aria-pressed={filter === k}>
                    <span className="verdict-label">{label}</span>
                    <span className="verdict-value">{n}</span>
                  </button>
                ))}
              </div>
              <div className="toolbar compact" style={{ flexWrap: "wrap" }}>
                <SearchBox value={q} onChange={setQ} placeholder="path · operationId · summary · Route 이름" />
                <div className="meta" style={{ marginLeft: "auto" }}>
                  {busy === "compare" ? "비교 중…" : `Service '${result.service.id}' 의 Route ${result.routeCount}개와 비교 · Route 조회 ${fmtIso(result.routesFetchedAt, true)}`}
                </div>
              </div>
              {dupCount > 0 && (
                <div style={{ marginBottom: 12 }}>
                  <Notice kind="warning">
                    미등록 API {dupCount}건의 제안 이름이 서로 겹칩니다 (끝 경로 파라미터를 빼고 이름을 만들기 때문). 등록할 때 이름을 구분해 주세요.
                  </Notice>
                </div>
              )}
              {!canRegister && !ctx.routes.write && (
                <div style={{ marginBottom: 12 }}>
                  <Notice kind="info">'Route 등록' · 'Route 수정' 권한이 없어 비교만 할 수 있습니다.</Notice>
                </div>
              )}
              {ctx.canSpecCreate && !ctx.routes.create && (
                <div style={{ marginBottom: 12 }}>
                  <Notice kind="info">
                    '새 Route with Spec 신규 등록' 권한으로 <b>미등록</b> API 만 새 Route 로 등록할 수 있습니다.{!ctx.routes.write && " 속성 차이를 고치려면 'Route 수정' 권한이 필요합니다."}
                  </Notice>
                </div>
              )}
              <div className="table-scroll">
                <table className="kw-table one-line" style={{ minWidth: 1080 }}>
                  <colgroup>
                    <col style={{ width: 100 }} />
                    <col />
                    <col style={{ width: 240 }} />
                    <col style={{ width: 170 }} />
                    <col style={{ width: 300 }} />
                  </colgroup>
                  <thead>
                    <tr>
                      <th>method</th>
                      <th>path</th>
                      <th>operationId / summary</th>
                      <th>판정</th>
                      <th>대상 Route</th>
                    </tr>
                  </thead>
                  <tbody>
                    {rows.length === 0 && (
                      <tr>
                        <td colSpan={5}>
                          <Empty message={filter === "UNREGISTERED" && !q ? "미등록 API 가 없습니다. 스펙의 API 가 모두 Route 로 등록되어 있습니다." : "조건에 맞는 API 가 없습니다."} />
                        </td>
                      </tr>
                    )}
                    {rows.map((r) => (
                      <tr key={r.method + " " + r.path} className="click" onClick={() => openRow(r)}
                        title={r.verdict === "UNREGISTERED" ? "스펙 값으로 새 Route 등록" : r.verdict === "DIFF" ? "바꿀 항목을 골라 저장" : "Route 상세"}>
                        <td>
                          <span className="badge neutral" style={{ fontFamily: "var(--font-mono)" }}>{r.method}</span>
                        </td>
                        <td className="mono" style={{ color: "var(--gray-800)" }} title={r.fullPath}>
                          {r.fullPath}
                          {r.fullPath !== r.path && <span className="cell-sub" style={{ fontFamily: "var(--font-mono)" }}>스펙 {r.path}</span>}
                        </td>
                        <td title={r.summary}>
                          <span className="cell-1" style={{ fontFamily: "var(--font-mono)", fontSize: 12 }}>{r.operationId || <span className="muted">—</span>}</span>
                          {r.summary && <span className="cell-sub">{r.summary}</span>}
                        </td>
                        <td>
                          <span className={"badge " + VERDICT[r.verdict].cls}>{VERDICT[r.verdict].label}</span>
                          {r.verdict === "DIFF" && <span className="cell-sub">{r.changed.map((k) => FIELD_LABEL[k]).join(" · ")}</span>}
                          {r.wildcard && <span className="cell-sub">와일드카드(끝 *) 일치</span>}
                        </td>
                        <td>
                          {r.route ? (
                            <>
                              <span className="cell-1">
                                <span className="name" style={{ fontFamily: "var(--font-mono)", fontSize: 12 }}>{r.route.attrs.name || r.route.id}</span>
                                {r.route.status !== 1 && <span className="badge neutral" style={{ marginLeft: 6 }}>비활성</span>}
                                {r.route.internal && <span className="badge neutral" style={{ marginLeft: 6 }}>내부용</span>}
                              </span>
                              <span className="cell-sub" style={{ fontFamily: "var(--font-mono)" }}>
                                {r.route.id} · {r.route.attrs.uri}
                              </span>
                            </>
                          ) : (
                            <>
                              <span className="cell-1">
                                <span className="name" style={{ fontFamily: "var(--font-mono)", fontSize: 12 }}>{r.spec.name}</span>
                                {r.dupName && <span className="badge warning" style={{ marginLeft: 6 }}>이름 중복</span>}
                              </span>
                              <span className="cell-sub" style={{ fontFamily: "var(--font-mono)" }}>
                                신규 → {r.spec.uri}
                                {r.spec.rewriteRegex.length >= 2 ? ` · regex ${r.spec.rewriteRegex[1]}` : r.spec.rewrite ? ` · rewrite ${r.spec.rewrite}` : ""}
                              </span>
                            </>
                          )}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <div className="field-hint">
                {rows.length}건 / 스펙 전체 {result.counts.total}건 · 비교 항목: name · uri · proxy-rewrite · desc (methods · status · 권한그룹은 비교하지 않습니다). 경로는 대소문자를 구분하고, 메서드가 다르면 미등록입니다.
              </div>
            </>
          )}
        </>
      )}
    </div>
  );
}

import { useEffect, useMemo, useRef, useState } from "react";
import { Link, useLocation, useNavigate } from "react-router";
import { useMe } from "../auth/AuthContext";
import { copyText } from "../lib/clipboard";
import { api, apiStream, ApiError } from "../lib/http";
import type { AiContextKind, AiLookup, AiStatus, Env, FaqDetail } from "../lib/types";
import AiAnswer from "./ai/AiAnswer";
import { lookupKey } from "./ai/AiActionCard";
import { IconSparkle, IconX } from "./Icons";
import { useToast } from "./Toast";

interface Msg {
  role: "user" | "assistant";
  content: string;
  /** 답변 실패 — 다음 질문의 대화 기록에는 넣지 않는다 */
  error?: boolean;
  /** 삭제 API 호출이 있어 차단됨 — 기록 · FAQ 에서 뺀다 */
  blocked?: boolean;
  /** 이 질문에 붙여 보낸 설정 */
  context?: string;
  /** 포털 안내 (첨부 권한 없음 등) */
  notices?: string[];
  /** 이 답변에 참고로 넣은 llm-wiki 페이지 */
  wiki?: { slug: string; title: string }[];
  /** AI 의 조회 요청을 포털이 처리한 결과 */
  lookups?: Record<string, AiLookup>;
  /** FAQ 등록에 쓰는 서버 답변 id */
  messageId?: string;
  faqId?: number;
}

interface Ctx {
  env: Env;
  kind: AiContextKind;
  id: string;
  label: string;
}

const KIND_LABEL: Record<AiContextKind, string> = { consumer: "Consumer", route: "Route", service: "Service", upstream: "Upstream" };
const FAQ_CATEGORIES = ["Consumer", "Route", "Service", "Upstream", "권한", "배포", "기타"];

/** 지금 보고 있는 상세 화면 → 첨부할 수 있는 리소스 */
function contextOf(pathname: string): Ctx | null {
  const m = pathname.match(/^\/(consumers|routes|services|upstreams)\/(dev|prod)\/([^/]+)$/);
  if (!m || m[3] === "new") return null;
  const kind = m[1].slice(0, -1) as AiContextKind;
  const id = decodeURIComponent(m[3]);
  const env = m[2] as Env;
  return { env, kind, id, label: `${env === "dev" ? "개발" : "운영"} ${KIND_LABEL[kind]} '${id}'` };
}

/** 화면이 보고 있는 서버 (상세 경로 또는 ?env=) */
function envOf(pathname: string, search: string): Env {
  const m = pathname.match(/^\/\w+\/(dev|prod)\//);
  if (m) return m[1] as Env;
  return new URLSearchParams(search).get("env") === "prod" ? "prod" : "dev";
}

const GENERAL = [
  "ERP 시스템에서 인사 API 를 호출하고 싶어. 무엇을 하면 돼?",
  "권한 검사가 없는(전체 허용) Route 를 정리해 줘",
  "Route 권한그룹(shi-auth)은 어떻게 동작해?",
];
const ATTACHED = ["이 설정을 쉽게 설명해 줘", "이 설정에서 문제가 될 만한 부분을 점검해 줘", "어떤 Consumer 가 호출할 수 있는지 알려 줘"];

/** 다른 화면(FAQ 등)에서 AI 창을 열고 질문을 채울 때 */
export const AI_ASK_EVENT = "portal:ai-ask";

/**
 * AI — 오른쪽 아래 버튼으로 여는 대화 창 (FabriX). 설정이 없으면 보이지 않는다.
 *  - 현재 등록 정보(개발·운영 목록)와 내 권한을 참고해 답하고, 상황을 말하면 할 일을 안내한다
 *  - 상세 설정이 필요하면 AI 가 조회를 요청하고 포털이 권한을 확인해 처리한다 (조회 칩)
 *  - 수정 · 등록 제안은 카드로 보이고, 권한이 있으면 변경 내용을 보고 저장한다. 삭제는 하지 않는다
 *  - 마음에 드는 답변은 'FAQ 로 등록' (질문자 정보는 서버가 가린다)
 */
export default function AiAssistant() {
  const location = useLocation();
  const toast = useToast();
  const [status, setStatus] = useState<AiStatus | null>(null);
  const [open, setOpen] = useState(false);
  /** 닫는 애니메이션 중 (끝나면 open=false) */
  const [closing, setClosing] = useState(false);
  const [wide, setWide] = useState(false);
  const [msgs, setMsgs] = useState<Msg[]>([]);
  const [input, setInput] = useState("");
  const [model, setModel] = useState("default");
  const [attach, setAttach] = useState(true);
  const [busy, setBusy] = useState(false);
  const [thinking, setThinking] = useState(false);
  const [faqFor, setFaqFor] = useState<number | null>(null);
  const abort = useRef<AbortController | null>(null);
  const listRef = useRef<HTMLDivElement>(null);
  const me = useMe();
  const navigate = useNavigate();

  const screenEnv = envOf(location.pathname, location.search);
  const [env, setEnv] = useState<Env>(screenEnv);
  // 다른 서버 화면으로 가면 기준 서버도 따라간다 (대화 중이 아닐 때)
  useEffect(() => {
    if (!busy) setEnv(screenEnv);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [screenEnv]);

  useEffect(() => {
    api<AiStatus>("/api/ai/status")
      .then(setStatus)
      .catch(() => setStatus(null));
  }, []);

  useEffect(() => {
    const h = (e: Event) => {
      const q = (e as CustomEvent<string>).detail;
      setOpen(true);
      setClosing(false);
      if (typeof q === "string") setInput(q);
    };
    window.addEventListener(AI_ASK_EVENT, h);
    return () => window.removeEventListener(AI_ASK_EVENT, h);
  }, []);

  const ctx = useMemo(() => contextOf(location.pathname), [location.pathname]);

  useEffect(() => {
    listRef.current?.scrollTo({ top: listRef.current.scrollHeight });
  }, [msgs, thinking]);

  useEffect(() => () => abort.current?.abort(), []);

  if (!status?.enabled) return null;

  const patchLast = (f: (m: Msg) => Msg) =>
    setMsgs((ms) => {
      const copy = ms.slice();
      copy[copy.length - 1] = f(copy[copy.length - 1]);
      return copy;
    });

  const send = async (text: string) => {
    const q = text.trim();
    if (!q || busy) return;
    const useCtx = attach && ctx ? ctx : null;
    const history = msgs.filter((m) => !m.error && !m.blocked).slice(-19).map((m) => ({ role: m.role, content: m.content }));
    setMsgs([...msgs, { role: "user", content: q, context: useCtx?.label }, { role: "assistant", content: "" }]);
    setInput("");
    setBusy(true);
    setThinking(false);
    setFaqFor(null);
    const ac = new AbortController();
    abort.current = ac;
    try {
      await apiStream(
        "/api/ai/chat",
        {
          messages: [...history, { role: "user", content: q }],
          model,
          env,
          context: useCtx ? { env: useCtx.env, kind: useCtx.kind, id: useCtx.id } : undefined,
        },
        (e) => {
          const d = e.data;
          if (e.event === "thinking") setThinking(true);
          else if (e.event === "delta") {
            setThinking(false);
            patchLast((m) => ({ ...m, content: m.content + String(d.text ?? "") }));
          } else if (e.event === "notice") {
            patchLast((m) => ({ ...m, notices: [...(m.notices ?? []), String(d.message ?? "")] }));
          } else if (e.event === "wiki") {
            const pages = Array.isArray(d.pages) ? (d.pages as { slug: string; title: string }[]) : [];
            patchLast((m) => ({ ...m, wiki: pages }));
          } else if (e.event === "lookup") {
            const l = d as unknown as AiLookup;
            patchLast((m) => ({ ...m, lookups: { ...(m.lookups ?? {}), [lookupKey(l.kind, l.env, l.id)]: l } }));
          } else if (e.event === "blocked") {
            patchLast((m) => ({ ...m, content: String(d.message ?? ""), blocked: true }));
          } else if (e.event === "done") {
            patchLast((m) => ({ ...m, messageId: String(d.messageId ?? "") || undefined }));
          } else if (e.event === "error") {
            patchLast((m) => ({ ...m, content: String(d.message ?? "AI 답변 중 오류가 발생했습니다."), error: true }));
          }
        },
        ac.signal,
      );
      if (ac.signal.aborted) patchLast((m) => ({ ...m, content: m.content + (m.content ? "\n\n" : "") + "-# (중지함)", messageId: undefined }));
    } catch (e) {
      patchLast((m) => ({ ...m, content: e instanceof ApiError ? e.message : String(e), error: true }));
    } finally {
      setBusy(false);
      setThinking(false);
      abort.current = null;
      setMsgs((ms) => {
        const last = ms[ms.length - 1];
        if (last && last.role === "assistant" && !last.content.trim() && !last.error && !last.blocked) {
          const copy = ms.slice();
          copy[copy.length - 1] = { ...last, content: "답변이 비어 있습니다. 다시 시도하세요.", error: true };
          return copy;
        }
        return ms;
      });
    }
  };

  const close = () => {
    setClosing(true);
    window.setTimeout(() => {
      setOpen(false);
      setClosing(false);
    }, 120);
  };

  const suggestions = ctx && attach ? ATTACHED : GENERAL;
  const lastIndex = msgs.length - 1;

  return (
    <>
      {!open && (
        <button className="ai-fab" onClick={() => setOpen(true)} title="AI 에게 묻기" aria-label="AI 열기">
          <span className="ai-fab-mark">
            <IconSparkle size={16} />
          </span>
          AI
        </button>
      )}
      {open && (
        <aside className={"ai-panel" + (closing ? " closing" : "") + (wide ? " wide" : "")} aria-label="AI">
          <div className="ai-head">
            <div style={{ minWidth: 0, display: "flex", alignItems: "center", gap: 10 }}>
              <span className="ai-fab-mark sm">
                <IconSparkle size={14} />
              </span>
              <span>
                <b>AI</b>
                <span className="ai-sub" title={status.mock ? "FabriX 를 부르지 않는 가짜 답변" : undefined}>{status.mock ? "mock 모드" : "Samsung FabriX"}</span>
              </span>
            </div>
            <div style={{ display: "flex", gap: 6, alignItems: "center" }}>
              {status.models.length > 1 && (
                <select className="text-input" style={{ height: 30, width: 176, fontSize: 12 }} value={model} onChange={(e) => setModel(e.target.value)} disabled={busy} aria-label="모델">
                  {status.models.map((m) => (
                    <option key={m.key} value={m.key}>{m.label}</option>
                  ))}
                </select>
              )}
              <button className="icon-btn" onClick={() => setWide((v) => !v)} title={wide ? "작게 보기" : "크게 보기"} aria-label={wide ? "작게 보기" : "크게 보기"}>
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">
                  {wide ? <path d="M9 4v5H4M15 4v5h5M9 20v-5H4M15 20v-5h5" /> : <path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5" />}
                </svg>
              </button>
              <button className="icon-btn" onClick={close} title="닫기">
                <IconX size={18} />
              </button>
            </div>
          </div>
          <div className="ai-bar">
            <span className="ai-bar-label">기준 서버</span>
            <div className="ai-seg" role="radiogroup" aria-label="기준 서버">
              {(["dev", "prod"] as Env[]).map((e) => (
                <button key={e} role="radio" aria-checked={env === e} className={env === e ? "on" : ""} onClick={() => setEnv(e)} disabled={busy}>
                  {e === "dev" ? "개발" : "운영"}
                </button>
              ))}
            </div>
            <span className="ai-bar-hint">개발·운영 등록 정보와 내 권한을 참고해 답합니다</span>
            <button className="btn sm ghost" style={{ marginLeft: "auto" }} onClick={() => { setMsgs([]); setFaqFor(null); }} disabled={busy || msgs.length === 0} title="대화 지우기">
              새 대화
            </button>
          </div>

          <div
            className="ai-list"
            ref={listRef}
            onClick={(e) => {
              // 답변 속 [[위키 링크]] — 관리자는 llm-wiki 페이지로 이동
              const el = (e.target as HTMLElement).closest<HTMLElement>("[data-wiki-slug]");
              if (el && me.admin) {
                navigate(`/admin/wiki?page=${encodeURIComponent(el.dataset.wikiSlug ?? "")}`);
                close();
              }
            }}
          >
            {msgs.length === 0 && (
              <div className="ai-empty">
                <p>
                  APISIX 설정, 포털 사용법, 권한 구조를 물어보거나 <b>하고 싶은 일</b>을 말해 보세요. 지금 등록된 정보를 보고 무엇을 하면 되는지 안내합니다.
                  {ctx ? " 지금 보고 있는 설정을 첨부해 물어볼 수도 있습니다." : ""}
                </p>
                <div className="ai-suggest">
                  {suggestions.map((s) => (
                    <button key={s} className="chip" onClick={() => void send(s)}>{s}</button>
                  ))}
                </div>
              </div>
            )}
            {msgs.map((m, i) => {
              const streaming = busy && i === lastIndex;
              return (
                <div key={i} className={`ai-msg ${m.role}${m.error ? " error" : ""}${m.blocked ? " blocked" : ""}`}>
                  {m.context && <div className="ai-ctx-tag">첨부: {m.context}</div>}
                  {m.role === "user" ? (
                    <div className="ai-bubble">{m.content}</div>
                  ) : (
                    <>
                      {m.notices?.map((n) => (
                        <div key={n} className="ai-notice">{n}</div>
                      ))}
                      <div className={"ai-bubble" + (streaming && m.content ? " streaming" : "")}>
                        {m.blocked ? (
                          <div className="md">
                            <div className="md-callout caution" role="alert">
                              <div className="md-callout-title"><span className="ic" aria-hidden>!</span>차단됨</div>
                              <div className="md-callout-body"><p>{m.content}</p></div>
                            </div>
                          </div>
                        ) : m.content ? (
                          m.error ? <p className="md-plain">{m.content}</p> : <AiAnswer text={m.content} live streaming={streaming} lookups={m.lookups} />
                        ) : (
                          <span className="muted">
                            <span className="typing" aria-hidden>
                              <i />
                              <i />
                              <i />
                            </span>
                            {thinking ? "생각 중" : "답변을 기다리는 중"}
                          </span>
                        )}
                      </div>
                      {m.wiki && m.wiki.length > 0 && !m.error && !m.blocked && (
                        <div className="ai-wiki" title="이 질문과 관련된 llm-wiki 페이지를 AI 에게 참고로 주었습니다">
                          <span className="lbl">llm-wiki 참고</span>
                          {m.wiki.map((w) =>
                            me.admin ? (
                              <Link key={w.slug} className="ai-wiki-ref" to={`/admin/wiki?page=${encodeURIComponent(w.slug)}`} onClick={close}>
                                {w.title}
                              </Link>
                            ) : (
                              <span key={w.slug} className="ai-wiki-ref">{w.title}</span>
                            ),
                          )}
                        </div>
                      )}
                      {!streaming && !m.error && !m.blocked && m.content && (
                        <div className="ai-tools">
                          <button className="btn sm ghost" onClick={() => void copyText(m.content).then((ok) => ok && toast("답변을 복사했습니다."))}>
                            복사
                          </button>
                          {m.faqId ? (
                            <Link className="btn sm ghost" to={`/faq?id=${m.faqId}`} onClick={close}>FAQ 에서 보기</Link>
                          ) : m.messageId ? (
                            <button className="btn sm ghost" onClick={() => setFaqFor(faqFor === i ? null : i)}>
                              FAQ 로 등록
                            </button>
                          ) : null}
                        </div>
                      )}
                      {faqFor === i && m.messageId && (
                        <FaqForm
                          question={msgs[i - 1]?.content ?? ""}
                          messageId={m.messageId}
                          hasHistory={i > 1}
                          onCancel={() => setFaqFor(null)}
                          onSaved={(f) => {
                            setFaqFor(null);
                            setMsgs((ms) => ms.map((x, j) => (j === i ? { ...x, faqId: f.id } : x)));
                            toast("FAQ 로 등록했습니다. 질문자 정보는 가려서 저장했습니다.");
                          }}
                        />
                      )}
                    </>
                  )}
                </div>
              );
            })}
          </div>

          <div className="ai-input">
            {ctx && (
              <label className="switch-row" style={{ fontSize: 12, fontWeight: 400, color: "var(--gray-600)" }} title="서버가 게이트웨이에서 다시 읽어 비밀값(secret · key · token)을 *** 로 가린 뒤 보냅니다. 상세조회 권한이 필요합니다.">
                <input type="checkbox" checked={attach} onChange={(e) => setAttach(e.target.checked)} disabled={busy} />
                현재 화면 첨부: {ctx.label}
              </label>
            )}
            <div style={{ display: "flex", gap: 8, alignItems: "flex-end" }}>
              <textarea
                className="text-input"
                rows={2}
                value={input}
                placeholder="질문이나 하고 싶은 일을 입력하세요 (Enter 보내기, Shift+Enter 줄바꿈)"
                onChange={(e) => setInput(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
                    e.preventDefault();
                    void send(input);
                  }
                }}
                style={{ resize: "none", height: "auto", minHeight: 56, padding: "8px 12px" }}
              />
              {busy ? (
                <button className="btn md outline" onClick={() => abort.current?.abort()}>중지</button>
              ) : (
                <button className="btn md solid-primary" onClick={() => void send(input)} disabled={!input.trim()}>보내기</button>
              )}
            </div>
            <div className="field-hint" style={{ marginTop: 0 }}>
              답변은 틀릴 수 있습니다. 수정·등록 제안은 변경 내용을 확인한 뒤 직접 저장하세요. 삭제는 AI 로 하지 않습니다.
            </div>
          </div>
        </aside>
      )}
    </>
  );
}

/** 답변을 FAQ 로 등록하는 작은 폼 — 제목(질문 첫 줄) · 분류 · 앞 대화 포함 */
function FaqForm({ question, messageId, hasHistory, onCancel, onSaved }: {
  question: string;
  messageId: string;
  hasHistory: boolean;
  onCancel: () => void;
  onSaved: (f: FaqDetail) => void;
}) {
  const [title, setTitle] = useState(() => (question.split("\n").find((l) => l.trim()) ?? "").slice(0, 120));
  const [category, setCategory] = useState("기타");
  const [history, setHistory] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const save = async () => {
    setSaving(true);
    setError(null);
    try {
      onSaved(await api<FaqDetail>("/api/faq", { method: "POST", body: { messageId, title, category, includeHistory: history } }));
    } catch (e) {
      setError(e instanceof ApiError ? e.message : String(e));
      setSaving(false);
    }
  };
  return (
    <div className="ai-faq-form">
      <b>AI FAQ 로 등록</b>
      <input className="text-input" value={title} onChange={(e) => setTitle(e.target.value)} placeholder="제목" maxLength={200} aria-label="FAQ 제목" />
      <div style={{ display: "flex", gap: 8, alignItems: "center", flexWrap: "wrap" }}>
        <select className="text-input" style={{ width: 140, height: 32, fontSize: 13 }} value={category} onChange={(e) => setCategory(e.target.value)} aria-label="FAQ 분류">
          {FAQ_CATEGORIES.map((c) => (
            <option key={c} value={c}>{c}</option>
          ))}
        </select>
        {hasHistory && (
          <label className="switch-row" style={{ fontSize: 12 }}>
            <input type="checkbox" checked={history} onChange={(e) => setHistory(e.target.checked)} />
            앞 대화도 포함
          </label>
        )}
      </div>
      <div className="field-hint" style={{ marginTop: 0 }}>
        질문자 정보(이름 · EPID · Knox ID · 메일 · 전화번호)는 가려서 저장합니다. 등록한 사람은 FAQ 에 나오지 않습니다.
      </div>
      {error && <div className="ai-notice error">{error}</div>}
      <div style={{ display: "flex", gap: 6, justifyContent: "flex-end" }}>
        <button className="btn sm outline" onClick={onCancel} disabled={saving}>취소</button>
        <button className="btn sm solid-primary" onClick={() => void save()} disabled={saving || !title.trim()}>
          {saving ? "등록 중…" : "등록"}
        </button>
      </div>
    </div>
  );
}

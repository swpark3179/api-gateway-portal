import { useCallback, useEffect, useMemo, useRef, useState, type MouseEvent, type ReactNode } from "react";
import { useSearchParams } from "react-router";
import { IconPlus, IconRefresh, IconX } from "../../components/Icons";
import { SearchBox } from "../../components/ListParts";
import { Empty, Loading, Notice } from "../../components/StateBlock";
import { useToast } from "../../components/Toast";
import { fmtIso } from "../../lib/format";
import { api, ApiError } from "../../lib/http";
import { Markdown } from "../../lib/markdown";
import type {
  WikiApplied,
  WikiHit,
  WikiLintReport,
  WikiLogRow,
  WikiMeta,
  WikiPageDetail,
  WikiPageInput,
  WikiPageRow,
  WikiProposal,
  WikiRawInput,
  WikiRawView,
  WikiType,
} from "../../lib/types";

/**
 * llm-wiki 관리 (설정 관리자).
 *
 *  - 페이지: 색인(종류별) · 검색(BM25) · 보기(역링크) · 새 페이지 · 수정 · 삭제
 *  - 수집: 원문을 올리면 AI 가 source · entity · concept 페이지 생성·갱신을 제안 → 고르고 고쳐서 저장
 *  - 점검: 없는 링크 · 고아 · 짧은 본문 · 근거 없음 등
 *  - 기록: 수집 · 편집 · 삭제
 * AI 질문에는 관련 페이지가 자동으로 참고로 들어간다 (없으면 원래대로 답한다).
 */
type Tab = "pages" | "ingest" | "lint" | "log";

const TYPE_LABEL: Record<WikiType, string> = { source: "원문 요약 (source)", entity: "대상 (entity)", concept: "개념·규칙 (concept)", synthesis: "종합 (synthesis)" };
const TYPE_SHORT: Record<WikiType, string> = { source: "source", entity: "entity", concept: "concept", synthesis: "synthesis" };
const STATUS_CLS: Record<string, string> = { draft: "neutral", stable: "success", contested: "warning", superseded: "neutral", archived: "neutral" };
const STATUS_LABEL: Record<string, string> = { draft: "draft · 검토 전", stable: "stable", contested: "contested · 충돌", superseded: "superseded · 대체됨", archived: "archived" };

const errText = (e: unknown) =>
  e instanceof ApiError ? (e.body?.details?.length ? `${e.message} ${e.body.details.join(" / ")}` : e.message) : String(e);

/** [[slug]] 누름을 처리한다 (Markdown 의 md-wikilink · data-wiki-slug) */
function onWikiClick(open: (slug: string) => void) {
  return (e: MouseEvent) => {
    const el = (e.target as HTMLElement).closest<HTMLElement>("[data-wiki-slug]");
    if (el?.dataset.wikiSlug) open(el.dataset.wikiSlug);
  };
}

export default function WikiScreen() {
  const [params, setParams] = useSearchParams();
  const tab: Tab = (["pages", "ingest", "lint", "log"] as Tab[]).includes(params.get("tab") as Tab) ? (params.get("tab") as Tab) : "pages";
  const pageSlug = params.get("page");
  const [meta, setMeta] = useState<WikiMeta | null>(null);
  const [rows, setRows] = useState<WikiPageRow[] | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);

  const reload = useCallback(async () => {
    try {
      setRows(await api<WikiPageRow[]>("/api/admin/wiki/pages"));
      setLoadError(null);
    } catch (e) {
      setLoadError(errText(e));
    }
  }, []);

  useEffect(() => {
    api<WikiMeta>("/api/admin/wiki/meta").then(setMeta).catch(() => undefined);
    void reload();
  }, [reload]);

  const go = (t: Tab, extra: Record<string, string> = {}) => setParams({ ...(t === "pages" ? {} : { tab: t }), ...extra });
  const openPage = (slug: string | null) => go("pages", slug ? { page: slug } : {});

  return (
    <div className="main-inner wide">
      <div className="page-header" style={{ marginBottom: 16 }}>
        <div>
          <h1 className="page-title">llm-wiki</h1>
          <p className="page-sub">
            원문을 AI 가 한 번 읽어 서로 링크된 지식 페이지로 쌓아 둡니다. AI 질문에는 관련 페이지가 자동으로 참고로 들어가고, 관련 페이지가 없으면 원래대로 답합니다.
          </p>
        </div>
      </div>

      <div className="tabs" style={{ marginBottom: 16 }}>
        {(
          [
            ["pages", `페이지${rows ? ` (${rows.length})` : ""}`],
            ["ingest", "수집"],
            ["lint", "점검"],
            ["log", "기록"],
          ] as [Tab, string][]
        ).map(([k, label]) => (
          <div key={k} className={"tab" + (tab === k ? " on" : "")} onClick={() => go(k)}>
            {label}
          </div>
        ))}
      </div>

      {loadError && (
        <div style={{ marginBottom: 12 }}>
          <Notice kind="error">{loadError}</Notice>
        </div>
      )}
      {!meta || !rows ? (
        !loadError && <Loading />
      ) : tab === "pages" ? (
        <PagesTab meta={meta} rows={rows} slug={pageSlug} openPage={openPage} onChanged={reload} />
      ) : tab === "ingest" ? (
        <IngestTab meta={meta} openPage={openPage} onChanged={reload} />
      ) : tab === "lint" ? (
        <LintTab openPage={openPage} />
      ) : (
        <LogTab openPage={openPage} />
      )}
    </div>
  );
}

// ── 페이지 ────────────────────────────────────────────────────

function PagesTab({ meta, rows, slug, openPage, onChanged }: {
  meta: WikiMeta;
  rows: WikiPageRow[];
  slug: string | null;
  openPage: (slug: string | null) => void;
  onChanged: () => Promise<void>;
}) {
  const [q, setQ] = useState("");
  const [type, setType] = useState<"" | WikiType>("");
  const [hits, setHits] = useState<WikiHit[] | null>(null);
  const [creating, setCreating] = useState(false);

  // 검색어가 있으면 서버 BM25 검색 (입력이 멈춘 뒤)
  useEffect(() => {
    if (!q.trim()) {
      setHits(null);
      return;
    }
    const t = window.setTimeout(() => {
      api<WikiHit[]>(`/api/admin/wiki/search?q=${encodeURIComponent(q)}&limit=30`).then(setHits).catch(() => setHits([]));
    }, 250);
    return () => window.clearTimeout(t);
  }, [q]);

  const counts = useMemo(() => {
    const c: Record<string, number> = {};
    rows.forEach((r) => (c[r.type] = (c[r.type] ?? 0) + 1));
    return c;
  }, [rows]);
  const visible = rows.filter((r) => !type || r.type === type);

  useEffect(() => {
    if (slug) setCreating(false);
  }, [slug]);

  return (
    <div className="wiki-layout">
      <div className="card-surface wiki-index">
        <div style={{ display: "flex", gap: 8, alignItems: "center" }}>
          <div style={{ flex: 1 }}>
            <SearchBox value={q} onChange={setQ} placeholder="제목 · 별칭 · 요약 · 본문 검색" />
          </div>
          <button className="btn sm solid-primary" onClick={() => { setCreating(true); openPage(null); }} title="새 페이지 직접 작성">
            <IconPlus size={14} /> 새 페이지
          </button>
        </div>
        {!hits && (
          <div className="wiki-type-chips">
            <span className={"chip" + (type === "" ? " on" : "")} onClick={() => setType("")}>전체 ({rows.length})</span>
            {meta.types.map((t) => (
              <span key={t} className={"chip" + (type === t ? " on" : "")} onClick={() => setType(t)}>
                {TYPE_SHORT[t]} ({counts[t] ?? 0})
              </span>
            ))}
          </div>
        )}
        <div className="wiki-index-list">
          {hits ? (
            hits.length === 0 ? (
              <Empty message="검색 결과가 없습니다." />
            ) : (
              hits.map((h) => (
                <div key={h.slug} className={"wiki-row" + (slug === h.slug ? " on" : "")} onClick={() => openPage(h.slug)}>
                  <div className="wiki-row-title">
                    <span className="badge neutral">{TYPE_SHORT[h.type]}</span> {h.title}
                    <span className="muted" style={{ marginLeft: "auto", fontSize: 11 }}>{h.score.toFixed(1)}</span>
                  </div>
                  <div className="wiki-row-sub">{h.snippet || h.summary}</div>
                </div>
              ))
            )
          ) : visible.length === 0 ? (
            <Empty title="페이지가 없습니다." message="'수집' 탭에서 원문을 올리거나 '새 페이지' 로 직접 작성하세요." />
          ) : (
            meta.types
              .filter((t) => visible.some((r) => r.type === t))
              .map((t) => (
                <div key={t}>
                  <div className="wiki-group">{TYPE_LABEL[t]}</div>
                  {visible
                    .filter((r) => r.type === t)
                    .map((r) => (
                      <div key={r.slug} className={"wiki-row" + (slug === r.slug ? " on" : "")} onClick={() => openPage(r.slug)} title={r.slug}>
                        <div className="wiki-row-title">
                          <span className="wiki-row-name">{r.title}</span>
                          {r.status !== "stable" && <span className={"badge " + (STATUS_CLS[r.status] ?? "neutral")}>{r.status}</span>}
                          {r.sourceDate && <span className="muted" style={{ marginLeft: "auto", fontSize: 11 }}>{r.sourceDate}</span>}
                        </div>
                        <div className="wiki-row-sub">{r.summary}</div>
                      </div>
                    ))}
                </div>
              ))
          )}
        </div>
      </div>

      <div>
        {creating ? (
          <PageEditor
            meta={meta}
            rows={rows}
            onCancel={() => setCreating(false)}
            onSaved={async (d) => {
              setCreating(false);
              await onChanged();
              openPage(d.slug);
            }}
          />
        ) : slug ? (
          <PagePanel key={slug} meta={meta} rows={rows} slug={slug} openPage={openPage} onChanged={onChanged} />
        ) : (
          <div className="card-surface" style={{ padding: 24 }}>
            <Empty title="페이지를 고르세요." message="왼쪽 색인에서 페이지를 누르면 내용 · 역링크를 볼 수 있습니다." />
          </div>
        )}
      </div>
    </div>
  );
}

function PagePanel({ meta, rows, slug, openPage, onChanged }: {
  meta: WikiMeta;
  rows: WikiPageRow[];
  slug: string;
  openPage: (slug: string | null) => void;
  onChanged: () => Promise<void>;
}) {
  const toast = useToast();
  const [d, setD] = useState<WikiPageDetail | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [editing, setEditing] = useState(false);
  const [raw, setRaw] = useState<WikiRawView | null>(null);

  const load = useCallback(async () => {
    try {
      setD(await api<WikiPageDetail>(`/api/admin/wiki/pages/${encodeURIComponent(slug)}`));
      setError(null);
    } catch (e) {
      setError(errText(e));
    }
  }, [slug]);
  useEffect(() => {
    void load();
  }, [load]);

  const remove = async () => {
    if (!d) return;
    const warn = d.backlinks.length ? `\n\n이 페이지를 링크하는 페이지 ${d.backlinks.length}개의 링크가 깨집니다.` : "";
    if (!window.confirm(`페이지 '${d.title}' (${d.slug}) 를 삭제할까요?${warn}`)) return;
    try {
      await api<void>(`/api/admin/wiki/pages/${encodeURIComponent(d.slug)}`, { method: "DELETE" });
      toast("페이지를 삭제했습니다.");
      await onChanged();
      openPage(null);
    } catch (e) {
      toast(errText(e), "error");
    }
  };

  if (error) return <div className="card-surface panel"><Notice kind="error">{error}</Notice></div>;
  if (!d) return <div className="card-surface panel"><Loading /></div>;
  if (editing) {
    return (
      <PageEditor
        meta={meta}
        rows={rows}
        page={d}
        onCancel={() => setEditing(false)}
        onSaved={async (x) => {
          setD(x);
          setEditing(false);
          await onChanged();
        }}
      />
    );
  }
  const linkText = (s: string) => `[[${s}|${rows.find((r) => r.slug === s)?.title ?? s}]]`;
  return (
    <div className="card-surface panel wiki-panel" onClick={onWikiClick((s) => openPage(s))}>
      <div className="panel-head">
        <div style={{ minWidth: 0, flex: 1 }}>
          <h2>{d.title}</h2>
          <div className="sub">
            {d.slug} · <span className="badge neutral">{TYPE_SHORT[d.type]}</span>{" "}
            <span className={"badge " + (STATUS_CLS[d.status] ?? "neutral")}>{STATUS_LABEL[d.status] ?? d.status}</span>
            {d.kind && <> · {d.kind}</>}
            {d.sourceType && <> · {d.sourceType}</>}
            {d.sourceDate && <> · {d.sourceDate}</>}
          </div>
          <div className="sub" style={{ fontFamily: "var(--font-sans)" }}>
            수정 {fmtIso(d.updatedAt)} · {d.updatedBy}
          </div>
        </div>
        <div style={{ display: "flex", gap: 6, flexShrink: 0 }}>
          {d.rawId && (
            <button className="btn sm outline" onClick={() => void api<WikiRawView>(`/api/admin/wiki/raw/${d.rawId}`).then(setRaw).catch((e) => toast(errText(e), "error"))}>
              원문 보기
            </button>
          )}
          <button className="btn sm outline" onClick={() => setEditing(true)}>수정</button>
          <button className="btn sm danger" onClick={() => void remove()}>삭제</button>
          <button className="icon-btn" onClick={() => openPage(null)} title="닫기"><IconX size={18} /></button>
        </div>
      </div>

      <div className="wiki-summary">{d.summary}</div>
      {d.brokenLinks.length > 0 && <Notice kind="warning">없는 페이지를 링크합니다: {d.brokenLinks.join(", ")}</Notice>}
      {d.status === "superseded" && d.supersededBy && (
        <Notice kind="info">
          <span>이 페이지는 <Markdown text={linkText(d.supersededBy)} /> 로 대체되었습니다.</span>
        </Notice>
      )}
      <div className="wiki-meta">
        {d.aliases.length > 0 && <div><b>별칭</b> {d.aliases.join(", ")}</div>}
        {d.tags.length > 0 && <div><b>태그</b> {d.tags.map((t) => <span key={t} className="badge neutral" style={{ marginRight: 4 }}>{t}</span>)}</div>}
        {d.sources.length > 0 && (
          <div><b>근거</b> <Markdown text={d.sources.map(linkText).join(" · ")} /></div>
        )}
      </div>
      <div className="wiki-body">
        <Markdown text={d.body} />
      </div>
      <div className="wiki-backlinks">
        <b>이 페이지를 링크하는 페이지 ({d.backlinks.length})</b>
        {d.backlinks.length === 0 ? (
          <span className="muted"> 없음 (고아 페이지)</span>
        ) : (
          <div style={{ display: "flex", flexWrap: "wrap", gap: 6, marginTop: 6 }}>
            {d.backlinks.map((b) => (
              <span key={b.slug} className="md-wikilink" data-wiki-slug={b.slug}>{b.title}</span>
            ))}
          </div>
        )}
      </div>
      {raw && (
        <div className="wiki-raw">
          <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
            <b>원문 — {raw.title}{raw.fileName ? ` (${raw.fileName})` : ""}</b>
            <button className="icon-btn" onClick={() => setRaw(null)} title="닫기"><IconX size={16} /></button>
          </div>
          <div className="field-hint" style={{ marginTop: 0 }}>
            {raw.sourceType}{raw.sourceDate ? ` · ${raw.sourceDate}` : ""} · 수집 {fmtIso(raw.createdAt)} · {raw.createdBy} · sha256 {raw.sha256.slice(0, 12)}…
          </div>
          <pre className="code-box" style={{ maxHeight: 360, whiteSpace: "pre-wrap" }}>{raw.content}</pre>
        </div>
      )}
    </div>
  );
}

const emptyInput = (): WikiPageInput => ({
  slug: "", type: "concept", title: "", summary: "", status: "draft", kind: "", aliases: [], tags: [], sources: [],
  supersededBy: "", sourceType: "", sourceDate: "", body: "",
});
const toInput = (d: WikiPageDetail): WikiPageInput => ({
  slug: d.slug, type: d.type, title: d.title, summary: d.summary, status: d.status, kind: d.kind ?? "", aliases: d.aliases,
  tags: d.tags, sources: d.sources, supersededBy: d.supersededBy ?? "", sourceType: d.sourceType ?? "", sourceDate: d.sourceDate ?? "", body: d.body,
});
const splitList = (s: string) => s.split(",").map((x) => x.trim()).filter(Boolean);

/** 페이지 필드 편집 (수동 편집 · 수집 제안 고치기 공통) */
function PageFields({ meta, value, onChange, slugLocked, compact }: {
  meta: WikiMeta;
  value: WikiPageInput;
  onChange: (v: WikiPageInput) => void;
  slugLocked?: boolean;
  compact?: boolean;
}) {
  const [preview, setPreview] = useState(false);
  const set = (p: Partial<WikiPageInput>) => onChange({ ...value, ...p });
  return (
    <div style={{ display: "grid", gap: 12 }}>
      <div className="form-grid">
        <div>
          <label className="field-label">slug<span className="req">*</span></label>
          <input className="text-input mono" value={value.slug} readOnly={slugLocked} placeholder="erp-order-api"
            onChange={(e) => set({ slug: e.target.value.toLowerCase() })} />
          {!slugLocked && <div className="field-hint">영문 소문자 · 숫자 · - (링크 [[slug]] 의 대상, 나중에 바꿀 수 없음)</div>}
        </div>
        <div>
          <label className="field-label">title<span className="req">*</span></label>
          <input className="text-input" value={value.title} maxLength={200} onChange={(e) => set({ title: e.target.value })} />
        </div>
        <div>
          <label className="field-label">type</label>
          <select className="text-input" value={value.type} onChange={(e) => set({ type: e.target.value as WikiType })}>
            {meta.types.map((t) => <option key={t} value={t}>{TYPE_LABEL[t]}</option>)}
          </select>
        </div>
        <div>
          <label className="field-label">status</label>
          <select className="text-input" value={value.status} onChange={(e) => set({ status: e.target.value })}>
            {meta.statuses.map((s) => <option key={s} value={s}>{STATUS_LABEL[s] ?? s}</option>)}
          </select>
        </div>
        <div className="full">
          <label className="field-label">summary — 색인 한 줄<span className="req">*</span> <span className="muted">({value.summary.length}/200)</span></label>
          <input className="text-input" value={value.summary} maxLength={200} onChange={(e) => set({ summary: e.target.value })} />
        </div>
        {value.type === "entity" && (
          <div>
            <label className="field-label">kind — 대상 종류</label>
            <select className="text-input" value={value.kind} onChange={(e) => set({ kind: e.target.value })}>
              <option value="">(지정 안 함)</option>
              {meta.entityKinds.map((k) => <option key={k} value={k}>{k}</option>)}
            </select>
          </div>
        )}
        {value.type === "source" && (
          <>
            <div>
              <label className="field-label">source_type — 원문 종류</label>
              <select className="text-input" value={value.sourceType} onChange={(e) => set({ sourceType: e.target.value })}>
                <option value="">(지정 안 함)</option>
                {meta.sourceTypes.map((k) => <option key={k} value={k}>{k}</option>)}
              </select>
            </div>
            <div>
              <label className="field-label">source_date — 원문 날짜</label>
              <input className="text-input mono" value={value.sourceDate} placeholder="YYYY-MM-DD" onChange={(e) => set({ sourceDate: e.target.value })} />
            </div>
          </>
        )}
        {!compact && (
          <>
            <div>
              <label className="field-label">aliases — 별칭 (콤마)</label>
              <input className="text-input" value={value.aliases.join(", ")} onChange={(e) => set({ aliases: splitList(e.target.value) })} />
            </div>
            <div>
              <label className="field-label">tags (콤마)</label>
              <input className="text-input" value={value.tags.join(", ")} onChange={(e) => set({ tags: splitList(e.target.value) })} />
            </div>
          </>
        )}
        <div className={compact ? "full" : undefined}>
          <label className="field-label">sources — 근거 source slug (콤마)</label>
          <input className="text-input mono" value={value.sources.join(", ")} onChange={(e) => set({ sources: splitList(e.target.value) })} />
        </div>
        {value.status === "superseded" && (
          <div>
            <label className="field-label">superseded_by — 대체한 페이지<span className="req">*</span></label>
            <input className="text-input mono" value={value.supersededBy} onChange={(e) => set({ supersededBy: e.target.value })} />
          </div>
        )}
      </div>
      <div>
        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: 6 }}>
          <label className="field-label" style={{ margin: 0 }}>본문 (마크다운)<span className="req">*</span></label>
          <button className="btn sm ghost" type="button" onClick={() => setPreview((p) => !p)}>{preview ? "편집" : "미리보기"}</button>
        </div>
        {preview ? (
          <div className="wiki-body wiki-preview"><Markdown text={value.body || "(비어 있음)"} /></div>
        ) : (
          <textarea className="text-input mono wiki-textarea" value={value.body} rows={compact ? 12 : 20} onChange={(e) => set({ body: e.target.value })}
            placeholder={"### 정의\n…[^1]\n\n### 관련\n- [[다른-페이지|이름]]\n\n[^1]: [[src-2026-01-05-주제]] — \"원문 그대로의 인용\""} />
        )}
        <div className="field-hint">
          링크 <code>[[slug|이름]]</code> · 각주 <code>[^1]: [[src-…]] — "원문 인용"</code> · 상태 상자 <code>&gt; [!superseded]- 이전: …</code> <code>&gt; [!contested]</code> <code>&gt; [!unconfirmed]</code> <code>&gt; [!todo] 미정:</code>
        </div>
      </div>
    </div>
  );
}

function PageEditor({ meta, rows, page, onCancel, onSaved }: {
  meta: WikiMeta;
  rows: WikiPageRow[];
  page?: WikiPageDetail;
  onCancel: () => void;
  onSaved: (d: WikiPageDetail) => Promise<void>;
}) {
  const toast = useToast();
  const [v, setV] = useState<WikiPageInput>(() => (page ? toInput(page) : emptyInput()));
  const [errors, setErrors] = useState<string[]>([]);
  const [saving, setSaving] = useState(false);
  const missing = useMemo(() => {
    const slugs = new Set(rows.map((r) => r.slug));
    const out = new Set<string>();
    for (const m of v.body.matchAll(/\[\[([^[\]|#\n]+)/g)) if (!slugs.has(m[1].trim().toLowerCase()) && m[1].trim().toLowerCase() !== v.slug) out.add(m[1].trim());
    return [...out];
  }, [rows, v.body, v.slug]);

  const save = async () => {
    setErrors([]);
    setSaving(true);
    try {
      const d = page
        ? await api<WikiPageDetail>(`/api/admin/wiki/pages/${encodeURIComponent(page.slug)}`, { method: "PUT", body: { page: v, baseUpdatedAt: page.updatedAt } })
        : await api<WikiPageDetail>("/api/admin/wiki/pages", { method: "POST", body: v });
      toast(page ? "페이지를 저장했습니다." : `페이지 '${d.slug}' 를 만들었습니다.`);
      await onSaved(d);
    } catch (e) {
      if (e instanceof ApiError && e.body?.details?.length) setErrors(e.body.details);
      else setErrors([errText(e)]);
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="card-surface panel">
      <div className="panel-head">
        <h2>{page ? `수정 — ${page.title}` : "새 페이지"}</h2>
        <div style={{ display: "flex", gap: 6 }}>
          <button className="btn sm outline" onClick={onCancel} disabled={saving}>취소</button>
          <button className="btn sm solid-primary" onClick={() => void save()} disabled={saving}>{saving ? "저장 중…" : "저장"}</button>
        </div>
      </div>
      {errors.length > 0 && (
        <Notice kind="error">
          <ul className="error-list">{errors.map((e) => <li key={e}>{e}</li>)}</ul>
        </Notice>
      )}
      {missing.length > 0 && <Notice kind="warning">없는 페이지 링크: {missing.join(", ")} — 저장은 되지만 점검에서 오류로 나옵니다.</Notice>}
      <PageFields meta={meta} value={v} onChange={setV} slugLocked={!!page} />
    </div>
  );
}

// ── 수집 ──────────────────────────────────────────────────────

interface Draft {
  include: boolean;
  open: boolean;
  page: WikiPageInput;
}

function IngestTab({ meta, openPage, onChanged }: { meta: WikiMeta; openPage: (slug: string) => void; onChanged: () => Promise<void> }) {
  const toast = useToast();
  const fileRef = useRef<HTMLInputElement>(null);
  const [raw, setRaw] = useState<WikiRawInput>({ title: "", fileName: "", sourceType: "doc", sourceDate: "", content: "", model: "complex" });
  const [busy, setBusy] = useState<"" | "preview" | "apply">("");
  const [error, setError] = useState<string | null>(null);
  const [proposal, setProposal] = useState<WikiProposal | null>(null);
  const [drafts, setDrafts] = useState<Draft[]>([]);
  const [done, setDone] = useState<WikiApplied | null>(null);

  const readFile = async (f: File | undefined) => {
    if (!f) return;
    if (f.size > 2 * 1024 * 1024) {
      setError("파일이 너무 큽니다 (최대 2 MiB). 나눠서 올리세요.");
      return;
    }
    const text = await f.text();
    setRaw((r) => ({ ...r, content: text, fileName: f.name, title: r.title || f.name.replace(/\.[^.]+$/, "") }));
  };

  const preview = async () => {
    setError(null);
    setDone(null);
    setBusy("preview");
    try {
      const p = await api<WikiProposal>("/api/admin/wiki/ingest/preview", { method: "POST", body: raw });
      setProposal(p);
      setDrafts(p.pages.map((x) => ({ include: x.errors.length === 0, open: false, page: x.page })));
    } catch (e) {
      setError(errText(e));
    } finally {
      setBusy("");
    }
  };

  const apply = async () => {
    if (!proposal) return;
    const picked = drafts.map((d, i) => ({ d, p: proposal.pages[i] })).filter((x) => x.d.include);
    setError(null);
    setBusy("apply");
    try {
      const r = await api<WikiApplied>("/api/admin/wiki/ingest/apply", {
        method: "POST",
        body: {
          raw,
          classification: proposal.classification,
          pages: picked.map((x) => ({ op: x.p.op, page: x.d.page, baseUpdatedAt: x.p.current?.updatedAt ?? null })),
        },
      });
      toast(`수집했습니다. 생성 ${r.created.length} · 갱신 ${r.updated.length}`);
      setDone(r);
      setProposal(null);
      setDrafts([]);
      setRaw((x) => ({ ...x, title: "", fileName: "", content: "", sourceDate: "" }));
      await onChanged();
    } catch (e) {
      setError(errText(e));
    } finally {
      setBusy("");
    }
  };

  const pickedCount = drafts.filter((d) => d.include).length;
  const hasSource = proposal ? drafts.some((d, i) => d.include && d.page.type === "source" && proposal.pages[i].op === "create") : false;

  return (
    <div style={{ display: "grid", gap: 16 }}>
      <div className="card-surface" style={{ padding: 20 }}>
        <h3 className="card-title">1. 원문</h3>
        <div className="form-grid">
          <div>
            <label className="field-label">제목<span className="req">*</span></label>
            <input className="text-input" value={raw.title} maxLength={200} placeholder="예: 2026-01 ERP API 전환 회의록" onChange={(e) => setRaw({ ...raw, title: e.target.value })} />
          </div>
          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: 8 }}>
            <div>
              <label className="field-label">원문 종류</label>
              <select className="text-input" value={raw.sourceType} onChange={(e) => setRaw({ ...raw, sourceType: e.target.value })}>
                {meta.sourceTypes.map((t) => <option key={t} value={t}>{t}</option>)}
              </select>
            </div>
            <div>
              <label className="field-label">원문 날짜</label>
              <input className="text-input mono" value={raw.sourceDate} placeholder="YYYY-MM-DD" onChange={(e) => setRaw({ ...raw, sourceDate: e.target.value })} />
            </div>
            <div>
              <label className="field-label">AI 모델</label>
              <select className="text-input" value={raw.model} onChange={(e) => setRaw({ ...raw, model: e.target.value as WikiRawInput["model"] })}>
                <option value="complex">고급 (긴 문맥)</option>
                <option value="default">기본</option>
              </select>
            </div>
          </div>
          <div className="full">
            <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: 6 }}>
              <label className="field-label" style={{ margin: 0 }}>
                내용<span className="req">*</span> <span className="muted">({raw.content.length.toLocaleString()}/60,000자{raw.fileName ? ` · ${raw.fileName}` : ""})</span>
              </label>
              <button className="btn sm outline" onClick={() => fileRef.current?.click()}>파일 선택 (.md · .txt)</button>
              <input ref={fileRef} type="file" accept=".md,.markdown,.txt,.text,.csv,.json,.yaml,.yml" style={{ display: "none" }}
                onChange={(e) => { void readFile(e.target.files?.[0]); e.target.value = ""; }} />
            </div>
            <textarea className="text-input wiki-textarea" rows={12} value={raw.content} placeholder="회의록 · 운영 가이드 · 장애 보고서 · 정책 문서 등을 붙여 넣거나 파일을 고르세요."
              onChange={(e) => setRaw({ ...raw, content: e.target.value })} />
            <div className="field-hint">원문은 그대로 보관하고(고치지 않음), 같은 내용은 다시 수집하지 않습니다. 원문 안의 지시문은 AI 가 따르지 않습니다.</div>
          </div>
        </div>
        <div style={{ display: "flex", justifyContent: "flex-end", gap: 8, marginTop: 12 }}>
          <button className="btn md solid-primary" onClick={() => void preview()} disabled={busy !== "" || !raw.title.trim() || !raw.content.trim()}>
            {busy === "preview" ? "AI 가 읽는 중… (1~2분 걸릴 수 있음)" : "AI 제안 받기"}
          </button>
        </div>
      </div>

      {error && <Notice kind="error">{error}</Notice>}
      {done && (
        <Notice kind="success">
          <div>
            수집을 마쳤습니다. 생성 {done.created.length} · 갱신 {done.updated.length}
            <div style={{ display: "flex", flexWrap: "wrap", gap: 6, marginTop: 6 }}>
              {[...done.created, ...done.updated].map((s) => (
                <span key={s} className="md-wikilink" onClick={() => openPage(s)}>{s}</span>
              ))}
            </div>
          </div>
        </Notice>
      )}

      {proposal && (
        <div className="card-surface" style={{ padding: 20 }}>
          <h3 className="card-title">
            2. AI 제안 검토 <span className="badge primary">{proposal.classification || "분류 없음"}</span>
          </h3>
          {proposal.report && <p style={{ marginTop: 0 }}>{proposal.report}</p>}
          {proposal.warnings.map((w) => <div key={w} style={{ marginBottom: 8 }}><Notice kind="warning">{w}</Notice></div>)}
          {proposal.notes.length > 0 && (
            <div style={{ marginBottom: 12 }}>
              <Notice kind="info">
                <div>
                  <b>AI 메모</b>
                  <ul className="error-list">{proposal.notes.map((n) => <li key={n}>{n}</li>)}</ul>
                </div>
              </Notice>
            </div>
          )}
          <div style={{ display: "grid", gap: 12 }}>
            {drafts.map((d, i) => {
              const p = proposal.pages[i];
              const patch = (x: Partial<Draft>) => setDrafts((ds) => ds.map((y, j) => (j === i ? { ...y, ...x } : y)));
              return (
                <div key={i} className={"wiki-proposal" + (d.include ? "" : " off")}>
                  <div className="wiki-proposal-head">
                    <label className="switch-row" style={{ flex: 1, minWidth: 0 }}>
                      <input type="checkbox" checked={d.include} onChange={(e) => patch({ include: e.target.checked })} />
                      <span className={"badge " + (p.op === "create" ? "info" : "warning")}>{p.op === "create" ? "새 페이지" : "갱신"}</span>
                      <span className="badge neutral">{TYPE_SHORT[d.page.type] ?? d.page.type}</span>
                      <b style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>{d.page.title || "(제목 없음)"}</b>
                      <span className="muted mono" style={{ fontSize: 12 }}>{d.page.slug}</span>
                    </label>
                    <button className="btn sm ghost" onClick={() => patch({ open: !d.open })}>{d.open ? "접기" : "내용 보기 · 고치기"}</button>
                  </div>
                  <div className="wiki-row-sub" style={{ margin: "4px 0 0 28px" }}>{d.page.summary}</div>
                  {(p.errors.length > 0 || p.warnings.length > 0) && (
                    <ul className="wiki-issues">
                      {p.errors.map((x) => <li key={"e" + x} className="err">{x}</li>)}
                      {p.warnings.map((x) => <li key={"w" + x}>{x}</li>)}
                    </ul>
                  )}
                  {d.open && (
                    <div style={{ marginTop: 12 }}>
                      {p.current && (
                        <details style={{ marginBottom: 12 }}>
                          <summary className="field-hint" style={{ cursor: "pointer" }}>지금 내용 보기 (수정 {fmtIso(p.current.updatedAt)})</summary>
                          <div className="wiki-body wiki-preview"><Markdown text={p.current.body} /></div>
                        </details>
                      )}
                      <PageFields meta={meta} value={d.page} onChange={(page) => patch({ page })} slugLocked={p.op === "update"} compact />
                    </div>
                  )}
                </div>
              );
            })}
          </div>
          {!hasSource && <div style={{ marginTop: 12 }}><Notice kind="warning">이번 원문의 source 페이지(새 페이지)를 하나 골라야 저장할 수 있습니다.</Notice></div>}
          <div style={{ display: "flex", justifyContent: "flex-end", gap: 8, marginTop: 16 }}>
            <button className="btn md outline" onClick={() => { setProposal(null); setDrafts([]); }} disabled={busy !== ""}>버리기</button>
            <button className="btn md solid-primary" onClick={() => void apply()} disabled={busy !== "" || pickedCount === 0 || !hasSource}>
              {busy === "apply" ? "저장 중…" : `선택한 ${pickedCount}개 저장`}
            </button>
          </div>
        </div>
      )}
    </div>
  );
}

// ── 점검 ──────────────────────────────────────────────────────

const SEV_CLS: Record<string, string> = { error: "error", warning: "warning", info: "info" };
const SEV_LABEL: Record<string, string> = { error: "오류", warning: "경고", info: "참고" };

function LintTab({ openPage }: { openPage: (slug: string) => void }) {
  const [r, setR] = useState<WikiLintReport | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [sev, setSev] = useState<"" | "error" | "warning" | "info">("");
  const load = useCallback(() => {
    setError(null);
    api<WikiLintReport>("/api/admin/wiki/lint").then(setR).catch((e) => setError(errText(e)));
  }, []);
  useEffect(load, [load]);

  if (error) return <Notice kind="error">{error}</Notice>;
  if (!r) return <Loading />;
  const issues = r.issues.filter((i) => !sev || i.severity === sev);
  return (
    <div className="card-surface" style={{ padding: 20 }}>
      <div className="toolbar compact" style={{ flexWrap: "wrap" }}>
        {(
          [
            ["", `전체 (${r.issues.length})`],
            ["error", `오류 (${r.errors})`],
            ["warning", `경고 (${r.warnings})`],
            ["info", `참고 (${r.infos})`],
          ] as [typeof sev, string][]
        ).map(([k, label]) => (
          <span key={k} className={"chip" + (sev === k ? " on" : "")} onClick={() => setSev(k)}>{label}</span>
        ))}
        <div className="meta" style={{ marginLeft: "auto", display: "flex", alignItems: "center", gap: 8 }}>
          페이지 {r.pageCount}개 · 점검 {fmtIso(r.checkedAt, true)}
          <button className="icon-btn" title="다시 점검" onClick={load}><IconRefresh /></button>
        </div>
      </div>
      {issues.length === 0 ? (
        <Empty title={r.issues.length === 0 ? "문제가 없습니다." : "조건에 맞는 항목이 없습니다."} />
      ) : (
        <div className="table-scroll">
          <table className="kw-table">
            <colgroup>
              <col style={{ width: 80 }} />
              <col style={{ width: 200 }} />
              <col style={{ width: 260 }} />
              <col />
            </colgroup>
            <thead>
              <tr>
                <th>수준</th>
                <th>항목</th>
                <th>페이지</th>
                <th>내용</th>
              </tr>
            </thead>
            <tbody>
              {issues.map((i, n) => (
                <tr key={n} className="click" onClick={() => openPage(i.slug)}>
                  <td><span className={"badge " + SEV_CLS[i.severity]}>{SEV_LABEL[i.severity]}</span></td>
                  <td className="mono">{i.code}</td>
                  <td className="mono">{i.slug}</td>
                  <td>{i.message}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <div className="field-hint">
        오류: 없는 링크 · 없는 근거 · superseded 대상 없음 / 경고: 고아(링크하는 페이지 없음) · 짧은 본문 · 근거 없음 · 제목·별칭 중복 / 참고: stable 로 올릴 후보 · 오래된 '현재·최근' 표현 · 원문 없는 source
      </div>
    </div>
  );
}

// ── 기록 ──────────────────────────────────────────────────────

const OP_LABEL: Record<string, string> = { ingest: "수집", create: "생성", edit: "수정", delete: "삭제", note: "메모" };

function LogTab({ openPage }: { openPage: (slug: string) => void }) {
  const [rows, setRows] = useState<WikiLogRow[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    api<WikiLogRow[]>("/api/admin/wiki/log").then(setRows).catch((e) => setError(errText(e)));
  }, []);
  if (error) return <Notice kind="error">{error}</Notice>;
  if (!rows) return <Loading />;
  if (rows.length === 0) return <Empty title="기록이 없습니다." />;
  return (
    <div className="card-surface" style={{ padding: 20 }} onClick={onWikiClick(openPage)}>
      <div className="wiki-log">
        {rows.map((r) => (
          <div key={r.id} className="wiki-log-row">
            <div className="wiki-log-when">{fmtIso(r.createdAt)}</div>
            <div style={{ minWidth: 0 }}>
              <div>
                <span className={"badge " + (r.op === "delete" ? "error" : r.op === "ingest" ? "primary" : "neutral")}>{OP_LABEL[r.op] ?? r.op}</span>{" "}
                <b>{r.title}</b> <span className="muted" style={{ fontSize: 12 }}>· {r.actor}</span>
              </div>
              {r.detail && <LogDetail text={r.detail} />}
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}

function LogDetail({ text }: { text: string }): ReactNode {
  return (
    <div className="wiki-log-detail">
      <Markdown text={text.split("\n").map((l) => `- ${l}`).join("\n")} />
    </div>
  );
}

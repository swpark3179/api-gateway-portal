import { useCallback, useEffect, useMemo, useState } from "react";
import { useSearchParams } from "react-router";
import { useAuth } from "../auth/AuthContext";
import AiAnswer from "../components/ai/AiAnswer";
import { AI_ASK_EVENT } from "../components/AiAssistant";
import { IconX } from "../components/Icons";
import { SearchBox } from "../components/ListParts";
import { Empty, Loading, Notice } from "../components/StateBlock";
import { useToast } from "../components/Toast";
import { fmtIso } from "../lib/format";
import { api, ApiError } from "../lib/http";
import type { FaqDetail, FaqList } from "../lib/types";

/**
 * AI FAQ — 사용자가 'FAQ 로 등록' 한 AI 대화. 로그인한 모두가 본다. 질문자 정보는 등록할 때 가렸다.
 * 제목 · 분류 수정과 삭제는 설정 관리자만 (서버가 막는다).
 */
export default function FaqScreen() {
  const { me } = useAuth();
  const toast = useToast();
  const [params, setParams] = useSearchParams();
  const selectedId = Number(params.get("id")) || null;
  const [list, setList] = useState<FaqList | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [q, setQ] = useState("");
  const [category, setCategory] = useState("");

  const reload = useCallback(async () => {
    try {
      setList(await api<FaqList>("/api/faq"));
      setError(null);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : String(e));
    }
  }, []);

  useEffect(() => {
    void reload();
  }, [reload]);

  const rows = useMemo(() => {
    const t = q.trim().toLowerCase();
    return (list?.items ?? []).filter(
      (r) => (!category || r.category === category) && (!t || r.title.toLowerCase().includes(t) || r.preview.toLowerCase().includes(t)),
    );
  }, [list, q, category]);
  const counts = useMemo(() => {
    const c: Record<string, number> = {};
    for (const r of list?.items ?? []) c[r.category] = (c[r.category] ?? 0) + 1;
    return c;
  }, [list]);

  const select = (id: number | null) => setParams(id ? { id: String(id) } : {}, { replace: true });

  return (
    <div className="main-inner wide">
      <div className="page-header" style={{ marginBottom: 16 }}>
        <div>
          <h1 className="page-title">AI FAQ</h1>
          <p className="page-sub">
            사용자들이 도움이 됐다고 등록한 AI 대화입니다. 질문자 정보는 가려져 있습니다. 같은 질문은 'AI 에게 다시 묻기' 로 지금 상태 기준의 답을 받을 수 있습니다.
          </p>
        </div>
      </div>

      {error && <Notice kind="error">{error}</Notice>}

      <div className="toolbar" style={{ flexWrap: "wrap" }}>
        <SearchBox value={q} onChange={setQ} placeholder="제목 · 질문 검색" />
        <span className={"chip" + (category === "" ? " on" : "")} onClick={() => setCategory("")}>
          전체 ({list?.items.length ?? 0})
        </span>
        {(list?.categories ?? []).map((c) => (
          <span key={c} className={"chip" + (category === c ? " on" : "")} onClick={() => setCategory(category === c ? "" : c)}>
            {c} ({counts[c] ?? 0})
          </span>
        ))}
      </div>

      <div className={selectedId ? "split faq" : ""}>
        <div className="faq-list">
          {!list && !error && <Loading />}
          {list && rows.length === 0 && (
            <div className="card-surface">
              <Empty
                title={list.items.length === 0 ? "아직 등록된 FAQ 가 없습니다." : "조건에 맞는 FAQ 가 없습니다."}
                message={list.items.length === 0 ? "AI 답변 아래의 'FAQ 로 등록' 을 누르면 여기에 모입니다." : undefined}
              />
            </div>
          )}
          {rows.map((r) => (
            <button key={r.id} className={"faq-card card-surface" + (r.id === selectedId ? " sel" : "")} onClick={() => select(r.id)}>
              <span className="faq-card-top">
                <span className="badge primary">{r.category}</span>
                <span className="muted" style={{ fontSize: 12 }}>{fmtIso(r.createdAt)}</span>
              </span>
              <b>{r.title}</b>
              {r.preview && r.preview !== r.title && <span className="faq-card-q">{r.preview}</span>}
            </button>
          ))}
        </div>

        {selectedId && (
          <FaqPanel
            key={selectedId}
            id={selectedId}
            admin={!!me?.admin}
            categories={list?.categories ?? []}
            onClose={() => select(null)}
            onChanged={() => void reload()}
            onDeleted={() => {
              toast("FAQ 를 삭제했습니다.");
              select(null);
              void reload();
            }}
          />
        )}
      </div>
    </div>
  );
}

function FaqPanel({ id, admin, categories, onClose, onChanged, onDeleted }: {
  id: number;
  admin: boolean;
  categories: string[];
  onClose: () => void;
  onChanged: () => void;
  onDeleted: () => void;
}) {
  const toast = useToast();
  const [d, setD] = useState<FaqDetail | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [editing, setEditing] = useState(false);
  const [title, setTitle] = useState("");
  const [category, setCategory] = useState("");

  useEffect(() => {
    api<FaqDetail>(`/api/faq/${id}`)
      .then((x) => {
        setD(x);
        setTitle(x.title);
        setCategory(x.category);
      })
      .catch((e) => setError(e instanceof ApiError ? e.message : String(e)));
  }, [id]);

  const save = async () => {
    try {
      const x = await api<FaqDetail>(`/api/faq/${id}`, { method: "PUT", body: { title, category } });
      setD(x);
      setEditing(false);
      toast("FAQ 를 고쳤습니다.");
      onChanged();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : String(e), "error");
    }
  };
  const remove = async () => {
    if (!d || !window.confirm(`FAQ '${d.title}' 를 삭제할까요?`)) return;
    try {
      await api<void>(`/api/faq/${id}`, { method: "DELETE" });
      onDeleted();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : String(e), "error");
    }
  };

  if (error) {
    return (
      <div className="card-surface panel">
        <Notice kind="error">{error}</Notice>
      </div>
    );
  }
  if (!d) {
    return (
      <div className="card-surface panel">
        <Loading />
      </div>
    );
  }
  const question = [...d.turns].reverse().find((t) => t.role === "user")?.content ?? "";
  return (
    <div className="card-surface panel faq-panel">
      <div className="panel-head">
        <div style={{ minWidth: 0, flex: 1 }}>
          {editing ? (
            <div style={{ display: "grid", gap: 8 }}>
              <input className="text-input" value={title} onChange={(e) => setTitle(e.target.value)} maxLength={200} aria-label="제목" />
              <select className="text-input" style={{ width: 160, height: 32, fontSize: 13 }} value={category} onChange={(e) => setCategory(e.target.value)} aria-label="분류">
                {categories.map((c) => (
                  <option key={c} value={c}>{c}</option>
                ))}
              </select>
            </div>
          ) : (
            <>
              <h2>{d.title}</h2>
              <div className="sub" style={{ fontFamily: "var(--font-sans)" }}>
                <span className="badge primary">{d.category}</span> 등록 {fmtIso(d.createdAt)}
                {d.updatedAt !== d.createdAt && ` · 수정 ${fmtIso(d.updatedAt)}`}
                {d.model && ` · ${d.model}`}
              </div>
            </>
          )}
        </div>
        <div style={{ display: "flex", gap: 6, alignItems: "center", flexShrink: 0 }}>
          {admin && !editing && (
            <>
              <button className="btn sm outline" onClick={() => setEditing(true)}>수정</button>
              <button className="btn sm danger" onClick={() => void remove()}>삭제</button>
            </>
          )}
          {admin && editing && (
            <>
              <button className="btn sm outline" onClick={() => setEditing(false)}>취소</button>
              <button className="btn sm solid-primary" onClick={() => void save()} disabled={!title.trim()}>저장</button>
            </>
          )}
          <button className="icon-btn" onClick={onClose} title="닫기">
            <IconX size={18} />
          </button>
        </div>
      </div>

      <div className="faq-conv">
        {d.turns.map((t, i) => (
          <div key={i} className={`ai-msg ${t.role}`}>
            {t.role === "user" ? (
              <div className="ai-bubble">{t.content}</div>
            ) : (
              <div className="ai-bubble">
                <AiAnswer text={t.content} />
              </div>
            )}
          </div>
        ))}
      </div>
      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: 8 }}>
        <span className="field-hint" style={{ marginTop: 0 }}>등록할 때의 답변입니다. 지금 설정은 달라졌을 수 있습니다.</span>
        <button className="btn sm outline" onClick={() => window.dispatchEvent(new CustomEvent(AI_ASK_EVENT, { detail: question }))}>
          AI 에게 다시 묻기
        </button>
      </div>
    </div>
  );
}

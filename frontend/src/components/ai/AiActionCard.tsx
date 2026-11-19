import { useCallback, useEffect, useMemo, useState } from "react";
import { Link } from "react-router";
import { pretty } from "../../lib/consumerForm";
import { api, ApiError } from "../../lib/http";
import type { AiAction, AiActionApplied, AiActionPreview, AiLookup } from "../../lib/types";
import JsonDiffEditor from "../JsonDiffEditor";
import { useToast } from "../Toast";

const KIND: Record<string, string> = { consumer: "Consumer", route: "Route", service: "Service", upstream: "Upstream" };
const envLabel = (e?: string) => (e === "prod" ? "운영" : "개발");

export function parseAction(body: string): AiAction | null {
  try {
    const v = JSON.parse(body) as AiAction;
    return v && typeof v === "object" && typeof v.action === "string" ? v : null;
  } catch {
    return null;
  }
}

/** 조회 요청 — 포털이 권한을 확인한 결과(lookup)를 작은 칩으로 */
export function LookupChip({ action, lookup }: { action: AiAction; lookup?: AiLookup }) {
  const what = `${envLabel(action.env)} ${KIND[action.kind] ?? action.kind} '${action.id ?? ""}'`;
  const state = !lookup ? "wait" : lookup.status;
  const text = { wait: "조회 중", ok: "조회함", denied: "권한 없음", missing: "없음", error: "조회 실패" }[state];
  return (
    <div className={`ai-lookup ${state}`} title={lookup?.message}>
      <span className="dot" aria-hidden />
      <span>조회 · {what}</span>
      <b>{text}</b>
      {lookup && lookup.status !== "ok" && <span className="msg">{lookup.message}</span>}
    </div>
  );
}

/** FAQ 처럼 다시 실행하지 않는 곳에서 보이는 제안 요약 */
export function StaticActionCard({ action }: { action: AiAction }) {
  const what = `${envLabel(action.env)} ${KIND[action.kind] ?? action.kind}${action.id ? ` '${action.id}'` : ""}`;
  return (
    <div className="ai-action static">
      <div className="ai-action-head">
        <span className="tag">{action.action === "create" ? "등록 제안" : action.action === "update" ? "수정 제안" : "조회"}</span>
        <b>{what}</b>
      </div>
      {action.summary && <div className="ai-action-sum">{action.summary}</div>}
      <div className="field-hint" style={{ marginTop: 4 }}>FAQ 에서는 실행하지 않습니다. 필요하면 AI 에게 다시 물어 제안을 받으세요.</div>
    </div>
  );
}

/**
 * AI 의 수정 · 등록 제안 카드.
 *  1) 미리보기(권한 확인 ①) — 권한이 없으면 필요한 권한을 안내한다
 *  2) 바뀌는 항목 · 변경 내용(diff) 을 보고 '저장' (운영은 한 번 더 확인)
 *  3) 서버가 권한을 다시 확인(②)하고 최신 원본에 적용해 저장한다
 */
export default function AiActionCard({ body }: { body: string }) {
  // 부모가 다시 그려질 때마다 새 객체가 되지 않게 본문 문자열 기준으로 한 번만 읽는다
  const action = useMemo(() => parseAction(body) as AiAction, [body]);
  const toast = useToast();
  const [preview, setPreview] = useState<AiActionPreview | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [errorList, setErrorList] = useState<string[]>([]);
  const [conflict, setConflict] = useState(false);
  const [showDiff, setShowDiff] = useState(false);
  const [saving, setSaving] = useState(false);
  const [done, setDone] = useState<AiActionApplied | null>(null);

  const load = useCallback(async () => {
    setError(null);
    setErrorList([]);
    setConflict(false);
    try {
      setPreview(await api<AiActionPreview>("/api/ai/actions/preview", { method: "POST", body: action }));
    } catch (e) {
      setPreview(null);
      setError(e instanceof ApiError ? e.message : String(e));
    }
  }, [action]);

  useEffect(() => {
    void load();
  }, [load]);

  const what = `${envLabel(action.env)} ${KIND[action.kind] ?? action.kind}${action.id ? ` '${action.id}'` : " (신규)"}`;
  const title = `${what} ${action.action === "create" ? "등록" : "수정"} 제안`;

  const save = async () => {
    if (!preview) return;
    if (preview.prod && !window.confirm(`운영 서버에 저장합니다.\n\n${title}\n${action.summary ?? ""}\n\n운영 환경에 바로 반영됩니다. 계속할까요?`)) return;
    setSaving(true);
    setError(null);
    setErrorList([]);
    try {
      const r = await api<AiActionApplied>("/api/ai/actions/apply", {
        method: "POST",
        body: { ...action, baseUpdateTime: preview.baseUpdateTime ?? undefined },
      });
      setDone(r);
      toast(r.message);
    } catch (e) {
      if (e instanceof ApiError) {
        if (e.code === "MODIFIED") setConflict(true);
        if (e.body?.details?.length) setErrorList(e.body.details);
        setError(e.message);
      } else setError(String(e));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className={`ai-action${done ? " done" : ""}${preview && !preview.allowed ? " denied" : ""}`}>
      <div className="ai-action-head">
        <span className="tag">{action.action === "create" ? "등록 제안" : "수정 제안"}</span>
        <b>{what}</b>
        {action.env === "prod" && <span className="md-badge warning env">운영</span>}
      </div>
      {action.summary && <div className="ai-action-sum">{action.summary}</div>}

      {!preview && !error && <div className="field-hint">권한과 변경 내용을 확인하는 중…</div>}

      {preview && !preview.allowed && (
        <div className="ai-action-msg denied">
          <b>권한이 없어 저장할 수 없습니다.</b>
          <div>{preview.message}</div>
          <div className="ai-action-need">
            필요한 권한:{" "}
            {preview.missing.map((m) => (
              <span key={m.code} className="md-badge warning">{m.label}</span>
            ))}
          </div>
          <div className="field-hint">내 권한은 '내 권한' 화면에서 볼 수 있습니다.</div>
        </div>
      )}

      {preview?.allowed && !done && (
        <>
          <div className="ai-action-changes">
            {preview.changes.map((c) => (
              <code key={c}>{c}</code>
            ))}
          </div>
          {preview.errors.length > 0 && (
            <ul className="ai-action-errors">
              {preview.errors.map((e) => (
                <li key={e}>{e}</li>
              ))}
            </ul>
          )}
          <div className="ai-action-btns">
            <button className="btn sm outline" onClick={() => setShowDiff((v) => !v)}>
              {showDiff ? "변경 내용 닫기" : "변경 내용 보기"}
            </button>
            <button className="btn sm solid-primary" onClick={() => void save()} disabled={saving || preview.errors.length > 0}>
              {saving ? "저장 중…" : "저장"}
            </button>
          </div>
          {showDiff && preview.after && (
            <div className="ai-action-diff">
              <JsonDiffEditor value={pretty(preview.after)} originalText={preview.before ? pretty(preview.before) : ""}
                formText={pretty(preview.after)} readOnly height={260} />
              <div className="field-hint">보라색이 바뀌는 줄입니다. 비밀값은 *** 로 가려 보이지만 저장할 때는 원래 값이 그대로 남습니다.</div>
            </div>
          )}
        </>
      )}

      {done && (
        <div className="ai-action-msg ok">
          <b>{done.message}</b> <Link to={done.link}>상세 보기</Link>
        </div>
      )}

      {error && (
        <div className="ai-action-msg denied">
          <div>{error}</div>
          {errorList.length > 0 && (
            <ul className="ai-action-errors">
              {errorList.map((e) => (
                <li key={e}>{e}</li>
              ))}
            </ul>
          )}
          {(conflict || !preview) && (
            <button className="btn sm outline" style={{ marginTop: 6 }} onClick={() => void load()}>
              다시 미리보기
            </button>
          )}
        </div>
      )}
      <div className="field-hint">저장 직전에 권한과 최신 상태를 한 번 더 확인합니다. 삭제는 AI 로 하지 않습니다.</div>
    </div>
  );
}

export function actionTitle(a: AiAction) {
  return `${envLabel(a.env)} ${KIND[a.kind] ?? a.kind}`;
}

/** 조회 결과를 portal-action 블록과 맞추는 키 */
export const lookupKey = (kind: string, env: string | undefined, id: string | undefined) => `${kind}:${env ?? "dev"}:${id ?? ""}`;

export function AiActionBlock({ body, complete, streaming, lookups, live }: {
  body: string;
  complete: boolean;
  streaming: boolean;
  lookups: Record<string, AiLookup>;
  live: boolean;
}) {
  if (!complete) return <div className="ai-action pending"><span className="typing" aria-hidden><i /><i /><i /></span>제안을 작성하는 중…</div>;
  const a = parseAction(body);
  if (!a) return <div className="ai-action-msg denied">AI 가 쓴 제안 형식을 읽지 못했습니다.</div>;
  if (a.action === "view") return <LookupChip action={a} lookup={lookups[lookupKey(String(a.kind).replace(/s$/, ""), a.env, a.id)]} />;
  if (a.action !== "update" && a.action !== "create") {
    return <div className="ai-action-msg denied">AI 가 지원하지 않는 작업({a.action})을 제안했습니다. 삭제는 AI 로 하지 않습니다.</div>;
  }
  if (!live) return <StaticActionCard action={a} />;
  if (streaming) return <div className="ai-action pending">답변이 끝나면 제안 카드가 열립니다…</div>;
  return <AiActionCard body={body} />;
}

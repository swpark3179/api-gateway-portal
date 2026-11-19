import type { ReactNode } from "react";
import { fmtClock } from "../lib/format";
import type { ApiError } from "../lib/http";
import type { Env } from "../lib/types";
import { IconRefresh, IconSearch, IconX } from "./Icons";
import { Notice } from "./StateBlock";

/** 개발 / 운영 탭 (건수 표시) */
export function EnvTabs({ env, onChange, count }: { env: Env; onChange: (e: Env) => void; count: (e: Env) => number | undefined }) {
  return (
    <div className="tabs" style={{ marginBottom: 16 }}>
      {(["dev", "prod"] as Env[]).map((e) => (
        <div key={e} className={"tab" + (e === env ? " on" : "")} onClick={() => onChange(e)} role="tab" aria-selected={e === env}>
          {e === "dev" ? "개발" : "운영"}
          {count(e) !== undefined && <span className="count">{count(e)}</span>}
        </div>
      ))}
    </div>
  );
}

export function SearchBox({ value, onChange, placeholder }: { value: string; onChange: (v: string) => void; placeholder: string }) {
  return (
    <label className="gnb-search">
      <IconSearch />
      <input value={value} onChange={(e) => onChange(e.target.value)} placeholder={placeholder} />
      {value && (
        <button className="icon-btn" style={{ width: 20, height: 20 }} onClick={() => onChange("")} title="지우기">
          <IconX />
        </button>
      )}
    </label>
  );
}

/** 마지막 조회 시각 · APISIX 버전 · 새로고침 */
export function FetchMeta({ fetchedAt, version, loading, onRefresh, children }: {
  fetchedAt?: string;
  version?: string | null;
  loading: boolean;
  onRefresh: () => void;
  children?: ReactNode;
}) {
  return (
    <div className="meta">
      {children}
      {fetchedAt && (
        <span>
          마지막 조회 {fmtClock(fetchedAt)}
          {version ? ` · APISIX ${version}` : ""}
        </span>
      )}
      <button className="icon-btn" title="새로고침" onClick={onRefresh} disabled={loading}>
        {loading ? <span className="spinner" /> : <IconRefresh />}
      </button>
    </div>
  );
}

export function ListError({ error, hasList }: { error?: ApiError; hasList: boolean }) {
  if (!error) return null;
  return (
    <div style={{ marginBottom: 12 }}>
      <Notice kind={error.code === "NOT_CONFIGURED" ? "warning" : "error"}>
        <div>
          <b>{error.message}</b>
          {hasList && <div>마지막으로 받아 온 목록을 보여 주고 있습니다.</div>}
        </div>
      </Notice>
    </div>
  );
}

/** 공백으로 나눈 낱말이 모두 들어 있는가 */
export function matchAll(hay: (string | null | undefined)[], q: string): boolean {
  const t = q.trim().toLowerCase();
  if (!t) return true;
  const text = hay.filter(Boolean).join("\n").toLowerCase();
  return t.split(/\s+/).every((w) => text.includes(w));
}

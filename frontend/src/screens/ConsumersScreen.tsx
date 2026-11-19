import { useCallback, useEffect, useMemo, useState } from "react";
import { useNavigate, useSearchParams } from "react-router";
import BadgeList from "../components/BadgeList";
import { IconPlus, IconRefresh, IconSearch, IconX } from "../components/Icons";
import { Empty, Loading, Notice } from "../components/StateBlock";
import { fmtClock, fmtEpoch } from "../lib/format";
import { api, ApiError } from "../lib/http";
import type { ConsumerList, ConsumerSummary, Env, GatewayInfo } from "../lib/types";

/** 검색: desc · username · 그룹 · 담당자. (매니저는 JSON 전체를 훑어 secret 까지 걸렸다) */
function matches(c: ConsumerSummary, q: string): boolean {
  if (!q) return true;
  const hay = [c.desc, c.username, ...c.groups, ...c.contacts.flatMap((x) => [x.name, x.dept])].join("\n").toLowerCase();
  return q
    .toLowerCase()
    .split(/\s+/)
    .filter(Boolean)
    .every((t) => hay.includes(t));
}

/**
 * Consumer 목록 — 로그인한 모두가 본다.
 * 행을 누르면 상세(상세조회 권한), '새 Consumer' 는 등록·수정 권한이 있을 때만 보인다.
 */
export default function ConsumersScreen() {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const env: Env = params.get("env") === "prod" ? "prod" : "dev";
  const [gateways, setGateways] = useState<GatewayInfo[]>([]);
  const [data, setData] = useState<Partial<Record<Env, ConsumerList>>>({});
  const [error, setError] = useState<Partial<Record<Env, ApiError>>>({});
  const [loading, setLoading] = useState(false);
  const [q, setQ] = useState("");

  useEffect(() => {
    api<GatewayInfo[]>("/api/gateways").then(setGateways).catch(() => setGateways([]));
  }, []);

  const load = useCallback(async (target: Env, refresh: boolean) => {
    setLoading(true);
    try {
      const list = await api<ConsumerList>(`/api/gateways/${target}/consumers${refresh ? "?refresh=true" : ""}`);
      setData((d) => ({ ...d, [target]: list }));
      setError((e) => ({ ...e, [target]: undefined }));
    } catch (e) {
      if (e instanceof ApiError && e.status !== 401) setError((prev) => ({ ...prev, [target]: e }));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load(env, false);
  }, [env, load]);

  const list = data[env];
  const err = error[env];
  const items = useMemo(() => list?.items ?? [], [list]);
  const filtered = useMemo(() => items.filter((c) => matches(c, q.trim())), [items, q]);
  const canView = !!list?.permissions.view;
  const canWrite = !!list?.permissions.write;

  const labelOf = (e: Env) => gateways.find((g) => g.env === e)?.label ?? (e === "dev" ? "개발" : "운영");
  const open = (username: string) => navigate(`/consumers/${env}/${encodeURIComponent(username)}`);

  return (
    <div className="main-inner wide">
      <div className="page-header" style={{ marginBottom: 16 }}>
        <div>
          <h1 className="page-title">Consumer 목록</h1>
          <p className="page-sub">
            개발·운영 API Gateway 에 등록된 Consumer 입니다.
            {canView ? " 행을 누르면 상세 화면으로 이동합니다." : " 상세 화면은 '상세조회' 권한이 있어야 볼 수 있습니다."}
          </p>
        </div>
        <div className="page-actions">
          {canWrite && (
            <button className="btn md solid-primary" onClick={() => navigate(`/consumers/${env}/new`)}>
              <IconPlus /> 새 Consumer
            </button>
          )}
        </div>
      </div>

      <div className="tabs" style={{ marginBottom: 16 }}>
        {(["dev", "prod"] as Env[]).map((e) => (
          <div
            key={e}
            className={"tab" + (e === env ? " on" : "")}
            onClick={() => setParams(e === "dev" ? {} : { env: e }, { replace: true })}
            role="tab"
            aria-selected={e === env}
          >
            {labelOf(e)}
            {data[e] && <span className="count">{data[e]!.total}</span>}
          </div>
        ))}
      </div>

      <div className="toolbar">
        <label className="gnb-search">
          <IconSearch />
          <input value={q} onChange={(e) => setQ(e.target.value)} placeholder="desc · username · 그룹 · 담당자 검색" />
          {q && (
            <button className="icon-btn" style={{ width: 20, height: 20 }} onClick={() => setQ("")} title="지우기">
              <IconX />
            </button>
          )}
        </label>
        <div className="meta">
          {list && (
            <span>
              마지막 조회 {fmtClock(list.fetchedAt)}
              {list.gatewayVersion ? ` · APISIX ${list.gatewayVersion}` : ""}
            </span>
          )}
          <button className="icon-btn" title="새로고침" onClick={() => void load(env, true)} disabled={loading}>
            {loading ? <span className="spinner" /> : <IconRefresh />}
          </button>
        </div>
      </div>

      {err && (
        <div style={{ marginBottom: 12 }}>
          <Notice kind={err.code === "NOT_CONFIGURED" ? "warning" : "error"}>
            <div>
              <b>{err.message}</b>
              {list && <div>마지막으로 받아 온 목록을 보여 주고 있습니다.</div>}
            </div>
          </Notice>
        </div>
      )}

      <div className="table-scroll">
        {/* desc 는 고정폭이 없는 열 — 표 최소폭으로 최소 360px 를 보장하고, 더 좁아지면 가로 스크롤 */}
        <table className="kw-table one-line" style={{ minWidth: 1040 }}>
          <colgroup>
            <col />
            <col style={{ width: 220 }} />
            <col style={{ width: 200 }} />
            <col style={{ width: 96 }} />
            <col style={{ width: 160 }} />
          </colgroup>
          <thead>
            <tr>
              <th>desc</th>
              <th>username</th>
              <th title="plugins.jwt-auth.auth_groups">권한그룹</th>
              <th title="plugins.shi-personal-auth — 개인 식별기능 적용 여부">개인식별</th>
              <th>수정일시</th>
            </tr>
          </thead>
          <tbody>
            {!list && loading && (
              <tr>
                <td colSpan={5}>
                  <Loading message={`${labelOf(env)} 게이트웨이에서 Consumer 목록을 불러오는 중…`} />
                </td>
              </tr>
            )}
            {!list && !loading && err && (
              <tr>
                <td colSpan={5}>
                  <Empty title="목록을 불러오지 못했습니다." message="잠시 후 새로고침하세요." />
                </td>
              </tr>
            )}
            {list && filtered.length === 0 && (
              <tr>
                <td colSpan={5}>
                  <Empty message={items.length === 0 ? "등록된 Consumer 가 없습니다." : "조건에 맞는 Consumer 가 없습니다."} />
                </td>
              </tr>
            )}
            {filtered.map((c) => (
              <tr
                key={c.username}
                className={canView ? "click" : undefined}
                onClick={canView ? () => open(c.username) : undefined}
                title={canView ? undefined : "상세조회 권한이 없습니다"}
              >
                <td title={c.desc}>{c.desc ? <span className="name">{c.desc}</span> : <span className="muted">(설명 없음)</span>}</td>
                <td className="mono" title={c.username} style={{ color: "var(--gray-800)" }}>
                  {c.username}
                </td>
                <td>{c.groups.length ? <BadgeList items={c.groups} variant="primary" mono max={3} /> : <span className="muted">—</span>}</td>
                <td>
                  {c.hasPersonalAuth ? <span className="badge primary">Y</span> : <span className="badge neutral">N</span>}
                </td>
                <td className="mono">{fmtEpoch(c.updateTime)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <div className="footer-meta">
        <span>{list ? (filtered.length === items.length ? `총 ${items.length}건` : `${filtered.length} / ${items.length}건`) : ""}</span>
        <span>GET /apisix/admin/consumers · {labelOf(env)}</span>
      </div>
    </div>
  );
}

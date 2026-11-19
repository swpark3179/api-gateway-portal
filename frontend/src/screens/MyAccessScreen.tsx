import { useEffect, useState } from "react";
import { useMe } from "../auth/AuthContext";
import PermissionMatrix, { toEffectiveMap } from "../components/PermissionMatrix";
import { Loading, Notice } from "../components/StateBlock";
import { fmtIso } from "../lib/format";
import { api, ApiError } from "../lib/http";
import type { MyPermissions } from "../lib/types";

export default function MyAccessScreen() {
  const me = useMe();
  const [data, setData] = useState<MyPermissions | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    api<MyPermissions>("/api/me/permissions")
      .then(setData)
      .catch((e) => setError(e instanceof ApiError ? e.message : String(e)));
  }, []);

  return (
    <div className="main-inner">
      <div className="page-header">
        <div>
          <h1 className="page-title">내 권한</h1>
          <p className="page-sub">관리자가 개인 또는 역할그룹으로 부여한 관리기능 권한입니다.</p>
        </div>
      </div>

      <div style={{ marginBottom: 16 }}>
        <Notice kind="info">
          Consumer · Route · Service · Upstream 권한(상세조회 · 등록·수정 · 삭제, Consumer 는 토큰 재발급까지)은 실제로 적용됩니다.
          '미적용' 으로 표시된 권한은 해당 기능이 포털에 아직 없어 부여 내역만 보여 줍니다. 목록 조회는 권한 없이 누구나 할 수 있습니다.
        </Notice>
      </div>

      <div style={{ display: "grid", gridTemplateColumns: "320px minmax(0,1fr)", gap: 20, alignItems: "start" }}>
        <div className="card-surface panel">
          <div className="panel-head">
            <div>
              <h2>{me.name || me.loginId}</h2>
              <div className="sub">{me.loginId}</div>
            </div>
            {me.admin && <span className="badge primary">관리자</span>}
          </div>
          <dl className="kv">
            <dt>EPID</dt>
            <dd style={{ fontFamily: "var(--font-mono)" }}>{me.epid || "—"}</dd>
            <dt>부서</dt>
            <dd>{me.deptName || "—"}</dd>
            <dt>메일</dt>
            <dd>{me.email || "—"}</dd>
            <dt>로그인</dt>
            <dd>{fmtIso(me.loginAt)}</dd>
          </dl>
          <div>
            <div className="section-title">
              <h3>소속 역할그룹</h3>
            </div>
            {data ? (
              data.groups.length ? (
                <div className="badge-wrap">
                  {data.groups.map((g) => (
                    <span key={g.id} className="badge neutral">
                      {g.name}
                    </span>
                  ))}
                </div>
              ) : (
                <span className="muted" style={{ fontSize: 13 }}>
                  소속된 그룹이 없습니다.
                </span>
              )
            ) : null}
          </div>
        </div>

        <div className="card-surface" style={{ padding: 20 }}>
          <div className="section-title">
            <h3>유효 권한</h3>
            {data && (
              <span className="hint">
                {data.effective.admin ? "설정 관리자 — 모든 권한" : `${data.effective.grants.length}개 보유`}
              </span>
            )}
          </div>
          {error && <Notice kind="error">{error}</Notice>}
          {!data && !error && <Loading />}
          {data && (
            <PermissionMatrix
              mode="view"
              permissions={data.permissions}
              envs={data.envs}
              effective={toEffectiveMap(data.effective.grants)}
            />
          )}
        </div>
      </div>
    </div>
  );
}

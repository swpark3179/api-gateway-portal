import { useEffect, useState } from "react";
import { Empty, Loading, Notice } from "../../components/StateBlock";
import { fmtIso } from "../../lib/format";
import { api, ApiError } from "../../lib/http";
import type { AuditRow } from "../../lib/types";

const ACTIONS: Record<string, string> = {
  USER_REGISTER: "사용자 등록",
  USER_DELETE: "사용자 삭제",
  USER_GROUPS_SET: "사용자 그룹 변경",
  USER_PERMISSIONS_SET: "개인 권한 변경",
  GROUP_CREATE: "그룹 생성",
  GROUP_UPDATE: "그룹 수정",
  GROUP_DELETE: "그룹 삭제",
  GROUP_MEMBERS_SET: "그룹 멤버 변경",
  GROUP_PERMISSIONS_SET: "그룹 권한 변경",
  CONSUMER_CREATE: "Consumer 등록",
  CONSUMER_UPDATE: "Consumer 수정",
  CONSUMER_DELETE: "Consumer 삭제",
  CONSUMER_TOKEN_REISSUE: "토큰 재발급",
  ROUTE_CREATE: "Route 등록",
  ROUTE_UPDATE: "Route 수정",
  ROUTE_DELETE: "Route 삭제",
  UPSTREAM_CREATE: "Upstream 등록",
  UPSTREAM_UPDATE: "Upstream 수정",
  UPSTREAM_DELETE: "Upstream 삭제",
  SERVICE_CREATE: "Service 등록",
  SERVICE_UPDATE: "Service 수정",
  SERVICE_DELETE: "Service 삭제",
  AI_ACTION: "AI 제안 저장",
  FAQ_CREATE: "AI FAQ 등록",
  FAQ_UPDATE: "AI FAQ 수정",
  FAQ_DELETE: "AI FAQ 삭제",
  DB_BACKUP: "DB 백업",
  DB_BACKUP_DELETE: "DB 백업 삭제",
  DB_RESTORE: "DB 복원",
  DB_RESTORE_FAILED: "DB 복원 실패",
};

export default function AuditScreen() {
  const [rows, setRows] = useState<AuditRow[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    api<AuditRow[]>("/api/admin/audit?limit=300")
      .then(setRows)
      .catch((e) => setError(e instanceof ApiError ? e.message : String(e)));
  }, []);

  return (
    <div className="main-inner wide">
      <div className="page-header" style={{ marginBottom: 16 }}>
        <div>
          <h1 className="page-title">변경 이력</h1>
          <p className="page-sub">사용자·역할그룹·권한 변경과 게이트웨이 Consumer·Route·Service·Upstream 변경 기록입니다. 최근 300건을 보여 줍니다.</p>
        </div>
      </div>
      {error && <Notice kind="error">{error}</Notice>}
      <div className="table-scroll">
        <table className="kw-table" style={{ minWidth: 820 }}>
          <colgroup>
            <col style={{ width: 150 }} />
            <col style={{ width: 130 }} />
            <col style={{ width: 140 }} />
            <col style={{ width: 200 }} />
            <col />
          </colgroup>
          <thead>
            <tr>
              <th>시각</th>
              <th>변경한 사람</th>
              <th>작업</th>
              <th>대상</th>
              <th>내용</th>
            </tr>
          </thead>
          <tbody>
            {!rows && !error && (
              <tr>
                <td colSpan={5}>
                  <Loading />
                </td>
              </tr>
            )}
            {rows && rows.length === 0 && (
              <tr>
                <td colSpan={5}>
                  <Empty message="아직 변경 이력이 없습니다." />
                </td>
              </tr>
            )}
            {rows?.map((r) => (
              <tr key={r.id}>
                <td className="mono">{fmtIso(r.at, true)}</td>
                <td className="mono">{r.actor}</td>
                <td>
                  <span className="badge neutral">{ACTIONS[r.action] ?? r.action}</span>
                </td>
                <td className="mono" style={{ color: "var(--gray-800)" }}>
                  {r.target}
                </td>
                <td style={{ whiteSpace: "pre-wrap", wordBreak: "break-word" }}>{r.detail ?? ""}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}

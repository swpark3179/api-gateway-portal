import { useCallback, useEffect, useState } from "react";
import { Empty, Loading, Notice } from "../../components/StateBlock";
import { useToast } from "../../components/Toast";
import { copyText } from "../../lib/clipboard";
import { fmtIso } from "../../lib/format";
import { api, ApiError } from "../../lib/http";
import type { BackupKind, BackupList } from "../../lib/types";

const KIND: Record<BackupKind, { label: string; cls: string; hint: string }> = {
  manual: { label: "수동", cls: "primary", hint: "'지금 백업' 으로 만든 백업 — 지울 때까지 남는다" },
  auto: { label: "자동", cls: "neutral", hint: "매일 자동 백업 — 최근 것만 남기고 오래된 것부터 지운다" },
  upgrade: { label: "업그레이드 전", cls: "info", hint: "새 버전이 DB 구조를 바꾸기 직전에 자동으로 만든 백업" },
  "pre-restore": { label: "복원 전", cls: "warning", hint: "restore.sh 로 복원하기 직전의 DB — 복원을 되돌릴 때 쓴다" },
  external: { label: "기타", cls: "neutral", hint: "백업 폴더에 직접 넣은 파일" },
};

function size(n: number) {
  if (n < 0) return "—";
  if (n < 1024) return `${n} B`;
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`;
  if (n < 1024 * 1024 * 1024) return `${(n / 1024 / 1024).toFixed(1)} MB`;
  return `${(n / 1024 / 1024 / 1024).toFixed(1)} GB`;
}

/** "0 0 3 * * *" → "매일 03:00" (그 밖의 식은 그대로) */
function cronText(cron: string) {
  if (cron === "-") return "꺼짐";
  const m = cron.match(/^0 (\d{1,2}) (\d{1,2}) \* \* \*$/);
  return m ? `매일 ${m[2].padStart(2, "0")}:${m[1].padStart(2, "0")}` : cron;
}

/**
 * 관리 > DB 백업 — 포털을 멈추지 않고 지금 상태를 서버 폴더에 백업한다 (H2 BACKUP).
 * 복원은 포털이 떠 있는 동안 할 수 없어서 서버에서 ./restore.sh 로 한다 (명령 복사 제공).
 */
export default function BackupScreen() {
  const toast = useToast();
  const [data, setData] = useState<BackupList | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState("");
  const [busy, setBusy] = useState(false);

  const reload = useCallback(async () => {
    try {
      setData(await api<BackupList>("/api/admin/backups"));
      setError(null);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : String(e));
    }
  }, []);

  useEffect(() => {
    void reload();
  }, [reload]);

  const backup = async () => {
    setBusy(true);
    try {
      const r = await api<{ name: string }>("/api/admin/backups", { method: "POST", body: { note: note.trim() || null } });
      toast(`백업했습니다: ${r.name}`);
      setNote("");
      await reload();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : String(e), "error");
    } finally {
      setBusy(false);
    }
  };

  const remove = async (name: string) => {
    if (!window.confirm(`백업 '${name}' 을(를) 지울까요? 지우면 이 시점으로 복원할 수 없습니다.`)) return;
    try {
      await api<void>(`/api/admin/backups/${encodeURIComponent(name)}`, { method: "DELETE" });
      toast("백업을 지웠습니다.");
      await reload();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : String(e), "error");
    }
  };

  const copyRestore = (name: string) =>
    void copyText(`./restore.sh ${name}`).then((ok) =>
      toast(ok ? "복원 명령을 복사했습니다. 서버의 deploy 폴더에서 실행하세요." : `복사하지 못했습니다. 서버에서 직접 입력하세요: ./restore.sh ${name}`, ok ? "info" : "error"),
    );

  return (
    <div className="main-inner wide">
      <div className="page-header" style={{ marginBottom: 16 }}>
        <div>
          <h1 className="page-title">DB 백업</h1>
          <p className="page-sub">
            포털 DB(사용자 · 역할그룹 · 권한 · 변경 이력 · AI FAQ)를 서버 폴더에 백업합니다. 포털을 멈추지 않고 그 순간의 상태로 뜹니다. 게이트웨이 설정(Route 등)은 APISIX 에 있어 여기에 들어가지 않습니다.
          </p>
        </div>
      </div>

      {error && <Notice kind="error">{error}</Notice>}
      {!data && !error && <Loading />}

      {data && (
        <>
          {data.lastRestore && (
            <div style={{ marginBottom: 12 }}>
              <Notice kind={data.lastRestore.status === "ok" ? "success" : "error"}>
                <div>
                  <b>마지막 복원 ({fmtIso(data.lastRestore.at, true)}):</b> {data.lastRestore.message}
                  {data.lastRestore.safety && (
                    <div>
                      복원 전 DB 는 <code>{data.lastRestore.safety}</code> 로 남아 있습니다 — 되돌리려면 그 파일로 다시 복원하세요.
                    </div>
                  )}
                </div>
              </Notice>
            </div>
          )}

          <div className="backup-grid">
            <div className="card-surface" style={{ padding: 20 }}>
              <h3 className="card-title">지금 백업</h3>
              {data.supported ? (
                <>
                  <div style={{ display: "flex", gap: 8 }}>
                    <input className="text-input" value={note} maxLength={200} placeholder="메모 (선택) — 예: 권한 대량 변경 전"
                      onChange={(e) => setNote(e.target.value)} onKeyDown={(e) => e.key === "Enter" && !busy && void backup()} aria-label="백업 메모" />
                    <button className="btn md solid-primary" onClick={() => void backup()} disabled={busy}>
                      {busy ? "백업 중…" : "지금 백업"}
                    </button>
                  </div>
                  <div className="field-hint">수동 백업은 지울 때까지 남습니다. 큰 변경(권한 일괄 정리 · 사용자 정리 등) 전에 만들어 두세요.</div>
                </>
              ) : (
                <Notice kind="warning">메모리 DB(mock 프로필)에서는 백업할 수 없습니다. 파일 DB(local · server 프로필)에서 쓸 수 있습니다.</Notice>
              )}
            </div>
            <div className="card-surface" style={{ padding: 20 }}>
              <h3 className="card-title">설정</h3>
              <dl className="kv">
                <dt>자동 백업</dt>
                <dd>{cronText(data.cron)} ({data.zone}) · 자동 백업 최근 {data.keepAuto}개 보관</dd>
                <dt>업그레이드 전</dt>
                <dd>새 버전이 DB 구조를 바꾸기 직전에 자동 백업</dd>
                <dt>저장 위치</dt>
                <dd>
                  서버 <code>${"{PORTAL_HOME}"}/backup</code> <span className="muted">(컨테이너 {data.dir})</span>
                </dd>
                <dt>남은 공간</dt>
                <dd>{data.freeBytes >= 0 ? size(data.freeBytes) : "—"}</dd>
                <dt>DB 버전</dt>
                <dd>{data.schemaVersion ? `V${data.schemaVersion}` : "—"}</dd>
              </dl>
            </div>
          </div>

          <div className="card-surface" style={{ padding: 20, marginBottom: 16 }}>
            <h3 className="card-title">복원 (서버에서)</h3>
            <p style={{ margin: "0 0 10px", fontSize: 13, color: "var(--gray-700)" }}>
              복원은 포털이 떠 있는 동안 할 수 없어서, 서버(PORTAL_NODE)의 <code>deploy</code> 폴더에서 실행합니다. 포털이 1분 안팎 멈췄다가 다시 뜹니다.
            </p>
            <pre className="code-box">{`./restore.sh                    # 백업 목록
./restore.sh <백업 파일 이름>    # 그 백업으로 복원 (yes 확인)`}</pre>
            <div className="field-hint">
              복원하기 직전의 DB 는 '복원 전' 백업으로 따로 남으니, 잘못 복원했으면 그 파일로 다시 복원하면 됩니다. 목록의 '복원 명령' 으로 명령을 복사할 수 있습니다.
            </div>
          </div>

          <div className="table-scroll">
            <table className="kw-table one-line" style={{ minWidth: 980 }}>
              <colgroup>
                <col style={{ width: 180 }} />
                <col style={{ width: 120 }} />
                <col />
                <col style={{ width: 110 }} />
                <col style={{ width: 90 }} />
                <col style={{ width: 80 }} />
                <col style={{ width: 210 }} />
              </colgroup>
              <thead>
                <tr>
                  <th>만든 시각</th>
                  <th>종류</th>
                  <th>파일 · 메모</th>
                  <th>만든 사람</th>
                  <th>크기</th>
                  <th>DB 버전</th>
                  <th />
                </tr>
              </thead>
              <tbody>
                {data.items.length === 0 && (
                  <tr>
                    <td colSpan={7}>
                      <Empty message="백업이 없습니다. '지금 백업' 을 누르거나 자동 백업 시각을 기다리세요." />
                    </td>
                  </tr>
                )}
                {data.items.map((b) => (
                  <tr key={b.name}>
                    <td className="mono">{fmtIso(b.createdAt, true)}</td>
                    <td title={KIND[b.kind]?.hint}>
                      <span className={"badge " + (KIND[b.kind]?.cls ?? "neutral")}>{KIND[b.kind]?.label ?? b.kind}</span>
                    </td>
                    <td title={b.name}>
                      <span className="cell-1" style={{ fontFamily: "var(--font-mono)", fontSize: 12 }}>{b.name}</span>
                      {b.note && <span className="cell-sub">{b.note}</span>}
                    </td>
                    <td>{b.actor ?? <span className="muted">—</span>}</td>
                    <td className="mono">{size(b.size)}</td>
                    <td className="mono">{b.schemaVersion ? `V${b.schemaVersion}` : "—"}</td>
                    <td style={{ textAlign: "right" }}>
                      <a className="btn sm outline" href={`/api/admin/backups/${encodeURIComponent(b.name)}/download`} download={b.name}>
                        받기
                      </a>{" "}
                      <button className="btn sm outline" onClick={() => copyRestore(b.name)} title={`./restore.sh ${b.name}`}>
                        복원 명령
                      </button>{" "}
                      <button className="btn sm danger" onClick={() => void remove(b.name)}>
                        삭제
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <div className="field-hint">총 {data.items.length}개 · 최신 순</div>
        </>
      )}
    </div>
  );
}

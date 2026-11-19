import { useCallback, useEffect, useMemo, useState } from "react";
import { useSearchParams } from "react-router";
import BadgeList from "../../components/BadgeList";
import { IconPlus, IconSearch, IconX } from "../../components/Icons";
import PermissionMatrix, { toEffectiveMap } from "../../components/PermissionMatrix";
import { Empty, Loading, Notice } from "../../components/StateBlock";
import { useToast } from "../../components/Toast";
import { fmtIso, grantKey } from "../../lib/format";
import { api, ApiError } from "../../lib/http";
import type { Grant, GroupRow, UserDetail, UserRow } from "../../lib/types";
import { useAuth } from "../../auth/AuthContext";
import { useCatalog } from "./useCatalog";

const sameSet = (a: Set<unknown>, b: Set<unknown>) => a.size === b.size && [...a].every((x) => b.has(x));

export default function UsersScreen() {
  const toast = useToast();
  const [params, setParams] = useSearchParams();
  const selectedId = params.get("id") ? Number(params.get("id")) : null;

  const [q, setQ] = useState("");
  const [rows, setRows] = useState<UserRow[] | null>(null);
  const [groups, setGroups] = useState<GroupRow[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [registerOpen, setRegisterOpen] = useState(false);
  const [newEpid, setNewEpid] = useState("");
  const [newName, setNewName] = useState("");

  const reload = useCallback(async () => {
    try {
      const [u, g] = await Promise.all([api<UserRow[]>("/api/admin/users"), api<GroupRow[]>("/api/admin/groups")]);
      setRows(u);
      setGroups(g);
      setError(null);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : String(e));
    }
  }, []);

  useEffect(() => {
    void reload();
  }, [reload]);

  const filtered = useMemo(() => {
    const t = q.trim().toLowerCase();
    if (!rows) return [];
    if (!t) return rows;
    return rows.filter((r) =>
      [r.epid, r.loginId, r.name, r.deptName, r.sabun, r.email, ...r.groups.map((g) => g.name)].some((v) => v?.toLowerCase().includes(t)),
    );
  }, [rows, q]);

  const select = (id: number | null) => setParams(id ? { id: String(id) } : {}, { replace: true });

  const register = async () => {
    try {
      const row = await api<UserRow>("/api/admin/users", { method: "POST", body: { epid: newEpid, name: newName.trim() || null } });
      toast(`${row.name ? `${row.name} (${row.epid})` : row.epid} 를 등록했습니다.`);
      setNewEpid("");
      setNewName("");
      setRegisterOpen(false);
      await reload();
      select(row.id);
    } catch (e) {
      toast(e instanceof ApiError ? e.message : String(e), "error");
    }
  };

  return (
    <div className="main-inner wide">
      <div className="page-header" style={{ marginBottom: 16 }}>
        <div>
          <h1 className="page-title">사용자</h1>
          <p className="page-sub">
            포털을 쓸 수 있는 사용자입니다. <b>여기에 등록된 사람만 Knox SSO 로 로그인할 수 있습니다</b> (설정 관리자는 예외). 역할그룹 소속과 개인 권한을 지정합니다. 관리자는 설정 파일(portal.admins)로만 정합니다.
          </p>
        </div>
        <div className="page-actions">
          <button className="btn md solid-primary" onClick={() => setRegisterOpen((v) => !v)}>
            <IconPlus /> 사용자 등록
          </button>
        </div>
      </div>

      {registerOpen && (
        <div className="card-surface" style={{ padding: 16, marginBottom: 16 }}>
          <div className="section-title">
            <h3>사용자 사전 등록</h3>
            <span className="hint">
              <b>EPID(Knox 사용자 고유 ID)</b>로 등록합니다 — 메일 주소는 @ 뒤 도메인이 다른 사람이 있어 기준으로 쓰지 않습니다. 첫 로그인 때 Knox ID·이름·부서가 채워지고, 그룹·권한은 등록 직후 미리 줄 수 있습니다.
              등록되지 않은 사람이 로그인하면 안내 화면에 그 사람의 EPID 가 보입니다.
            </span>
          </div>
          <form
            className="inline-form"
            onSubmit={(e) => {
              e.preventDefault();
              void register();
            }}
          >
            <input
              className="text-input mono"
              style={{ width: 280 }}
              placeholder="EPID (예: D190318051003C100036)"
              value={newEpid}
              onChange={(e) => setNewEpid(e.target.value)}
              autoFocus
            />
            <input
              className="text-input"
              style={{ width: 200 }}
              placeholder="이름 (선택 · 로그인 전 표시용)"
              value={newName}
              onChange={(e) => setNewName(e.target.value)}
            />
            <button className="btn md solid-primary" type="submit" disabled={!newEpid.trim()}>
              등록
            </button>
            <button className="btn md outline" type="button" onClick={() => setRegisterOpen(false)}>
              취소
            </button>
          </form>
        </div>
      )}

      {error && <Notice kind="error">{error}</Notice>}

      <div className={selectedId ? "split detail" : ""}>
        <div style={{ minWidth: 0 }}>
          <div className="toolbar">
            <label className="gnb-search">
              <IconSearch />
              <input value={q} onChange={(e) => setQ(e.target.value)} placeholder="EPID · Knox ID · 이름 · 부서 · 사번 · 그룹 검색" />
            </label>
            <div className="meta">{rows && `총 ${rows.length}명`}</div>
          </div>
          <div className="table-scroll">
            <table className="kw-table one-line" style={{ minWidth: 640 }}>
              <colgroup>
                <col style={{ width: "30%" }} />
                <col style={{ width: "22%" }} />
                <col />
                <col style={{ width: 160 }} />
              </colgroup>
              <thead>
                <tr>
                  <th>사용자</th>
                  <th>부서</th>
                  <th>역할그룹</th>
                  <th>최근 로그인</th>
                </tr>
              </thead>
              <tbody>
                {!rows && !error && (
                  <tr>
                    <td colSpan={4}>
                      <Loading />
                    </td>
                  </tr>
                )}
                {rows && filtered.length === 0 && (
                  <tr>
                    <td colSpan={4}>
                      <Empty message="조건에 맞는 사용자가 없습니다." />
                    </td>
                  </tr>
                )}
                {filtered.map((r) => (
                  <tr key={r.id} className={"click" + (r.id === selectedId ? " sel" : "")} onClick={() => select(r.id)}>
                    <td>
                      <span className="cell-1">
                        <span className="name">{r.name || r.loginId || r.epid}</span>
                        {r.admin && (
                          <span className="badge primary" style={{ marginLeft: 6 }}>
                            관리자
                          </span>
                        )}
                        {r.registered && (
                          <span className="badge warning" style={{ marginLeft: 6 }}>
                            미로그인
                          </span>
                        )}
                      </span>
                      <span className="cell-sub" style={{ fontFamily: "var(--font-mono)" }} title={`Knox ID ${r.loginId ?? "-"} · EPID ${r.epid ?? "-"}`}>
                        {r.loginId ?? "(첫 로그인 전)"} · {r.epid ?? "EPID 미확인"}
                      </span>
                    </td>
                    <td title={r.deptName ?? ""}>{r.deptName || <span className="muted">—</span>}</td>
                    <td>
                      {r.groups.length ? (
                        <BadgeList items={r.groups.map((g) => g.name)} max={2} />
                      ) : (
                        <span className="muted">—</span>
                      )}
                      {r.directGrantCount > 0 && (
                        <span className="cell-sub">개인 권한 {r.directGrantCount}개</span>
                      )}
                    </td>
                    <td className="mono">{fmtIso(r.lastLoginAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>

        {selectedId && (
          <UserPanel
            key={selectedId}
            id={selectedId}
            groups={groups}
            onClose={() => select(null)}
            onChanged={() => void reload()}
          />
        )}
      </div>
    </div>
  );
}

function UserPanel({
  id,
  groups,
  onClose,
  onChanged,
}: {
  id: number;
  groups: GroupRow[];
  onClose: () => void;
  onChanged: () => void;
}) {
  const toast = useToast();
  const catalog = useCatalog();
  const { me } = useAuth();
  const [detail, setDetail] = useState<UserDetail | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [groupDraft, setGroupDraft] = useState<Set<number>>(new Set());
  const [grantDraft, setGrantDraft] = useState<Set<string>>(new Set());
  const [saving, setSaving] = useState(false);

  const apply = (d: UserDetail) => {
    setDetail(d);
    setGroupDraft(new Set(d.groups.map((g) => g.id)));
    setGrantDraft(new Set(d.grants.map((g) => grantKey(g.code, g.env))));
  };

  useEffect(() => {
    api<UserDetail>(`/api/admin/users/${id}`)
      .then(apply)
      .catch((e) => setError(e instanceof ApiError ? e.message : String(e)));
  }, [id]);

  if (error)
    return (
      <div className="card-surface panel">
        <Notice kind="error">{error}</Notice>
      </div>
    );
  if (!detail || !catalog)
    return (
      <div className="card-surface panel">
        <Loading />
      </div>
    );

  const groupsChanged = !sameSet(groupDraft, new Set(detail.groups.map((g) => g.id)));
  const grantsChanged = !sameSet(grantDraft, new Set(detail.grants.map((g) => grantKey(g.code, g.env))));

  const save = async (what: "groups" | "permissions") => {
    setSaving(true);
    try {
      const body =
        what === "groups"
          ? { groupIds: [...groupDraft] }
          : {
              grants: [...grantDraft].map((k) => {
                const [code, env] = k.split("@");
                return { code, env } as Grant;
              }),
            };
      const d = await api<UserDetail>(`/api/admin/users/${id}/${what}`, { method: "PUT", body });
      apply(d);
      toast(what === "groups" ? "역할그룹 소속을 저장했습니다." : "개인 권한을 저장했습니다.");
      onChanged();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : String(e), "error");
    } finally {
      setSaving(false);
    }
  };

  const remove = async () => {
    const note = detail.admin ? "\n\n설정 관리자(portal.admins)는 목록에서 빠져도 계속 로그인할 수 있습니다." : "\n\n다음 로그인부터 이 계정은 포털에 들어올 수 없습니다.";
    const who = detail.loginId ?? detail.epid ?? String(detail.id);
    if (!window.confirm(`사용자 '${who}' 를 삭제할까요? 역할그룹 소속과 개인 권한도 함께 지워집니다.${note}`)) return;
    setSaving(true);
    try {
      await api<void>(`/api/admin/users/${id}`, { method: "DELETE" });
      toast(`사용자 '${who}' 를 삭제했습니다.`);
      onChanged();
      onClose();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : String(e), "error");
      setSaving(false);
    }
  };

  const toggleGrant = (g: Grant) =>
    setGrantDraft((s) => {
      const n = new Set(s);
      const k = grantKey(g.code, g.env);
      if (n.has(k)) n.delete(k);
      else n.add(k);
      return n;
    });

  const effective = toEffectiveMap(detail.effective.grants);

  return (
    <div className="card-surface panel">
      <div className="panel-head">
        <div>
          <h2>{detail.name || detail.loginId || detail.epid}</h2>
          <div className="sub">{detail.loginId ?? "(첫 로그인 전)"}</div>
        </div>
        <div style={{ display: "flex", gap: 6, alignItems: "center" }}>
          {me?.userId !== detail.id && (
            <button className="btn sm danger" onClick={() => void remove()} disabled={saving} title="목록에서 빼면 다음 로그인부터 막힙니다">
              사용자 삭제
            </button>
          )}
          <button className="icon-btn" onClick={onClose} title="닫기">
            <IconX size={18} />
          </button>
        </div>
      </div>

      <dl className="kv">
        <dt>EPID</dt>
        <dd style={{ fontFamily: "var(--font-mono)" }}>{detail.epid || "— (다음 로그인 때 채워짐)"}</dd>
        <dt>Knox ID</dt>
        <dd style={{ fontFamily: "var(--font-mono)" }}>{detail.loginId || "— (첫 로그인 때 채워짐)"}</dd>
        <dt>부서</dt>
        <dd>{[detail.compName, detail.deptName].filter(Boolean).join(" · ") || "—"}</dd>
        <dt>사번</dt>
        <dd>{detail.sabun || "—"}</dd>
        <dt>메일</dt>
        <dd>{detail.email || "—"}</dd>
        <dt>첫 로그인</dt>
        <dd>{detail.firstLoginAt ? fmtIso(detail.firstLoginAt) : <span className="badge warning">아직 로그인하지 않음</span>}</dd>
        <dt>최근 로그인</dt>
        <dd>{fmtIso(detail.lastLoginAt)}</dd>
        <dt>등록</dt>
        <dd>
          {fmtIso(detail.createdAt)} · {detail.createdBy === "sso" ? "첫 로그인" : `${detail.createdBy} 등록`}
        </dd>
      </dl>

      {detail.admin && (
        <Notice kind="info">
          설정 파일(portal.admins)에 있는 <b>관리자</b>입니다. 그룹·개인 권한과 관계없이 모든 권한을 가집니다.
        </Notice>
      )}

      <section>
        <div className="section-title">
          <h3>역할그룹 소속</h3>
          <span className="hint">{groupDraft.size}개 선택</span>
        </div>
        <div className="check-list">
          {groups.length === 0 && <div className="empty">역할그룹이 없습니다. 역할그룹 화면에서 먼저 만드세요.</div>}
          {groups.map((g) => (
            <label key={g.id}>
              <input
                type="checkbox"
                checked={groupDraft.has(g.id)}
                onChange={() =>
                  setGroupDraft((s) => {
                    const n = new Set(s);
                    if (n.has(g.id)) n.delete(g.id);
                    else n.add(g.id);
                    return n;
                  })
                }
              />
              <span>{g.name}</span>
              {g.description && <span className="muted" style={{ fontSize: 12 }}>· {g.description}</span>}
            </label>
          ))}
        </div>
        {groupsChanged && (
          <div className="save-row">
            <button className="btn sm outline" onClick={() => setGroupDraft(new Set(detail.groups.map((g) => g.id)))}>
              되돌리기
            </button>
            <button className="btn sm solid-primary" onClick={() => void save("groups")} disabled={saving}>
              소속 저장
            </button>
          </div>
        )}
      </section>

      <section>
        <div className="section-title">
          <h3>개인 권한</h3>
          <span className="hint">보라색 글씨는 역할그룹으로 이미 가진 권한</span>
        </div>
        <PermissionMatrix
          mode="edit"
          permissions={catalog.permissions}
          envs={catalog.envs}
          selected={grantDraft}
          onToggle={toggleGrant}
          effective={detail.admin ? undefined : effective}
          excludeSourceType="USER"
          disabled={saving}
        />
        {grantsChanged && (
          <div className="save-row">
            <button className="btn sm outline" onClick={() => setGrantDraft(new Set(detail.grants.map((g) => grantKey(g.code, g.env))))}>
              되돌리기
            </button>
            <button className="btn sm solid-primary" onClick={() => void save("permissions")} disabled={saving}>
              권한 저장
            </button>
          </div>
        )}
      </section>

      <section>
        <div className="section-title">
          <h3>유효 권한</h3>
          <span className="hint">{detail.effective.admin ? "관리자 — 전체" : `개인 + 그룹 = ${detail.effective.grants.length}개`}</span>
        </div>
        <PermissionMatrix mode="view" permissions={catalog.permissions} envs={catalog.envs} effective={effective} />
      </section>
    </div>
  );
}

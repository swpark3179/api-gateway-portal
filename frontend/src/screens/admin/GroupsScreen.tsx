import { useCallback, useEffect, useMemo, useState } from "react";
import { useSearchParams } from "react-router";
import { IconPlus, IconSearch, IconX } from "../../components/Icons";
import PermissionMatrix from "../../components/PermissionMatrix";
import { Empty, Loading, Notice } from "../../components/StateBlock";
import { useToast } from "../../components/Toast";
import { fmtIso, grantKey } from "../../lib/format";
import { api, ApiError } from "../../lib/http";
import type { Grant, GroupDetail, GroupRow, UserRef, UserRow } from "../../lib/types";
import { useCatalog } from "./useCatalog";

const errText = (e: unknown) => (e instanceof ApiError ? e.message : String(e));
const sameSet = (a: Set<unknown>, b: Set<unknown>) => a.size === b.size && [...a].every((x) => b.has(x));

/** 이름이 있으면 '이름 knox.id', 아직 로그인하지 않아 이름이 없으면 Knox ID(없으면 EPID) 만 */
function PersonName({ name, loginId, epid }: { name: string | null; loginId: string | null; epid: string | null }) {
  const mono = { fontFamily: "var(--font-mono)", fontSize: 12 };
  const id = loginId ?? epid ?? "";
  return name ? (
    <>
      {name} <span className="muted" style={mono}>{id}</span>
    </>
  ) : (
    <span style={mono}>{id}</span>
  );
}

export default function GroupsScreen() {
  const toast = useToast();
  const [params, setParams] = useSearchParams();
  const selected = params.get("id");
  const creating = selected === "new";
  const selectedId = selected && !creating ? Number(selected) : null;

  const [groups, setGroups] = useState<GroupRow[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  const reload = useCallback(async () => {
    try {
      setGroups(await api<GroupRow[]>("/api/admin/groups"));
      setError(null);
    } catch (e) {
      setError(errText(e));
    }
  }, []);

  useEffect(() => {
    void reload();
  }, [reload]);

  const select = (id: string | null) => setParams(id ? { id } : {}, { replace: true });

  return (
    <div className="main-inner wide">
      <div className="page-header" style={{ marginBottom: 16 }}>
        <div>
          <h1 className="page-title">역할그룹</h1>
          <p className="page-sub">사용자를 묶어 관리기능 권한을 한꺼번에 부여합니다. 권한은 개발·운영 서버별로 따로 줍니다.</p>
        </div>
        <div className="page-actions">
          <button className="btn md solid-primary" onClick={() => select("new")}>
            <IconPlus /> 새 역할그룹
          </button>
        </div>
      </div>

      {error && <Notice kind="error">{error}</Notice>}

      <div className="split groups">
        <div className="card-surface side-card">
          <div className="lnb-section">역할그룹 {groups ? groups.length : ""}</div>
          {!groups && !error && <Loading />}
          {groups && groups.length === 0 && <Empty message="아직 역할그룹이 없습니다." />}
          {groups?.map((g) => (
            <div
              key={g.id}
              className={"lnb-item" + (g.id === selectedId ? " on" : "")}
              onClick={() => select(String(g.id))}
              title={g.description ?? ""}
            >
              <span className="label">
                {g.name}
                <span className="sub">
                  멤버 {g.memberCount} · 권한 {g.grantCount}
                </span>
              </span>
            </div>
          ))}
        </div>

        <div style={{ minWidth: 0 }}>
          {creating && (
            <CreateGroup
              onCreated={async (d) => {
                toast(`역할그룹 '${d.name}' 을 만들었습니다.`);
                await reload();
                select(String(d.id));
              }}
              onCancel={() => select(null)}
            />
          )}
          {selectedId && (
            <GroupPanel
              key={selectedId}
              id={selectedId}
              onChanged={() => void reload()}
              onDeleted={async () => {
                await reload();
                select(null);
              }}
            />
          )}
          {!creating && !selectedId && (
            <div className="card-surface">
              <Empty title="역할그룹을 선택하세요" message="왼쪽 목록에서 그룹을 고르거나 새 역할그룹을 만드세요." />
            </div>
          )}
        </div>
      </div>
    </div>
  );
}

function CreateGroup({ onCreated, onCancel }: { onCreated: (d: GroupDetail) => void; onCancel: () => void }) {
  const toast = useToast();
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [saving, setSaving] = useState(false);

  const submit = async () => {
    setSaving(true);
    try {
      onCreated(await api<GroupDetail>("/api/admin/groups", { method: "POST", body: { name, description } }));
    } catch (e) {
      toast(errText(e), "error");
    } finally {
      setSaving(false);
    }
  };

  return (
    <form
      className="card-surface panel"
      onSubmit={(e) => {
        e.preventDefault();
        void submit();
      }}
    >
      <div className="panel-head">
        <h2>새 역할그룹</h2>
      </div>
      <div>
        <label className="field-label">이름</label>
        <input className="text-input" value={name} onChange={(e) => setName(e.target.value)} maxLength={100} autoFocus placeholder="예: 운영팀" />
      </div>
      <div>
        <label className="field-label">설명</label>
        <textarea className="text-input" value={description} onChange={(e) => setDescription(e.target.value)} maxLength={500} />
      </div>
      <div className="save-row">
        <button type="button" className="btn md outline" onClick={onCancel}>
          취소
        </button>
        <button type="submit" className="btn md solid-primary" disabled={!name.trim() || saving}>
          만들기
        </button>
      </div>
    </form>
  );
}

function GroupPanel({ id, onChanged, onDeleted }: { id: number; onChanged: () => void; onDeleted: () => void }) {
  const toast = useToast();
  const catalog = useCatalog();
  const [detail, setDetail] = useState<GroupDetail | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [members, setMembers] = useState<UserRef[]>([]);
  const [grantDraft, setGrantDraft] = useState<Set<string>>(new Set());
  const [allUsers, setAllUsers] = useState<UserRow[]>([]);
  const [memberQ, setMemberQ] = useState("");
  const [saving, setSaving] = useState(false);

  const apply = (d: GroupDetail) => {
    setDetail(d);
    setName(d.name);
    setDescription(d.description ?? "");
    setMembers(d.members);
    setGrantDraft(new Set(d.grants.map((g) => grantKey(g.code, g.env))));
  };

  useEffect(() => {
    api<GroupDetail>(`/api/admin/groups/${id}`).then(apply).catch((e) => setError(errText(e)));
    api<UserRow[]>("/api/admin/users").then(setAllUsers).catch(() => setAllUsers([]));
  }, [id]);

  const candidates = useMemo(() => {
    const t = memberQ.trim().toLowerCase();
    if (!t) return [];
    const inGroup = new Set(members.map((m) => m.id));
    return allUsers
      .filter((u) => !inGroup.has(u.id))
      .filter((u) => [u.epid, u.loginId, u.name, u.deptName].some((v) => v?.toLowerCase().includes(t)))
      .slice(0, 8);
  }, [memberQ, allUsers, members]);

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

  const infoChanged = name.trim() !== detail.name || description.trim() !== (detail.description ?? "");
  const membersChanged = !sameSet(new Set(members.map((m) => m.id)), new Set(detail.members.map((m) => m.id)));
  const grantsChanged = !sameSet(grantDraft, new Set(detail.grants.map((g) => grantKey(g.code, g.env))));

  const run = async (fn: () => Promise<GroupDetail>, message: string) => {
    setSaving(true);
    try {
      apply(await fn());
      toast(message);
      onChanged();
    } catch (e) {
      toast(errText(e), "error");
    } finally {
      setSaving(false);
    }
  };

  const remove = async () => {
    if (!window.confirm(`역할그룹 '${detail.name}' 을 삭제할까요?\n멤버 ${detail.members.length}명의 소속과 그룹 권한 ${detail.grants.length}개가 함께 사라집니다.`)) return;
    setSaving(true);
    try {
      await api<void>(`/api/admin/groups/${id}`, { method: "DELETE" });
      toast(`역할그룹 '${detail.name}' 을 삭제했습니다.`);
      onDeleted();
    } catch (e) {
      toast(errText(e), "error");
      setSaving(false);
    }
  };

  return (
    <div className="card-surface panel">
      <div className="panel-head">
        <div>
          <h2>{detail.name}</h2>
          <div className="sub">
            수정 {fmtIso(detail.updatedAt)} · {detail.updatedBy}
          </div>
        </div>
        <button className="btn sm danger" onClick={() => void remove()} disabled={saving}>
          삭제
        </button>
      </div>

      <section>
        <div className="section-title">
          <h3>기본 정보</h3>
        </div>
        <div style={{ display: "grid", gap: 10 }}>
          <input className="text-input" value={name} onChange={(e) => setName(e.target.value)} maxLength={100} aria-label="이름" />
          <textarea className="text-input" value={description} onChange={(e) => setDescription(e.target.value)} maxLength={500} placeholder="설명" aria-label="설명" />
        </div>
        {infoChanged && (
          <div className="save-row">
            <button className="btn sm outline" onClick={() => apply(detail)}>
              되돌리기
            </button>
            <button
              className="btn sm solid-primary"
              disabled={!name.trim() || saving}
              onClick={() =>
                void run(() => api<GroupDetail>(`/api/admin/groups/${id}`, { method: "PUT", body: { name, description } }), "기본 정보를 저장했습니다.")
              }
            >
              저장
            </button>
          </div>
        )}
      </section>

      <section>
        <div className="section-title">
          <h3>멤버 {members.length}명</h3>
          <span className="hint">로그인했거나 사용자 화면에서 등록한 사람만 추가할 수 있습니다</span>
        </div>
        <div style={{ position: "relative", marginBottom: 8 }}>
          <label className="gnb-search" style={{ width: "100%", background: "#fff" }}>
            <IconSearch />
            <input value={memberQ} onChange={(e) => setMemberQ(e.target.value)} placeholder="추가할 사용자 검색 (EPID · Knox ID · 이름 · 부서)" />
          </label>
          {candidates.length > 0 && (
            <div className="combo-pop" style={{ position: "absolute", top: "calc(100% + 4px)", left: 0, right: 0, zIndex: 20, background: "#fff", border: "1px solid var(--gray-200)", borderRadius: 8, boxShadow: "var(--shadow-md)", padding: 4 }}>
              {candidates.map((u) => (
                <div
                  key={u.id}
                  className="lnb-item"
                  onClick={() => {
                    setMembers((m) => [...m, { id: u.id, epid: u.epid, loginId: u.loginId, name: u.name, deptName: u.deptName }]);
                    setMemberQ("");
                  }}
                >
                  <span className="label">
                    <PersonName name={u.name} loginId={u.loginId} epid={u.epid} />
                    {u.deptName && <span className="sub">{u.deptName}</span>}
                  </span>
                </div>
              ))}
            </div>
          )}
        </div>
        <div className="check-list">
          {members.length === 0 && <div className="empty">멤버가 없습니다.</div>}
          {members.map((m) => (
            <div key={m.id} style={{ display: "flex", alignItems: "center", gap: 8, padding: "4px 8px" }}>
              <span style={{ flex: 1, minWidth: 0, fontSize: 13 }}>
                <PersonName name={m.name} loginId={m.loginId} epid={m.epid} />
                {m.deptName && <span className="muted" style={{ fontSize: 12 }}> · {m.deptName}</span>}
              </span>
              <button className="icon-btn" style={{ width: 24, height: 24 }} title="빼기" onClick={() => setMembers((ms) => ms.filter((x) => x.id !== m.id))}>
                <IconX />
              </button>
            </div>
          ))}
        </div>
        {membersChanged && (
          <div className="save-row">
            <button className="btn sm outline" onClick={() => setMembers(detail.members)}>
              되돌리기
            </button>
            <button
              className="btn sm solid-primary"
              disabled={saving}
              onClick={() =>
                void run(
                  () => api<GroupDetail>(`/api/admin/groups/${id}/members`, { method: "PUT", body: { userIds: members.map((m) => m.id) } }),
                  "멤버를 저장했습니다.",
                )
              }
            >
              멤버 저장
            </button>
          </div>
        )}
      </section>

      <section>
        <div className="section-title">
          <h3>그룹 권한</h3>
          <span className="hint">{grantDraft.size}개 선택</span>
        </div>
        <PermissionMatrix
          mode="edit"
          permissions={catalog.permissions}
          envs={catalog.envs}
          selected={grantDraft}
          disabled={saving}
          onToggle={(g: Grant) =>
            setGrantDraft((s) => {
              const n = new Set(s);
              const k = grantKey(g.code, g.env);
              if (n.has(k)) n.delete(k);
              else n.add(k);
              return n;
            })
          }
        />
        {grantsChanged && (
          <div className="save-row">
            <button className="btn sm outline" onClick={() => setGrantDraft(new Set(detail.grants.map((g) => grantKey(g.code, g.env))))}>
              되돌리기
            </button>
            <button
              className="btn sm solid-primary"
              disabled={saving}
              onClick={() =>
                void run(
                  () =>
                    api<GroupDetail>(`/api/admin/groups/${id}/permissions`, {
                      method: "PUT",
                      body: {
                        grants: [...grantDraft].map((k) => {
                          const [code, env] = k.split("@");
                          return { code, env };
                        }),
                      },
                    }),
                  "그룹 권한을 저장했습니다.",
                )
              }
            >
              권한 저장
            </button>
          </div>
        )}
      </section>
    </div>
  );
}

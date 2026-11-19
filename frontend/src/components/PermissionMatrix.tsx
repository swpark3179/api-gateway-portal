import { Fragment } from "react";
import { grantKey } from "../lib/format";
import type { EffectiveGrant, EnvInfo, Grant, PermissionInfo, PermissionSource } from "../lib/types";
import { IconCheck } from "./Icons";

/**
 * 관리기능 권한 × 환경(개발/운영) 표.
 *
 * - edit: 체크박스로 부여/해제. `inherited` 를 주면 그룹 등 다른 경로로 이미 가진 권한을 표시한다.
 * - view: 가진 권한에 ✓ 와 출처(직접 부여 / 그룹명 / 관리자)를 보여 준다.
 */
interface Props {
  permissions: PermissionInfo[];
  envs: EnvInfo[];
  mode: "edit" | "view";
  selected?: Set<string>;
  onToggle?: (grant: Grant) => void;
  /** key(code@env) → 출처 목록 */
  effective?: Map<string, PermissionSource[]>;
  /** edit 모드에서 출처 중 이 type 은 '다른 경로' 표시에서 뺀다 (예: 개인 권한 편집 시 USER) */
  excludeSourceType?: PermissionSource["type"];
  disabled?: boolean;
}

export function toEffectiveMap(grants: EffectiveGrant[]): Map<string, PermissionSource[]> {
  return new Map(grants.map((g) => [grantKey(g.code, g.env), g.sources]));
}

function sourceText(sources: PermissionSource[]): string {
  return sources.map((s) => (s.type === "GROUP" ? s.name : s.type === "ADMIN" ? "관리자" : "직접")).join(", ");
}

export default function PermissionMatrix({
  permissions,
  envs,
  mode,
  selected,
  onToggle,
  effective,
  excludeSourceType,
  disabled,
}: Props) {
  const categories: string[] = [];
  for (const p of permissions) if (!categories.includes(p.category)) categories.push(p.category);

  return (
    <table className="perm-table">
      <thead>
        <tr>
          <th>기능</th>
          {envs.map((e) => (
            <th key={e.env} className="env">
              {e.label}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {categories.map((cat) => (
          <Fragment key={cat}>
            <tr className="cat">
              <td colSpan={envs.length + 1}>{cat}</td>
            </tr>
            {permissions
              .filter((p) => p.category === cat)
              .map((p) => (
                <tr key={p.code}>
                  <td title={p.code}>
                    {p.label}
                    {!p.enforced && (
                      <span className="badge neutral" style={{ marginLeft: 6 }} title="해당 기능이 아직 포털에 없어 부여 내역만 저장합니다">
                        미적용
                      </span>
                    )}
                    <span className="desc">{p.description}</span>
                  </td>
                  {envs.map((e) => {
                    const key = grantKey(p.code, e.env);
                    const sources = effective?.get(key) ?? [];
                    if (mode === "view") {
                      return (
                        <td key={e.env} className="env" title={sources.length ? sourceText(sources) : undefined}>
                          {sources.length ? (
                            <>
                              <span className="perm-dot">
                                <IconCheck />
                              </span>
                              <span className="perm-src">{sourceText(sources)}</span>
                            </>
                          ) : (
                            <span className="perm-none">—</span>
                          )}
                        </td>
                      );
                    }
                    const other = sources.filter((s) => s.type !== excludeSourceType);
                    return (
                      <td key={e.env} className="env">
                        <input
                          type="checkbox"
                          aria-label={`${p.label} · ${e.label}`}
                          checked={selected?.has(key) ?? false}
                          disabled={disabled}
                          onChange={() => onToggle?.({ code: p.code, env: e.env })}
                        />
                        {other.length > 0 && (
                          <span className="inherited" title={`다른 경로로 이미 보유: ${sourceText(other)}`}>
                            {sourceText(other)}
                          </span>
                        )}
                      </td>
                    );
                  })}
                </tr>
              ))}
          </Fragment>
        ))}
      </tbody>
    </table>
  );
}

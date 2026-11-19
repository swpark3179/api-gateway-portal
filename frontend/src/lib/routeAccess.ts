import type { RouteSummary } from "./types";

/**
 * Consumer 가 호출할 수 있는 Route — 게이트웨이 shi-auth 규칙: Route 의 허용 그룹과 Consumer 의 권한그룹이 하나라도 겹치면 통과.
 * Consumer 상세의 'Route' 탭과 Route 목록의 Consumer 조건이 같은 결과를 내도록 이 함수 하나를 쓴다.
 *
 * 권한 검사(shi-auth)가 없는 Route(전체 허용)는 그룹과 관계없이 호출할 수 있으므로 '권한그룹으로 허용된 Route' 에는 넣지 않는다.
 */
export function routesForGroups(routes: RouteSummary[], groups: string[]): RouteSummary[] {
  if (groups.length === 0) return [];
  return routes.filter((r) => r.hasAuth && r.groups.some((g) => groups.includes(g)));
}

/** Route 와 Consumer 가 겹치는 그룹 */
export const sharedGroups = (r: RouteSummary, groups: string[]) => r.groups.filter((g) => groups.includes(g));

-- Route 권한 세분화: ROUTE_WRITE(등록·수정) → ROUTE_CREATE(등록) + ROUTE_WRITE(수정)
-- 지금 ROUTE_WRITE 를 가진 사용자·역할그룹은 할 수 있던 일이 바뀌지 않도록 ROUTE_CREATE 도 함께 받는다.
-- (부여 시각·부여자는 원래 행 그대로 — 관리자가 필요 없는 쪽을 빼면 된다)
insert into user_permission (user_id, permission_code, env, granted_at, granted_by)
select p.user_id, 'ROUTE_CREATE', p.env, p.granted_at, p.granted_by
from user_permission p
where p.permission_code = 'ROUTE_WRITE'
  and not exists (select 1 from user_permission q
                  where q.user_id = p.user_id and q.permission_code = 'ROUTE_CREATE' and q.env = p.env);

insert into group_permission (group_id, permission_code, env, granted_at, granted_by)
select p.group_id, 'ROUTE_CREATE', p.env, p.granted_at, p.granted_by
from group_permission p
where p.permission_code = 'ROUTE_WRITE'
  and not exists (select 1 from group_permission q
                  where q.group_id = p.group_id and q.permission_code = 'ROUTE_CREATE' and q.env = p.env);

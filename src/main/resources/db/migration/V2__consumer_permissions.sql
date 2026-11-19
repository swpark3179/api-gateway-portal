-- Consumer 권한 세분화: CONSUMER_CREDENTIAL(인증정보 조회·JWT 발급) → CONSUMER_TOKEN(토큰 재발급)
-- 상세조회(CONSUMER_VIEW)는 새로 생긴 권한이라 관리자가 따로 부여해야 한다.
update user_permission  set permission_code = 'CONSUMER_TOKEN' where permission_code = 'CONSUMER_CREDENTIAL';
update group_permission set permission_code = 'CONSUMER_TOKEN' where permission_code = 'CONSUMER_CREDENTIAL';

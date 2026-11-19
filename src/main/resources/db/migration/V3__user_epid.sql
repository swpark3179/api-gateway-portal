-- 사용자 등록 기준을 Knox ID(메일 앞부분)에서 EPID(EP_USERID, Knox 사용자 고유 ID)로 바꾼다.
--   메일 주소는 @ 뒤 도메인이 다른 사람이 있어 사람을 가리키는 키로 쓰기 어렵다.
-- 관리자가 EPID 로 미리 등록하면 아직 Knox ID 를 모르므로 login_id 는 비어 있을 수 있다 (첫 로그인 때 채운다).
-- 이미 Knox ID 로 등록된 예전 사용자(epid 가 빈 행)는 다음 로그인 때 EPID 가 채워진다.

alter table portal_user add column epid varchar(64);
alter table portal_user alter column login_id set null;
create unique index uk_portal_user_epid on portal_user (epid);

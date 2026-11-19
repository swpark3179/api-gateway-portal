package com.shi.apigw.portal.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shi.apigw.portal.access.AccessViews.EffectiveGrant;
import com.shi.apigw.portal.access.AccessViews.EffectivePermissions;
import com.shi.apigw.portal.access.AccessViews.GroupDetail;
import com.shi.apigw.portal.access.AccessViews.UserRow;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.gateway.GatewayEnv;
import com.shi.apigw.portal.sso.SsoUser;
import com.shi.apigw.portal.web.ApiException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("mock")
@Transactional
class AccessServiceTest {

    @Autowired
    UserAccountService users;
    @Autowired
    RoleGroupService groups;
    @Autowired
    AccessService access;
    @Autowired
    AuditService audit;
    @Autowired
    PortalUserRepository userRepository;

    static final Grant CW_DEV = new Grant(PermissionCode.CONSUMER_WRITE, GatewayEnv.DEV);
    static final Grant CW_PROD = new Grant(PermissionCode.CONSUMER_WRITE, GatewayEnv.PROD);
    static final Grant RV_DEV = new Grant(PermissionCode.ROUTE_VIEW, GatewayEnv.DEV);
    static final Grant RD_PROD = new Grant(PermissionCode.ROUTE_DELETE, GatewayEnv.PROD);

    PortalUser login(String loginId, String name) {
        return users.recordLogin(new SsoUser(Map.of(SsoUser.EP_LOGINID, loginId, SsoUser.EP_USERNAME, name,
                SsoUser.EP_SABUN, "123", "EP_DEPTNAME", "개발팀"), Instant.now()));
    }

    @Test
    @DisplayName("로그인하면 사용자 행을 만들고, 다시 로그인하면 Knox 정보로 갱신한다 (Knox ID 는 소문자)")
    void recordLoginUpserts() {
        PortalUser first = login("Kim.User", "김사용");
        PortalUser again = users.recordLogin(new SsoUser(Map.of(SsoUser.EP_LOGINID, "kim.user",
                SsoUser.EP_USERNAME, "김사용(개명)", "EP_DEPTNAME", ""), Instant.now()));

        assertThat(again.getId()).isEqualTo(first.getId());
        assertThat(again.getLoginId()).isEqualTo("kim.user");
        assertThat(again.getName()).isEqualTo("김사용(개명)");
        assertThat(again.getDeptName()).isEqualTo("개발팀"); // 빈 값은 기존 값을 지우지 않는다
        assertThat(again.getFirstLoginAt()).isNotNull();
        assertThat(again.getCreatedBy()).isEqualTo("sso");
    }

    @Test
    @DisplayName("유효 권한 = 개인 부여 ∪ 소속 그룹 부여, 출처를 함께 보여 준다. 환경은 따로 센다")
    void effectiveIsUnionWithSources() {
        PortalUser u = login("lee.user", "이사용");
        GroupDetail ops = groups.create("운영팀", "운영 담당", "mock.user");
        GroupDetail dev = groups.create("개발팀", null, "mock.user");
        groups.setPermissions(ops.id(), List.of(CW_PROD, RD_PROD), "mock.user");
        groups.setPermissions(dev.id(), List.of(CW_DEV, RV_DEV), "mock.user");
        users.setGroups(u.getId(), List.of(ops.id(), dev.id()), "mock.user");
        users.setPermissions(u.getId(), List.of(CW_DEV), "mock.user");

        EffectivePermissions e = access.effective(u);

        assertThat(e.admin()).isFalse();
        assertThat(e.grants()).extracting(g -> new Grant(g.code(), g.env()))
                .containsExactly(CW_DEV, CW_PROD, RV_DEV, RD_PROD); // 카탈로그 순 → 환경 순
        EffectiveGrant cwDev = e.grants().get(0);
        assertThat(cwDev.sources()).extracting(AccessViews.PermissionSource::type, AccessViews.PermissionSource::name)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("USER", "직접 부여"),
                        org.assertj.core.groups.Tuple.tuple("GROUP", "개발팀"));

        PortalPrincipal p = new PortalPrincipal(u.getId(), u.getLoginId(), null, null, null, false, Instant.now());
        assertThat(access.hasPermission(p, PermissionCode.CONSUMER_WRITE, GatewayEnv.PROD)).isTrue();
        assertThat(access.hasPermission(p, PermissionCode.ROUTE_VIEW, GatewayEnv.PROD)).isFalse();
    }

    @Test
    @DisplayName("설정 관리자는 모든 권한을 가진다")
    void adminHasEverything() {
        PortalUser admin = login("mock.user", "홍길동");

        EffectivePermissions e = access.effective(admin);

        assertThat(e.admin()).isTrue();
        assertThat(e.grants()).hasSize(PermissionCode.values().length * GatewayEnv.values().length);
    }

    @Test
    @DisplayName("그룹에서 빠지거나 그룹이 삭제되면 그 그룹의 권한이 사라진다")
    void removingMembershipOrGroupRevokes() {
        PortalUser u = login("park.user", "박사용");
        GroupDetail g = groups.create("임시", null, "mock.user");
        groups.setPermissions(g.id(), List.of(CW_DEV), "mock.user");
        groups.setMembers(g.id(), List.of(u.getId()), "mock.user");
        assertThat(access.effective(u).grants()).hasSize(1);

        groups.setMembers(g.id(), List.of(), "mock.user");
        assertThat(access.effective(u).grants()).isEmpty();

        groups.setMembers(g.id(), List.of(u.getId()), "mock.user");
        groups.delete(g.id(), "mock.user");
        assertThat(access.effective(u).grants()).isEmpty();
        assertThat(users.detail(u.getId()).groups()).isEmpty();
    }

    @Test
    @DisplayName("권한을 다시 지정하면 바뀐 것만 반영하고, 변경 이력을 남긴다")
    void setPermissionsDiffAndAudit() {
        PortalUser u = login("choi.user", "최사용");
        users.setPermissions(u.getId(), List.of(CW_DEV, RV_DEV), "mock.user");
        users.setPermissions(u.getId(), List.of(RV_DEV, RD_PROD, RD_PROD), "mock.user");
        users.setPermissions(u.getId(), List.of(RV_DEV, RD_PROD), "mock.user"); // 변화 없음 → 이력 없음

        assertThat(users.detail(u.getId()).grants()).containsExactly(RV_DEV, RD_PROD);
        List<AccessViews.AuditRow> rows = audit.recent(10).stream()
                .filter(r -> r.target().equals("user:choi.user")).toList();
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).detail()).isEqualTo("추가: ROUTE_DELETE@prod / 제거: CONSUMER_WRITE@dev");
    }

    PortalUser loginAs(String epid, String loginId, String name) {
        return users.recordLogin(new SsoUser(Map.of(SsoUser.EP_USERID, epid, SsoUser.EP_LOGINID, loginId,
                SsoUser.EP_USERNAME, name), Instant.now()));
    }

    @Test
    @DisplayName("사전 등록: EPID(대문자) 형식 검사, 중복 거부. 첫 로그인 때 같은 행에 Knox ID 가 채워진다")
    void preRegister() {
        UserRow row = users.register("  d000000000000new0001 ", "신규(가칭)", "mock.user");
        assertThat(row.epid()).isEqualTo("D000000000000NEW0001");
        assertThat(row.loginId()).isNull();
        assertThat(row.name()).isEqualTo("신규(가칭)");
        assertThat(row.registered()).isTrue();

        assertThatThrownBy(() -> users.register("D000000000000NEW0001", null, "mock.user"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.error()).isEqualTo("CONFLICT"));
        assertThatThrownBy(() -> users.register("bad id@x", null, "mock.user"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.error()).isEqualTo("BAD_REQUEST"));

        assertThat(users.isRegistered("D000000000000NEW0001", "new.person")).isTrue();
        // 메일 도메인이 다른 사람(Knox ID 가 같아 보여도)은 EPID 가 다르면 다른 사람이다
        assertThat(users.isRegistered("D000000000000OTHER01", "new.person")).isFalse();

        PortalUser logged = loginAs("D000000000000NEW0001", "new.person", "신규");
        assertThat(logged.getId()).isEqualTo(row.id());
        assertThat(logged.getCreatedBy()).isEqualTo("mock.user");
        assertThat(logged.getLoginId()).isEqualTo("new.person");
        assertThat(logged.getName()).isEqualTo("신규");
        assertThat(userRepository.findByEpid("D000000000000NEW0001")).get()
                .extracting(PortalUser::getFirstLoginAt).isNotNull();
    }

    @Test
    @DisplayName("EPID 도입 전 Knox ID 로만 등록된 행은 첫 로그인 때 EPID 가 채워진다. 이미 EPID 가 있는 행은 Knox ID 로 가로채지 않는다")
    void legacyRowGetsEpid() {
        PortalUser legacy = userRepository.save(new PortalUser(null, "old.user", Instant.now(), "mock.user"));
        assertThat(users.isRegistered("D000000000000OLD0001", "old.user")).isTrue();
        PortalUser logged = loginAs("D000000000000OLD0001", "old.user", "예전사용자");
        assertThat(logged.getId()).isEqualTo(legacy.getId());
        assertThat(logged.getEpid()).isEqualTo("D000000000000OLD0001");

        // 같은 Knox ID 로 다른 EPID 가 들어오면 등록된 사람이 아니다
        assertThat(users.isRegistered("D000000000000OLD0002", "old.user")).isFalse();
    }

    @Test
    @DisplayName("그룹 이름은 대소문자 무시 중복 금지, 존재하지 않는 그룹/사용자 지정은 거부")
    void groupValidation() {
        groups.create("QA팀", null, "mock.user");
        assertThatThrownBy(() -> groups.create("qa팀", null, "mock.user")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> groups.create("  ", null, "mock.user")).isInstanceOf(ApiException.class);

        PortalUser u = login("jung.user", "정사용");
        assertThatThrownBy(() -> users.setGroups(u.getId(), List.of(99999L), "mock.user")).isInstanceOf(ApiException.class);
        GroupDetail g = groups.create("빈그룹", null, "mock.user");
        assertThatThrownBy(() -> groups.setMembers(g.id(), List.of(99999L), "mock.user")).isInstanceOf(ApiException.class);
    }
}

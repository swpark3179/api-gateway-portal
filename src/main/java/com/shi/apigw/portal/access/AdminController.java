package com.shi.apigw.portal.access;

import com.shi.apigw.portal.access.AccessViews.AuditRow;
import com.shi.apigw.portal.access.AccessViews.Catalog;
import com.shi.apigw.portal.access.AccessViews.EnvInfo;
import com.shi.apigw.portal.access.AccessViews.GrantsRequest;
import com.shi.apigw.portal.access.AccessViews.GroupDetail;
import com.shi.apigw.portal.access.AccessViews.GroupMembersRequest;
import com.shi.apigw.portal.access.AccessViews.GroupRequest;
import com.shi.apigw.portal.access.AccessViews.GroupRow;
import com.shi.apigw.portal.access.AccessViews.PermissionInfo;
import com.shi.apigw.portal.access.AccessViews.RegisterUserRequest;
import com.shi.apigw.portal.access.AccessViews.UserDetail;
import com.shi.apigw.portal.access.AccessViews.UserGroupsRequest;
import com.shi.apigw.portal.access.AccessViews.UserRow;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.gateway.GatewayEnv;
import com.shi.apigw.portal.gateway.GatewayProperties;
import java.util.Arrays;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 API. {@code /api/admin/**} 는 SecurityConfig 에서 ROLE_ADMIN(설정 관리자)만 통과시킨다.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final UserAccountService userService;
    private final RoleGroupService groupService;
    private final AuditService auditService;
    private final GatewayProperties gatewayProperties;

    public AdminController(UserAccountService userService, RoleGroupService groupService,
                           AuditService auditService, GatewayProperties gatewayProperties) {
        this.userService = userService;
        this.groupService = groupService;
        this.auditService = auditService;
        this.gatewayProperties = gatewayProperties;
    }

    // ── 권한 카탈로그 ────────────────────────────────────────────

    @GetMapping("/permissions")
    public Catalog catalog() {
        return new Catalog(
                Arrays.stream(PermissionCode.values()).map(PermissionInfo::of).toList(),
                Arrays.stream(GatewayEnv.values()).map(e -> new EnvInfo(e, gatewayProperties.label(e))).toList());
    }

    // ── 사용자 ──────────────────────────────────────────────────

    @GetMapping("/users")
    public List<UserRow> users(@RequestParam(name = "q", required = false) String q) {
        return userService.list(q);
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public UserRow register(@RequestBody RegisterUserRequest body, @AuthenticationPrincipal PortalPrincipal me) {
        return userService.register(body == null ? null : body.epid(), body == null ? null : body.name(), me.loginId());
    }

    @GetMapping("/users/{id}")
    public UserDetail user(@PathVariable("id") Long id) {
        return userService.detail(id);
    }

    @DeleteMapping("/users/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteUser(@PathVariable("id") Long id, @AuthenticationPrincipal PortalPrincipal me) {
        userService.delete(id, me.userId(), me.loginId());
    }

    @PutMapping("/users/{id}/groups")
    public UserDetail setUserGroups(@PathVariable("id") Long id, @RequestBody UserGroupsRequest body,
                                    @AuthenticationPrincipal PortalPrincipal me) {
        return userService.setGroups(id, body == null ? null : body.groupIds(), me.loginId());
    }

    @PutMapping("/users/{id}/permissions")
    public UserDetail setUserPermissions(@PathVariable("id") Long id, @RequestBody GrantsRequest body,
                                         @AuthenticationPrincipal PortalPrincipal me) {
        return userService.setPermissions(id, body == null ? null : body.grants(), me.loginId());
    }

    // ── 역할그룹 ────────────────────────────────────────────────

    @GetMapping("/groups")
    public List<GroupRow> groups() {
        return groupService.list();
    }

    @PostMapping("/groups")
    @ResponseStatus(HttpStatus.CREATED)
    public GroupDetail createGroup(@RequestBody GroupRequest body, @AuthenticationPrincipal PortalPrincipal me) {
        return groupService.create(body == null ? null : body.name(), body == null ? null : body.description(),
                me.loginId());
    }

    @GetMapping("/groups/{id}")
    public GroupDetail group(@PathVariable("id") Long id) {
        return groupService.detail(id);
    }

    @PutMapping("/groups/{id}")
    public GroupDetail updateGroup(@PathVariable("id") Long id, @RequestBody GroupRequest body,
                                   @AuthenticationPrincipal PortalPrincipal me) {
        return groupService.update(id, body == null ? null : body.name(), body == null ? null : body.description(),
                me.loginId());
    }

    @DeleteMapping("/groups/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteGroup(@PathVariable("id") Long id, @AuthenticationPrincipal PortalPrincipal me) {
        groupService.delete(id, me.loginId());
    }

    @PutMapping("/groups/{id}/members")
    public GroupDetail setGroupMembers(@PathVariable("id") Long id, @RequestBody GroupMembersRequest body,
                                       @AuthenticationPrincipal PortalPrincipal me) {
        return groupService.setMembers(id, body == null ? null : body.userIds(), me.loginId());
    }

    @PutMapping("/groups/{id}/permissions")
    public GroupDetail setGroupPermissions(@PathVariable("id") Long id, @RequestBody GrantsRequest body,
                                           @AuthenticationPrincipal PortalPrincipal me) {
        return groupService.setPermissions(id, body == null ? null : body.grants(), me.loginId());
    }

    // ── 이력 ────────────────────────────────────────────────────

    @GetMapping("/audit")
    public List<AuditRow> audit(@RequestParam(name = "limit", defaultValue = "200") int limit) {
        return auditService.recent(limit);
    }
}

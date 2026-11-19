package com.shi.apigw.portal.access;

import com.shi.apigw.portal.access.AccessViews.GroupDetail;
import com.shi.apigw.portal.access.AccessViews.GroupRow;
import com.shi.apigw.portal.access.AccessViews.UserRef;
import com.shi.apigw.portal.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 역할그룹: 생성·수정·삭제, 멤버 지정, 그룹 권한 지정. */
@Service
@Transactional
public class RoleGroupService {

    private static final int NAME_MAX = 100;
    private static final int DESC_MAX = 500;

    private final RoleGroupRepository groups;
    private final RoleGroupMemberRepository members;
    private final GroupPermissionRepository groupPermissions;
    private final PortalUserRepository users;
    private final AuditService audit;
    private final Clock clock;

    public RoleGroupService(RoleGroupRepository groups, RoleGroupMemberRepository members,
                            GroupPermissionRepository groupPermissions, PortalUserRepository users,
                            AuditService audit, Clock clock) {
        this.groups = groups;
        this.members = members;
        this.groupPermissions = groupPermissions;
        this.users = users;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<GroupRow> list() {
        Map<Long, Long> memberCounts = members.findAll().stream()
                .collect(Collectors.groupingBy(RoleGroupMember::getGroupId, Collectors.counting()));
        Map<Long, Long> grantCounts = groupPermissions.findAll().stream()
                .filter(p -> AccessService.toGrant(p.getPermissionCode(), p.getEnv()).isPresent())
                .collect(Collectors.groupingBy(GroupPermission::getGroupId, Collectors.counting()));
        return groups.findAllByOrderByNameAsc().stream()
                .map(g -> new GroupRow(g.getId(), g.getName(), g.getDescription(),
                        memberCounts.getOrDefault(g.getId(), 0L).intValue(),
                        grantCounts.getOrDefault(g.getId(), 0L).intValue(),
                        g.getUpdatedAt(), g.getUpdatedBy()))
                .toList();
    }

    @Transactional(readOnly = true)
    public GroupDetail detail(Long id) {
        RoleGroup g = require(id);
        List<Long> userIds = members.findByGroupId(id).stream().map(RoleGroupMember::getUserId).toList();
        List<UserRef> memberRefs = users.findAllById(userIds).stream()
                .sorted(Comparator.comparing(PortalUser::getLoginId))
                .map(UserRef::of)
                .toList();
        return new GroupDetail(g.getId(), g.getName(), g.getDescription(), g.getCreatedAt(), g.getCreatedBy(),
                g.getUpdatedAt(), g.getUpdatedBy(), memberRefs, grants(id));
    }

    public GroupDetail create(String rawName, String rawDescription, String actor) {
        String name = name(rawName);
        String description = description(rawDescription);
        if (groups.findByNameIgnoreCase(name).isPresent()) {
            throw ApiException.conflict("같은 이름의 역할그룹이 이미 있습니다: " + name);
        }
        RoleGroup g = groups.save(new RoleGroup(name, description, clock.instant(), actor));
        audit.record(actor, "GROUP_CREATE", "group:" + name, description);
        return detail(g.getId());
    }

    public GroupDetail update(Long id, String rawName, String rawDescription, String actor) {
        RoleGroup g = require(id);
        String name = name(rawName);
        String description = description(rawDescription);
        groups.findByNameIgnoreCase(name)
                .filter(other -> !other.getId().equals(id))
                .ifPresent(other -> {
                    throw ApiException.conflict("같은 이름의 역할그룹이 이미 있습니다: " + name);
                });
        List<String> changes = new ArrayList<>();
        if (!g.getName().equals(name)) {
            changes.add("이름: " + g.getName() + " → " + name);
        }
        if (!Objects.equals(g.getDescription(), description)) {
            changes.add("설명 변경");
        }
        if (!changes.isEmpty()) {
            g.update(name, description, clock.instant(), actor);
            audit.record(actor, "GROUP_UPDATE", "group:" + name, String.join(" / ", changes));
        }
        return detail(id);
    }

    public void delete(Long id, String actor) {
        RoleGroup g = require(id);
        List<RoleGroupMember> ms = members.findByGroupId(id);
        List<GroupPermission> ps = groupPermissions.findByGroupId(id);
        members.deleteAll(ms);
        groupPermissions.deleteAll(ps);
        groups.delete(g);
        audit.record(actor, "GROUP_DELETE", "group:" + g.getName(),
                "멤버 " + ms.size() + "명, 권한 " + ps.size() + "개와 함께 삭제");
    }

    /** 그룹 멤버를 주어진 사용자 목록으로 바꾼다. */
    public GroupDetail setMembers(Long id, List<Long> userIds, String actor) {
        RoleGroup g = require(id);
        Set<Long> want = new LinkedHashSet<>(userIds == null ? List.of() : userIds);
        want.remove(null);
        Map<Long, PortalUser> found = users.findAllById(want).stream()
                .collect(Collectors.toMap(PortalUser::getId, Function.identity()));
        if (found.size() != want.size()) {
            throw ApiException.badRequest("존재하지 않는 사용자가 포함되어 있습니다.");
        }
        List<RoleGroupMember> current = members.findByGroupId(id);
        Set<Long> have = current.stream().map(RoleGroupMember::getUserId).collect(Collectors.toSet());

        members.deleteAll(current.stream().filter(m -> !want.contains(m.getUserId())).toList());
        Instant now = clock.instant();
        for (Long uid : want) {
            if (!have.contains(uid)) {
                members.save(new RoleGroupMember(id, uid, now, actor));
            }
        }
        Set<Long> all = new LinkedHashSet<>(have);
        all.addAll(want);
        Map<Long, String> loginIds = users.findAllById(all).stream()
                .collect(Collectors.toMap(PortalUser::getId, PortalUser::displayId));
        String detail = AuditService.diff(
                have.stream().map(loginIds::get).filter(Objects::nonNull).toList(),
                want.stream().map(loginIds::get).filter(Objects::nonNull).toList());
        if (detail != null) {
            g.touch(now, actor);
            audit.record(actor, "GROUP_MEMBERS_SET", "group:" + g.getName(), detail);
        }
        return detail(id);
    }

    /** 그룹 권한을 주어진 목록으로 바꾼다. */
    public GroupDetail setPermissions(Long id, List<Grant> grants, String actor) {
        RoleGroup g = require(id);
        Set<Grant> want = UserAccountService.validGrants(grants);
        Set<Grant> before = new LinkedHashSet<>();
        List<GroupPermission> toRemove = new ArrayList<>();
        for (GroupPermission p : groupPermissions.findByGroupId(id)) {
            var grant = AccessService.toGrant(p.getPermissionCode(), p.getEnv());
            grant.ifPresent(before::add);
            if (grant.isEmpty() || !want.contains(grant.get())) {
                toRemove.add(p);
            }
        }
        groupPermissions.deleteAll(toRemove);
        Instant now = clock.instant();
        for (Grant grant : want) {
            if (!before.contains(grant)) {
                groupPermissions.save(new GroupPermission(id, grant, now, actor));
            }
        }
        String detail = AuditService.diff(UserAccountService.strings(before), UserAccountService.strings(want));
        if (detail != null) {
            g.touch(now, actor);
            audit.record(actor, "GROUP_PERMISSIONS_SET", "group:" + g.getName(), detail);
        }
        return detail(id);
    }

    // ------------------------------------------------------------------------------------------

    private RoleGroup require(Long id) {
        return groups.findById(id).orElseThrow(() -> ApiException.notFound("역할그룹을 찾을 수 없습니다."));
    }

    private List<Grant> grants(Long groupId) {
        return AccessService.toGrants(groupPermissions.findByGroupId(groupId).stream()
                .map(p -> new String[]{p.getPermissionCode(), p.getEnv()})
                .toList());
    }

    private static String name(String raw) {
        String n = raw == null ? "" : raw.trim();
        if (n.isEmpty()) {
            throw ApiException.badRequest("역할그룹 이름을 입력하세요.");
        }
        if (n.length() > NAME_MAX) {
            throw ApiException.badRequest("역할그룹 이름은 " + NAME_MAX + "자 이하로 입력하세요.");
        }
        return n;
    }

    private static String description(String raw) {
        String d = raw == null ? "" : raw.trim();
        if (d.length() > DESC_MAX) {
            throw ApiException.badRequest("설명은 " + DESC_MAX + "자 이하로 입력하세요.");
        }
        return d.isEmpty() ? null : d;
    }
}

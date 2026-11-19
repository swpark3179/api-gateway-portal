package com.shi.apigw.portal.access;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GroupPermissionRepository extends JpaRepository<GroupPermission, GroupPermission.Key> {

    List<GroupPermission> findByGroupId(Long groupId);

    List<GroupPermission> findByGroupIdIn(Collection<Long> groupIds);
}

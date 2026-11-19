package com.shi.apigw.portal.access;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoleGroupMemberRepository extends JpaRepository<RoleGroupMember, RoleGroupMember.Key> {

    List<RoleGroupMember> findByUserId(Long userId);

    List<RoleGroupMember> findByGroupId(Long groupId);
}

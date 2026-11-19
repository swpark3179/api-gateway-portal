package com.shi.apigw.portal.access;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserPermissionRepository extends JpaRepository<UserPermission, UserPermission.Key> {

    List<UserPermission> findByUserId(Long userId);
}

package com.shi.apigw.portal.access;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoleGroupRepository extends JpaRepository<RoleGroup, Long> {

    Optional<RoleGroup> findByNameIgnoreCase(String name);

    List<RoleGroup> findAllByOrderByNameAsc();
}

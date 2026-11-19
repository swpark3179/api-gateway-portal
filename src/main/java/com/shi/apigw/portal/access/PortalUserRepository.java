package com.shi.apigw.portal.access;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PortalUserRepository extends JpaRepository<PortalUser, Long> {

    Optional<PortalUser> findByLoginId(String loginId);

    Optional<PortalUser> findByEpid(String epid);

    /** EPID · Knox ID · 이름 · 부서 · 사번 · 메일 부분 일치. {@code q} 는 소문자로 넘긴다. */
    @Query("""
            select u from PortalUser u
             where lower(coalesce(u.loginId, '')) like concat('%', :q, '%')
                or lower(coalesce(u.epid, '')) like concat('%', :q, '%')
                or lower(coalesce(u.name, '')) like concat('%', :q, '%')
                or lower(coalesce(u.deptName, '')) like concat('%', :q, '%')
                or lower(coalesce(u.sabun, '')) like concat('%', :q, '%')
                or lower(coalesce(u.email, '')) like concat('%', :q, '%')
             order by u.loginId
            """)
    List<PortalUser> search(@Param("q") String q);

    List<PortalUser> findAllByOrderByLoginIdAsc();
}

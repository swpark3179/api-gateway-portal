package com.shi.apigw.portal.wiki;

import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WikiLogRepository extends JpaRepository<WikiLog, Long> {

    List<WikiLog> findAllByOrderByCreatedAtDescIdDesc(Pageable page);
}

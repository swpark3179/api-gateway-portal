package com.shi.apigw.portal.wiki;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WikiPageRepository extends JpaRepository<WikiPage, Long> {

    Optional<WikiPage> findBySlug(String slug);

    boolean existsBySlug(String slug);
}

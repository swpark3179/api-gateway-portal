package com.shi.apigw.portal.wiki;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WikiRawRepository extends JpaRepository<WikiRaw, Long> {

    Optional<WikiRaw> findBySha256(String sha256);
}

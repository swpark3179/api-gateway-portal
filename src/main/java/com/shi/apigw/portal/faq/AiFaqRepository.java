package com.shi.apigw.portal.faq;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AiFaqRepository extends JpaRepository<AiFaq, Long> {

    List<AiFaq> findAllByOrderByCreatedAtDesc();
}

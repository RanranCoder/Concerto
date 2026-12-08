package com.pams.module.content.repository;

import com.pams.module.content.entity.News;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;

public interface NewsRepository extends JpaRepository<News, Long>,
        JpaSpecificationExecutor<News> {
    Optional<News> findByIdAndOrgId(Long id, Long orgId);
}

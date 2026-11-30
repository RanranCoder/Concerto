package com.pams.module.knowledge.service;

import com.pams.config.SqlDialect;
import com.pams.module.knowledge.retriever.KnowledgeSearchMode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Checks the PostgreSQL search indexes provisioned by Flyway. */
@Slf4j
@Component
public class KnowledgeIndexInitializer implements ApplicationRunner {

    private final JdbcTemplate jdbc;
    private final KnowledgeSearchMode mode;

    public KnowledgeIndexInitializer(JdbcTemplate jdbc, KnowledgeSearchMode mode) {
        this.jdbc = jdbc;
        this.mode = mode;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            if (!SqlDialect.postgresql(jdbc)) {
                mode.markDegraded("当前测试数据库使用 LIKE 检索");
                return;
            }
            int indexes = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM pg_index i
                    JOIN pg_class c ON c.oid=i.indexrelid
                    JOIN pg_namespace n ON n.oid=c.relnamespace
                    WHERE n.nspname='pams' AND i.indisvalid
                      AND c.relname IN ('idx_kb_chunk_title_trgm','idx_kb_chunk_content_trgm')
                    """, Integer.class);
            if (indexes == 2) {
                mode.markTrigram("PostgreSQL 中文检索索引已就绪");
            } else {
                mode.markDegraded("PostgreSQL 中文检索索引缺失");
            }
        } catch (DataAccessException e) {
            mode.markDegraded("PostgreSQL 中文检索索引检查失败");
            log.warn("知识库检索降级为 LIKE", e);
        }
    }
}

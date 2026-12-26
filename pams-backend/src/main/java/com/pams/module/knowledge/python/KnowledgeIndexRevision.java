package com.pams.module.knowledge.python;

import com.pams.common.OrgContext;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@Profile("postgresql & !postgresql-candidate")
public class KnowledgeIndexRevision {
    private final JdbcTemplate db;
    private final boolean available;

    public KnowledgeIndexRevision(JdbcTemplate db) {
        this.db = db;
        this.available = Boolean.TRUE.equals(db.queryForObject(
                "SELECT to_regclass('pams.kb_index_revision') IS NOT NULL", Boolean.class));
    }

    public boolean markChanged() {
        if (!available) return false;
        long org = OrgContext.getOrDefault();
        db.update("""
                INSERT INTO kb_index_revision(org_id,revision) VALUES (?,1)
                ON CONFLICT (org_id) DO UPDATE SET revision=kb_index_revision.revision+1
                """, org);
        return true;
    }

    void requireSchema() {
        if (!available) throw new IllegalStateException("Python knowledge indexing requires PostgreSQL schema V80");
    }

    long lock(long org) {
        db.update("INSERT INTO kb_index_revision(org_id) VALUES (?) ON CONFLICT DO NOTHING", org);
        return db.queryForObject("SELECT revision FROM kb_index_revision WHERE org_id=? FOR UPDATE", Long.class, org);
    }

    public void activateNative() {
        if (available) activate(OrgContext.getOrDefault(), UUID.randomUUID());
    }

    void activate(long org, UUID version) {
        db.update("""
                UPDATE kb_index_revision SET revision=revision+1, active_version=?, activated_at=clock_timestamp()
                WHERE org_id=?
                """, version, org);
    }
}

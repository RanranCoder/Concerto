package com.pams.module.knowledge.python;

import com.pams.common.OrgContext;
import com.pams.module.knowledge.service.KnowledgeIndexer;
import com.pams.module.knowledge.source.KnowledgeSource.KnowledgeDoc;
import com.pams.module.permission.service.TenantAuthorizationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.pams.common.BizException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

@Service
@Slf4j
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = "pams.agent.kb.python.enabled", havingValue = "true")
public class PythonKnowledgeRebuild {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final KnowledgeIndexRevision revisions;
    private final KnowledgeIndexer indexer;
    private final PythonKnowledgeClient client;
    private final TenantAuthorizationService authorization;
    private final JsonMapper json = new JsonMapper();
    private static final TypeReference<List<List<Integer>>> WINDOWS = new TypeReference<>() {};

    PythonKnowledgeRebuild(JdbcTemplate db, PlatformTransactionManager manager,
                           KnowledgeIndexRevision revisions, KnowledgeIndexer indexer, PythonKnowledgeClient client,
                           TenantAuthorizationService authorization) {
        this.db = db;
        this.tx = new TransactionTemplate(manager);
        revisions.requireSchema();
        this.revisions = revisions;
        this.indexer = indexer;
        this.client = client;
        this.authorization = authorization;
    }

    public boolean enabledFor(long org) {
        return client.enabledFor(org);
    }

    public UUID enqueue(long org, Long submitter) {
        if (!enabledFor(org)) throw new BizException(409, "Python knowledge indexing is disabled");
        return db.query("""
                INSERT INTO kb_index_job(id, org_id, submitted_by, authz_version, status, event_id)
                SELECT ?,id,?,authz_version,'QUEUED',? FROM organization WHERE id=? AND status=1 AND deleted=0
                ON CONFLICT (org_id) WHERE status IN ('QUEUED','RUNNING')
                DO UPDATE SET org_id=EXCLUDED.org_id
                RETURNING id
                """, (rs, row) -> rs.getObject(1, UUID.class), UUID.randomUUID(), submitter, UUID.randomUUID(), org)
                .stream().findFirst().orElseThrow(() -> new BizException(409, "Knowledge organization is inactive"));
    }

    public List<State> state(long org) {
        return db.query("""
                SELECT j.id,j.status,j.attempt,r.active_version FROM kb_index_job j
                LEFT JOIN kb_index_revision r ON r.org_id=j.org_id
                WHERE j.org_id=? ORDER BY j.created_at DESC, j.id LIMIT 1
                """, (rs, row) -> new State(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getInt(3), rs.getObject(4, UUID.class)), org);
    }

    Claim claim(UUID id, Delivery delivery) {
        long org = delivery.org_id();
        if (!id.equals(delivery.job_id()) || delivery.schema_version() != 1 || !enabledFor(org)) throw fenced();
        var lease = inOrg(org, () -> tx.execute(status -> {
            var queued = db.query("""
                    SELECT submitted_by,authz_version FROM kb_index_job WHERE id=? AND org_id=? AND event_id=?
                    AND dispatch_version=? AND status='QUEUED' FOR UPDATE
                    """, (rs, row) -> new Identity(rs.getObject(1, Long.class), rs.getLong(2)),
                    id, org, delivery.event_id(), delivery.dispatch_version());
            if (queued.isEmpty()) throw fenced();
            if (!authorized(org, queued.getFirst())) {
                markRevoked(id);
                return null;
            }

            var token = UUID.randomUUID();
            db.update("""
                    UPDATE kb_index_job SET status='RUNNING', attempt=attempt+1,
                    lease_token=?, lease_until=clock_timestamp()+interval '120 seconds' WHERE id=?
                    """, token, id);
            return new Claim(token);
        }));
        if (lease == null) throw fenced();
        return lease;
    }

    Page next(UUID id, Proof proof) {
        return inOrg(orgOf(id), () -> tx.execute(status -> {
            var job = lockLease(id, proof);
            if (job.revision() == null) snapshot(id, job.org());
            extend(id);
            return db.query("""
                    SELECT position,doc FROM kb_index_document
                    WHERE job_id=? AND windows IS NULL ORDER BY position LIMIT 1
                    """, (rs, row) -> new Page(rs.getInt(1), KnowledgeChunkWindows.sections(decode(rs.getString(2)))),
                    id).stream().findFirst().orElse(null);
        }));
    }

    private void snapshot(UUID id, long org) {
        long sourceRevision = revisions.lock(org);
        int position = 0;
        for (var source : indexer.sources()) {
            for (var doc : source.extractAll()) {
                if (doc == null || doc.sections() == null || doc.sections().isEmpty()) continue;
                boolean restricted = indexer.restricted(doc);
                db.update("""
                        INSERT INTO kb_index_document(job_id,position,doc,restricted,windows)
                        VALUES (?,?,CAST(? AS jsonb),?,CAST(? AS jsonb))
                        """, id, position++, encode(doc), restricted, restricted ? "[]" : null);
            }
        }

        db.update("UPDATE kb_index_job SET source_revision=? WHERE id=?", sourceRevision, id);
    }

    void stage(UUID id, Stage result) {
        tx.executeWithoutResult(status -> {
            lockLease(id, new Proof(result.lease_token()));
            var docs = db.query("""
                    SELECT doc FROM kb_index_document WHERE job_id=? AND position=? AND NOT restricted
                    """, (rs, row) -> decode(rs.getString(1)), id, result.position());
            if (docs.isEmpty()) throw fenced();
            var doc = docs.getFirst();
            try {
                KnowledgeChunkWindows.materialize(doc, KnowledgeChunkWindows.sections(doc), result.windows());
            } catch (IllegalArgumentException ex) {
                throw new BizException(400, "Invalid chunk windows");
            }
            var windows = encode(result.windows());
            int staged = db.update("""
                    UPDATE kb_index_document SET windows=CAST(? AS jsonb)
                    WHERE job_id=? AND position=? AND (windows IS NULL OR windows=CAST(? AS jsonb))
                    """, windows, id, result.position(), windows);
            if (staged == 0) throw fenced();
            extend(id);
        });
    }

    boolean complete(UUID id, Proof proof) {
        return inOrg(orgOf(id), () -> tx.execute(status -> {
            var job = lockLease(id, proof);
            if (Boolean.TRUE.equals(db.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM kb_index_document WHERE job_id=? AND windows IS NULL)
                    """, Boolean.class, id)) || job.revision() == null) throw fenced();

            if (revisions.lock(job.org()) != job.revision()) {
                retry(id, job.attempt());
                return false;
            }
            indexer.clearForRebuild();
            int after = -1;
            while (true) {
                var batch = db.query("""
                        SELECT position,doc,windows FROM kb_index_document
                        WHERE job_id=? AND position>? ORDER BY position LIMIT 32
                        """, (rs, row) -> new IndexedDocument(rs.getInt(1), decode(rs.getString(2)),
                        decodeWindows(rs.getString(3))), id, after);
                if (batch.isEmpty()) break;
                for (var doc : batch) indexer.writeRebuilt(doc.doc(), doc.windows());
                after = batch.getLast().position();
            }
            if (!authorized(job.org(), job.identity())) throw fenced();
            revisions.activate(job.org(), id);
            db.update("""
                    UPDATE kb_index_job SET status='SUCCESS', finished_at=clock_timestamp(),
                    lease_token=NULL, lease_until=NULL WHERE id=?
                    """, id);
            db.update("DELETE FROM kb_index_document WHERE job_id=?", id);
            return true;
        }));
    }

    void fail(UUID id, Proof proof, boolean retryable) {
        inOrg(orgOf(id), () -> tx.execute(status -> {
            var job = lockLease(id, proof);
            if (retryable) retry(id, job.attempt());
            else failPermanently(id);
            return null;
        }));
    }

    void recover() {
        tx.executeWithoutResult(status -> {
            var expired = db.query("""
                    SELECT j.id,j.attempt,j.org_id,j.submitted_by,j.authz_version FROM kb_index_job j
                    JOIN organization o ON o.id=j.org_id
                    WHERE j.status='RUNNING' AND (j.lease_until<=clock_timestamp() OR o.deleted<>0 OR o.status<>1
                        OR (j.submitted_by IS NOT NULL AND j.authz_version<>o.authz_version))
                    ORDER BY j.lease_until LIMIT 20 FOR UPDATE OF j SKIP LOCKED
                    """, (rs, row) -> new Expired(rs.getObject(1, UUID.class), rs.getInt(2), rs.getLong(3),
                    new Identity(rs.getObject(4, Long.class), rs.getLong(5))));
            for (var job : expired) {
                if (enabledFor(job.org()) && authorized(job.org(), job.identity())) {
                    retry(job.id(), job.attempt());
                } else {
                    db.update("DELETE FROM kb_index_document WHERE job_id=?", job.id());
                    markRevoked(job.id());
                }
            }
        });
    }

    private void retry(UUID id, int attempt) {
        if (attempt >= 4) {
            failPermanently(id);
            log.warn("Knowledge rebuild reached retry limit job={}", id);
        } else {
            db.update("DELETE FROM kb_index_document WHERE job_id=?", id);
            db.update("""
                    UPDATE kb_index_job SET status='QUEUED', dispatch_version=dispatch_version+1,
                    event_id=?, published_at=NULL, publish_after=clock_timestamp()+interval '2 seconds',
                    lease_token=NULL, lease_until=NULL, source_revision=NULL WHERE id=?
                    """, UUID.randomUUID(), id);
        }
    }

    private void failPermanently(UUID id) {
        db.update("DELETE FROM kb_index_document WHERE job_id=?", id);
        db.update("""
                UPDATE kb_index_job SET status='FAILED', finished_at=clock_timestamp(),
                lease_token=NULL, lease_until=NULL WHERE id=?
                """, id);
    }

    private long orgOf(UUID id) {
        return db.query("SELECT org_id FROM kb_index_job WHERE id=?", (rs, row) -> rs.getLong(1), id)
                .stream().findFirst().orElseThrow(PythonKnowledgeRebuild::fenced);
    }

    private Running lockLease(UUID id, Proof proof) {
        var job = db.query("""
                SELECT j.org_id,j.source_revision,j.attempt,j.submitted_by,j.authz_version FROM kb_index_job j
                JOIN organization o ON o.id=j.org_id AND o.status=1 AND o.deleted=0
                WHERE j.id=? AND j.status='RUNNING' AND j.lease_token=? AND j.lease_until>clock_timestamp()
                FOR UPDATE OF j
                """, (rs, row) -> new Running(rs.getLong(1), rs.getObject(2, Long.class), rs.getInt(3),
                        new Identity(rs.getObject(4, Long.class), rs.getLong(5))),
                id, proof.lease_token()).stream().findFirst().orElseThrow(PythonKnowledgeRebuild::fenced);
        if (!enabledFor(job.org()) || !authorized(job.org(), job.identity())) throw fenced();
        return job;
    }

    private boolean authorized(long org, Identity identity) {
        var current = db.query("""
                SELECT authz_version FROM organization WHERE id=? AND status=1 AND deleted=0
                """, (rs, row) -> rs.getLong(1), org);
        if (current.isEmpty()) return false;
        if (identity.user() == null) return true;
        if (current.getFirst() != identity.authzVersion()) return false;
        return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS (SELECT 1 FROM sys_user WHERE id=? AND org_id=?)",
                Boolean.class, identity.user(), org)) && authorization.valid(identity.user())
                && authorization.authorities(identity.user()).contains("kb:index:manage");
    }

    private void markRevoked(UUID id) {
        db.update("""
                UPDATE kb_index_job SET status='REVOKED', finished_at=clock_timestamp(),
                lease_token=NULL, lease_until=NULL WHERE id=?
                """, id);
    }

    private void extend(UUID id) {
        db.update("UPDATE kb_index_job SET lease_until=clock_timestamp()+interval '120 seconds' WHERE id=?", id);
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Cannot encode index snapshot", ex);
        }
    }

    private KnowledgeDoc decode(String value) {
        try {
            return json.readValue(value, KnowledgeDoc.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Cannot decode index snapshot", ex);
        }
    }

    private List<List<Integer>> decodeWindows(String value) {
        try {
            return json.readValue(value, WINDOWS);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Cannot decode index windows", ex);
        }
    }

    private static <T> T inOrg(long org, Supplier<T> work) {
        Long previous = OrgContext.get();
        OrgContext.set(org);
        try {
            return work.get();
        } finally {
            if (previous == null) OrgContext.clear();
            else OrgContext.set(previous);
        }
    }

    private static BizException fenced() {
        return new BizException(409, "Knowledge rebuild delivery is stale");
    }

    public record State(UUID jobId, String status, int attempt, UUID activeVersion) {}
    record Delivery(UUID job_id, UUID event_id, long org_id, int dispatch_version, int schema_version) {}
    record Claim(UUID lease_token) {}
    record Proof(UUID lease_token) {}
    record Page(int position, List<String> sections) {}
    record Stage(UUID lease_token, int position, List<List<Integer>> windows) {}
    private record Identity(Long user, long authzVersion) {}
    private record Running(long org, Long revision, int attempt, Identity identity) {}
    private record Expired(UUID id, int attempt, long org, Identity identity) {}
    private record IndexedDocument(int position, KnowledgeDoc doc, List<List<Integer>> windows) {}
}

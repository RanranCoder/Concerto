-- S04: read-only evidence. Run using a trusted PostgreSQL audit connection with the pams search_path.
-- No content, names or personal fields are returned. Global snapshots cannot be reassigned by inference.
BEGIN TRANSACTION READ ONLY;
SET LOCAL statement_timeout = '30s';
SET LOCAL search_path = pams, pg_catalog;

-- Inventory only: organization 1 may legitimately own snapshots; counts do not prove contamination.
SELECT org_id, spec_code, scope_type, deleted, count(*) AS snapshots,
       min(generated_at) AS first_generated_at, max(generated_at) AS last_generated_at
FROM kb_snapshot
GROUP BY org_id, spec_code, scope_type, deleted
ORDER BY org_id, spec_code, scope_type, deleted;

-- Unknown/missing organization references require source evidence before any repair.
SELECT s.id AS snapshot_id, s.org_id, s.spec_code, s.scope_type, s.scope_id
FROM kb_snapshot s LEFT JOIN organization o ON o.id = s.org_id
WHERE s.org_id IS NULL OR o.id IS NULL
ORDER BY s.id;

-- Member-session ownership is independently traceable; report mismatches and orphan scopes.
SELECT s.id AS snapshot_id, s.org_id AS snapshot_org_id, s.scope_id,
       m.org_id AS member_session_org_id
FROM kb_snapshot s LEFT JOIN member_session m ON m.id = s.scope_id
WHERE s.scope_type = 'MEMBER_SESSION' AND (m.id IS NULL OR s.org_id IS DISTINCT FROM m.org_id)
ORDER BY s.id;

-- Derived chunks must share the source tenant; deleted-source leftovers also need reindex review.
SELECT c.id AS chunk_id, c.org_id AS chunk_org_id, c.source_id AS snapshot_id,
       s.org_id AS snapshot_org_id, s.deleted AS snapshot_deleted
FROM kb_chunk c LEFT JOIN kb_snapshot s ON s.id = c.source_id
WHERE c.source_type = 'snapshot'
  AND (s.id IS NULL OR c.org_id IS DISTINCT FROM s.org_id OR s.deleted <> 0)
ORDER BY c.id;

COMMIT;

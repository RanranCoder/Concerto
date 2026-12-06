-- Test-schema parity with PostgreSQL V74's uk_kb_snapshot_org.
-- The old H2 fixture constrained snapshots across every organization.
ALTER TABLE kb_snapshot DROP CONSTRAINT uk_kb_snapshot;
ALTER TABLE kb_snapshot ADD CONSTRAINT uk_kb_snapshot_org
    UNIQUE (org_id, spec_code, scope_type, scope_id, as_of);

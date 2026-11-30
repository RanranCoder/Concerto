CREATE TABLE pams.kb_index_revision (
    org_id bigint PRIMARY KEY,
    revision bigint NOT NULL DEFAULT 0,
    active_version uuid,
    activated_at timestamptz
);

CREATE TABLE pams.kb_index_job (
    id uuid PRIMARY KEY,
    org_id bigint NOT NULL,
    submitted_by bigint,
    authz_version bigint NOT NULL,
    status varchar(10) NOT NULL CHECK (status IN ('QUEUED','RUNNING','SUCCESS','FAILED','REVOKED')),
    dispatch_version integer NOT NULL DEFAULT 1,
    event_id uuid NOT NULL UNIQUE,
    publish_after timestamptz NOT NULL DEFAULT clock_timestamp(),
    published_at timestamptz,
    attempt integer NOT NULL DEFAULT 0,
    lease_token uuid,
    lease_until timestamptz,
    source_revision bigint,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    finished_at timestamptz
);

CREATE UNIQUE INDEX uq_kb_index_job_pending_org ON pams.kb_index_job (org_id)
    WHERE status IN ('QUEUED','RUNNING');
CREATE INDEX idx_kb_index_job_dispatch ON pams.kb_index_job (publish_after, id)
    WHERE status = 'QUEUED';
CREATE INDEX idx_kb_index_job_recover ON pams.kb_index_job (lease_until)
    WHERE status = 'RUNNING';

CREATE TABLE pams.kb_index_document (
    job_id uuid NOT NULL REFERENCES pams.kb_index_job(id) ON DELETE CASCADE,
    position integer NOT NULL,
    doc jsonb NOT NULL,
    restricted boolean NOT NULL,
    windows jsonb,
    PRIMARY KEY (job_id, position)
);

CREATE TABLE pams.agent_python_job (
    id uuid PRIMARY KEY,
    request_id varchar(64) COLLATE pams.case_accent_insensitive NOT NULL UNIQUE
        REFERENCES pams.agent_request(id) ON DELETE CASCADE,
    org_id bigint NOT NULL,
    user_id bigint NOT NULL,
    authz_version bigint NOT NULL,
    conversation_id bigint NOT NULL,
    stream_id varchar(100) NOT NULL,
    mode varchar(20) NOT NULL,
    input_version integer NOT NULL DEFAULT 1 CHECK (input_version = 1),
    prompt varchar(2000),
    provider_id bigint,
    provider_version bigint,
    status varchar(12) NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCESS', 'FAILED', 'CANCELLED', 'REVOKED')),
    dispatch_version bigint NOT NULL DEFAULT 1,
    attempt integer NOT NULL DEFAULT 0,
    lease_token uuid,
    lease_until timestamptz,
    progress_sent boolean NOT NULL DEFAULT false,
    deadline timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    finished_at timestamptz
);

CREATE INDEX idx_agent_python_job_due ON pams.agent_python_job (deadline, lease_until)
    WHERE status IN ('QUEUED', 'RUNNING');

CREATE TABLE pams.agent_python_dispatch (
    event_id uuid PRIMARY KEY,
    job_id uuid NOT NULL REFERENCES pams.agent_python_job(id) ON DELETE CASCADE,
    dispatch_version bigint NOT NULL,
    route varchar(4) NOT NULL CHECK (route IN ('work', 'dead')),
    available_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    published_at timestamptz,
    UNIQUE (job_id, dispatch_version, route)
);

CREATE INDEX idx_agent_python_dispatch_due ON pams.agent_python_dispatch (available_at)
    WHERE published_at IS NULL;

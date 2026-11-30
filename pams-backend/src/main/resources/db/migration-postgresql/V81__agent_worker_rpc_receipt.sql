CREATE TABLE pams.agent_worker_rpc_receipt (
    job_id uuid NOT NULL REFERENCES pams.agent_python_job(id) ON DELETE CASCADE,
    attempt integer NOT NULL CHECK (attempt > 0),
    operation varchar(8) NOT NULL CHECK (operation IN ('turn', 'tool', 'complete')),
    operation_id uuid NOT NULL,
    request_hash char(64) NOT NULL,
    response jsonb,
    PRIMARY KEY (job_id, attempt, operation, operation_id)
);

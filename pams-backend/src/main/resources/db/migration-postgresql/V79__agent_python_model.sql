ALTER TABLE pams.agent_python_job
    DROP CONSTRAINT agent_python_job_input_version_check,
    DROP CONSTRAINT agent_python_job_status_check,
    ALTER COLUMN status TYPE varchar(16),
    ADD COLUMN engine varchar(8) NOT NULL DEFAULT 'STUB',
    ADD COLUMN context_history text,
    ADD COLUMN model_calls integer NOT NULL DEFAULT 0 CHECK (model_calls BETWEEN 0 AND 12),
    ADD COLUMN tool_calls integer NOT NULL DEFAULT 0 CHECK (tool_calls BETWEEN 0 AND 8),
    ADD COLUMN action_id bigint UNIQUE REFERENCES pams.agent_task(id),
    ADD COLUMN parent_job_id uuid UNIQUE REFERENCES pams.agent_python_job(id),
    ADD CONSTRAINT agent_python_job_status_check CHECK (status IN
        ('QUEUED', 'RUNNING', 'WAITING_INPUT', 'WAITING_CONFIRM', 'SUCCESS', 'FAILED', 'CANCELLED', 'REVOKED')),
    ADD CONSTRAINT agent_python_engine_input_check CHECK (
        (engine = 'STUB' AND input_version = 1 AND context_history IS NULL)
        OR (engine = 'MODEL' AND input_version = 2 AND provider_id IS NOT NULL AND provider_version IS NOT NULL)
    );

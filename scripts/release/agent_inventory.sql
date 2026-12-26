-- PostgreSQL V81. One consistent snapshot, no prompts, file names or receipt contents.
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '30s';
WITH inventory(org, category, state) AS (
    SELECT org_id, 'request', status FROM pams.agent_request
    WHERE status IN ('CREATED', 'RUNNING', 'STOPPING', 'WAITING_INPUT', 'WAITING_CONFIRM', 'NEEDS_RECONCILE')
    UNION ALL
    SELECT org_id, 'action', status FROM pams.agent_task
    WHERE status NOT IN ('SUCCESS', 'FAILED', 'CANCELLED')
    UNION ALL
    SELECT org_id, 'collab', coalesce(blackboard_json->>'pythonScheduled', 'unknown') || '/' || status
    FROM pams.agent_run WHERE finished_at IS NULL
    UNION ALL
    SELECT org_id, 'worker', engine || '/v' || input_version || '/' || mode || '/' || status
    FROM pams.agent_python_job WHERE status NOT IN ('SUCCESS', 'FAILED', 'CANCELLED', 'REVOKED')
    UNION ALL
    SELECT org_id, 'expired', status FROM pams.agent_python_job
    WHERE (status = 'RUNNING' AND lease_until < now())
       OR (status IN ('QUEUED', 'RUNNING') AND deadline < now())
    UNION ALL
    SELECT j.org_id, 'outbox', d.route FROM pams.agent_python_dispatch d
    JOIN pams.agent_python_job j ON j.id = d.job_id WHERE d.published_at IS NULL
    UNION ALL
    SELECT org_id, 'run_event', status FROM pams.agent_run_event WHERE delivered_at IS NULL
    UNION ALL
    SELECT org_id, 'attachments', 'file_record' FROM pams.file_record
    UNION ALL
    SELECT org_id, 'chat_refs', 'referenced_stream' FROM (
        SELECT DISTINCT org_id, stream_id FROM pams.agent_message
        WHERE role = 'USER' AND refs_json IS NOT NULL AND refs_json NOT IN ('[]'::jsonb, 'null'::jsonb)
    ) refs
    UNION ALL
    SELECT j.org_id, 'receipt_mismatch', j.status || '/' || coalesce(t.status, 'missing')
    FROM pams.agent_python_job j
    LEFT JOIN pams.agent_task t ON t.id = j.action_id AND t.org_id = j.org_id AND t.user_id = j.user_id
    LEFT JOIN pams.agent_python_job c ON c.parent_job_id = j.id AND c.org_id = j.org_id AND c.user_id = j.user_id
    WHERE j.action_id IS NOT NULL AND (
        t.id IS NULL OR (j.status = 'WAITING_INPUT' AND t.status <> 'WAITING_INPUT')
        OR (j.status = 'WAITING_CONFIRM' AND t.status NOT IN ('PENDING_CONFIRM', 'REVIEW_REQUIRED'))
        OR ((j.status = 'SUCCESS' OR t.status = 'SUCCESS' OR c.id IS NOT NULL)
            AND (j.status <> 'SUCCESS' OR t.status <> 'SUCCESS' OR c.id IS NULL
                 OR t.result_json IS NULL OR t.result_json = 'null'::jsonb)))
), counts AS (
    SELECT org, category, state, count(*) AS n FROM inventory GROUP BY org, category, state
)
SELECT json_build_object('snapshot', now(), 'inventory',
    coalesce(json_agg(counts ORDER BY org, category, state), '[]'::json)) FROM counts;
COMMIT;

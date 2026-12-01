\set ON_ERROR_STOP on

BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;

SELECT transaction_timestamp() AS sampled_at, :'since'::timestamptz AS cohort_since;

-- Status and model-turn counters for jobs accepted since the start of this rollout step.
SELECT org_id, engine, status, count(*) AS jobs,
       sum(model_calls) AS model_turns_requested,
       count(*) FILTER (WHERE attempt > 1) AS jobs_retried
FROM pams.agent_python_job
WHERE created_at >= :'since'::timestamptz
GROUP BY org_id, engine, status
ORDER BY org_id, engine, status;

SELECT j.org_id, j.engine, d.route, count(*) AS unpublished,
       min(d.available_at) AS oldest_available_at
FROM pams.agent_python_dispatch d
JOIN pams.agent_python_job j ON j.id = d.job_id
WHERE d.published_at IS NULL
  AND (d.route = 'dead'
       OR (j.status = 'QUEUED' AND d.dispatch_version = j.dispatch_version))
GROUP BY j.org_id, j.engine, d.route
ORDER BY j.org_id, j.engine, d.route;

-- Include older tasks in the drain inventory regardless of the rollout step's start time.
SELECT org_id, engine, status, id AS job_id, request_id, action_id, attempt, lease_until,
       CASE WHEN status IN ('QUEUED', 'RUNNING') THEN deadline END AS execution_deadline,
       mode, dispatch_version
FROM pams.agent_python_job
WHERE status IN ('QUEUED', 'RUNNING', 'WAITING_INPUT', 'WAITING_CONFIRM')
ORDER BY org_id, created_at, id;

SELECT org_id, status, count(*) AS jobs, min(created_at) AS oldest_created_at
FROM pams.kb_index_job
WHERE created_at >= :'since'::timestamptz OR status IN ('QUEUED', 'RUNNING')
GROUP BY org_id, status
ORDER BY org_id, status;

SELECT org_id, status, id AS job_id, dispatch_version, attempt, published_at,
       CASE WHEN status = 'QUEUED' THEN publish_after END AS next_dispatch_check_at,
       lease_until
FROM pams.kb_index_job
WHERE status IN ('QUEUED', 'RUNNING')
ORDER BY org_id, created_at, id;

SELECT org_id, active_version, activated_at
FROM pams.kb_index_revision
WHERE active_version IS NOT NULL
ORDER BY org_id;

-- Java requests and runs that may still need their existing execution path.
SELECT r.org_id, r.status, r.id AS request_id, r.run_id, r.updated_at
FROM pams.agent_request r
WHERE r.status IN ('RUNNING', 'STOPPING', 'WAITING_INPUT', 'WAITING_CONFIRM',
                   'NEEDS_RECONCILE', 'REVIEW_REQUIRED')
  AND NOT EXISTS (SELECT 1 FROM pams.agent_python_job j WHERE j.request_id = r.id)
ORDER BY r.org_id, r.updated_at, r.id;

SELECT org_id, status, id AS run_id, request_id, started_at
FROM pams.agent_run
WHERE status IN ('RUNNING', 'STOPPING', 'WAITING_INPUT', 'WAITING_CONFIRM',
                 'NEEDS_RECONCILE', 'REVIEW_REQUIRED')
ORDER BY org_id, started_at, id;

-- RUNNING writes need a lease and receipt check before any recovery action.
SELECT t.org_id, t.id AS action_id, t.tool_name, t.status, t.run_id, j.request_id,
       t.confirmed_at, t.finished_at
FROM pams.agent_task t
LEFT JOIN pams.agent_python_job j ON j.action_id = t.id
WHERE t.status IN ('WAITING_INPUT', 'PENDING_CONFIRM', 'REVIEW_REQUIRED',
                   'RUNNING', 'RESULT_UNKNOWN')
ORDER BY t.org_id, t.created_at, t.id;

COMMIT;

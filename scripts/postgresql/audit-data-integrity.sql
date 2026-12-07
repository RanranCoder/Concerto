-- D02. Run with psql and the read-only candidate role on a migrated PostgreSQL 18 snapshot.
\set ON_ERROR_STOP on
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL search_path = pams, pg_catalog;
SET LOCAL lock_timeout = '3s';
SET LOCAL statement_timeout = '30s';

-- Identify nullable tenant columns and defaults. A default of 1 is not evidence of incorrect ownership.
SELECT table_name, is_nullable, column_default
FROM information_schema.columns
WHERE table_schema = 'pams' AND column_name = 'org_id'
ORDER BY table_name;

-- Count missing owners on the core records. Preserve nullable legacy and global semantics for review.
SELECT string_agg(format($query$
    SELECT %L AS entity, count(*) FILTER (WHERE r.org_id IS NULL) AS missing_owner,
           count(*) FILTER (WHERE r.org_id IS NOT NULL AND org.id IS NULL) AS unknown_owner,
           count(*) FILTER (WHERE r.org_id = 1) AS default_org_rows
    FROM pams.%I r LEFT JOIN pams.organization org ON org.id = r.org_id
    $query$, entity, entity), ' UNION ALL ' ORDER BY entity) || ' ORDER BY entity'
FROM (VALUES ('activity'), ('activity_plan'), ('attendance'), ('attendance_audit'),
             ('file_record'), ('kb_snapshot'), ('material'), ('member'), ('member_session'),
             ('schedule'), ('schedule_person'), ('signin'), ('signin_roster'), ('sys_department'),
             ('sys_role'), ('sys_user'), ('task'), ('template_asset')) AS entities(entity)
\gexec

-- Include soft-deleted rows: a retained parent still exists for its historical references.
SELECT string_agg(format($query$
    SELECT %L AS relation,
           count(*) FILTER (WHERE parent.id IS NULL) AS missing_parent,
           count(*) FILTER (WHERE parent.id IS NOT NULL AND child.org_id <> parent.org_id) AS cross_org,
           count(*) FILTER (WHERE parent.id IS NOT NULL AND
                                  (child.org_id IS NULL OR parent.org_id IS NULL)) AS unknown_owner
    FROM pams.%I child LEFT JOIN pams.%I parent ON parent.id = child.%I
    WHERE child.%I IS NOT NULL
    $query$, child || '.' || ref || ' -> ' || parent, child, parent, ref, ref),
    ' UNION ALL ' ORDER BY child, ref) || ' ORDER BY relation'
FROM (VALUES ('activity_plan', 'activity_id', 'activity'),
             ('activity_plan', 'document_file_id', 'file_record'),
             ('attendance', 'schedule_id', 'schedule'),
             ('attendance_audit', 'attendance_id', 'attendance'),
             ('material', 'activity_id', 'activity'),
             ('material', 'file_id', 'file_record'),
             ('schedule', 'activity_id', 'activity'),
             ('schedule_person', 'schedule_id', 'schedule'),
             ('schedule_person', 'user_id', 'sys_user'),
             ('signin', 'activity_id', 'activity'),
             ('signin', 'schedule_id', 'schedule'),
             ('signin_roster', 'activity_id', 'activity'),
             ('sys_user', 'dept_id', 'sys_department'),
             ('sys_user', 'role_id', 'sys_role'),
             ('task', 'activity_id', 'activity'),
             ('template_asset', 'file_id', 'file_record')) AS relations(child, ref, parent)
\gexec

-- Null member IDs do not establish identity. Legacy scan duplicates are evidence for review only.
WITH duplicates AS (
    SELECT 'attendance.schedule-person' AS rule, count(*) AS copies
    FROM attendance WHERE person_id IS NOT NULL
    GROUP BY org_id, schedule_id, person_id HAVING count(*) > 1
    UNION ALL
    SELECT 'schedule_person.schedule-user', count(*)
    FROM schedule_person WHERE user_id IS NOT NULL
    GROUP BY org_id, schedule_id, user_id HAVING count(*) > 1
    UNION ALL
    SELECT 'member_session.active-name', count(*)
    FROM member_session WHERE deleted = 0
    GROUP BY org_id, name HAVING count(*) > 1
    UNION ALL
    SELECT 'signin.legacy-scan-identity', count(*)
    FROM signin WHERE sign_type = 'SCAN' AND scan_identity_key IS NULL AND person_id IS NOT NULL
    GROUP BY org_id, activity_id, schedule_id, person_id HAVING count(*) > 1
)
SELECT rule, count(d.copies) AS duplicate_groups, coalesce(sum(d.copies - 1), 0) AS extra_rows
FROM (VALUES ('attendance.schedule-person'), ('schedule_person.schedule-user'),
             ('member_session.active-name'), ('signin.legacy-scan-identity')) AS rules(rule)
LEFT JOIN duplicates d USING (rule)
GROUP BY rule ORDER BY rule;

SELECT 'signin.schedule_activity_mismatch' AS rule, count(*) AS affected_rows
FROM signin i JOIN schedule s ON s.id = i.schedule_id AND s.org_id = i.org_id
WHERE s.schedule_type = 'ACTIVITY' AND s.activity_id IS DISTINCT FROM i.activity_id
UNION ALL
SELECT 'schedule.open_for_deleted_activity', count(*)
FROM schedule s JOIN activity a ON a.id = s.activity_id AND a.org_id = s.org_id
WHERE s.schedule_type = 'ACTIVITY' AND s.status IN ('DRAFT', 'PUBLISHED') AND a.deleted <> 0;

COMMIT;

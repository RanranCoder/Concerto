-- S07: inspect historical classification discrepancies without returning files or filenames.
BEGIN TRANSACTION READ ONLY;
SET LOCAL statement_timeout = '30s';
SET LOCAL search_path = pams, pg_catalog;

SELECT m.org_id, m.id AS material_id, m.file_id, m.deleted AS material_deleted,
       upper(trim(m.biz_type)) AS material_type, upper(trim(f.biz_type)) AS recorded_file_type
FROM material m
JOIN file_record f ON f.id = m.file_id AND f.org_id = m.org_id
WHERE upper(trim(m.biz_type)) IN ('SIGNIN', 'SCHEDULE', 'ROSTER', 'ATTENDANCE', 'INVOICE')
  AND coalesce(upper(trim(f.biz_type)), '') NOT IN ('SIGNIN', 'SCHEDULE', 'ROSTER', 'ATTENDANCE', 'INVOICE')
ORDER BY m.org_id, m.id;

SELECT m.org_id, m.id AS material_id, m.file_id, f.org_id AS file_org_id
FROM material m
LEFT JOIN file_record f ON f.id = m.file_id
WHERE m.file_id IS NOT NULL AND m.org_id IS DISTINCT FROM f.org_id
ORDER BY m.org_id, m.id;

-- Derived plan text and its index may need review when old records share a sensitive file.
SELECT DISTINCT p.org_id, p.id AS plan_id, p.document_file_id
FROM activity_plan p
JOIN file_record f ON f.id = p.document_file_id AND f.org_id = p.org_id
LEFT JOIN material m ON m.file_id = f.id AND m.org_id = f.org_id
WHERE upper(trim(f.biz_type)) IN ('SIGNIN', 'SCHEDULE', 'ROSTER', 'ATTENDANCE', 'INVOICE')
   OR upper(trim(m.biz_type)) IN ('SIGNIN', 'SCHEDULE', 'ROSTER', 'ATTENDANCE', 'INVOICE')
ORDER BY p.org_id, p.id;

COMMIT;

-- V86+。仅授权核对人员可使用 -v details=1，输出不含姓名、学号。
\set ON_ERROR_STOP on
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL search_path=pams;
\if :{?details}
SELECT :'details' = '1' AS show_details \gset
\else
\set show_details false
\endif
WITH owners AS (
 SELECT org_id,assignee_user_id AS user_id FROM task WHERE deleted=0 AND status IS DISTINCT FROM 'DONE'
 UNION SELECT s.org_id,p.user_id FROM schedule s JOIN schedule_person p
 ON p.org_id=s.org_id AND p.schedule_id=s.id WHERE coalesce(s.status,'') NOT IN ('ENDED','CANCELLED')
 UNION SELECT p.org_id,p.owner_id FROM activity_plan p JOIN activity a
 ON a.org_id=p.org_id AND a.id=p.activity_id WHERE a.deleted=0 AND a.status <> 'ARCHIVED'
 AND to_jsonb(a)->>'cancelled_at' IS NULL
), risks(org_id,kind,id) AS (
 SELECT o.org_id,'DISABLED_OWNER',o.user_id FROM owners o JOIN sys_user u
 ON u.org_id=o.org_id AND u.id=o.user_id WHERE u.status IS DISTINCT FROM 1 OR u.deleted IS DISTINCT FROM 0
 UNION ALL SELECT org_id,'MEMBER_NO_MISSING',id FROM member WHERE deleted=0 AND nullif(trim(student_no),'') IS NULL
 UNION ALL
 SELECT t.org_id,'ARCHIVED_TASK',t.id FROM task t JOIN activity a ON a.org_id=t.org_id AND a.id=t.activity_id
 WHERE a.status='ARCHIVED' AND t.deleted=0 AND t.status IS DISTINCT FROM 'DONE'
 UNION ALL SELECT s.org_id,'ARCHIVED_SHIFT',s.id FROM schedule s
 JOIN activity a ON a.org_id=s.org_id AND a.id=s.activity_id
 WHERE a.status='ARCHIVED' AND coalesce(s.status,'') NOT IN ('ENDED','CANCELLED')
 UNION ALL SELECT x.org_id,'ARCHIVED_ABSENCE',x.id FROM attendance x
 JOIN schedule s ON s.org_id=x.org_id AND s.id=x.schedule_id
 JOIN activity a ON a.org_id=s.org_id AND a.id=s.activity_id
 WHERE a.status='ARCHIVED' AND x.status='ABSENT' AND x.status_source='AUTO'
 UNION ALL SELECT org_id,'MEMBER_NAME_COLLISION',id FROM
 (SELECT *,count(*) OVER(PARTITION BY org_id,name) n FROM member WHERE deleted=0) m WHERE n>1
 UNION ALL SELECT m.org_id,'MEMBER_UNRESOLVED',m.id FROM member m WHERE m.deleted=0 AND
 (SELECT count(*) FROM sys_user u WHERE u.org_id=m.org_id AND u.deleted=0 AND u.status=1 AND u.student_no=nullif(m.student_no,''))<>1
 UNION ALL SELECT org_id,'CREDIT_UNVERIFIED',id FROM credit_record WHERE user_id IS NULL AND coalesce(to_jsonb(credit_record)->>'entry_status','ACTIVE')='ACTIVE'
 UNION ALL SELECT org_id,'CREDIT_DUPLICATE',id FROM
 (SELECT *,count(*) OVER(PARTITION BY org_id,coalesce(source_activity_id,activity_id),user_id) n
 FROM credit_record c WHERE user_id IS NOT NULL AND coalesce(source_activity_id,activity_id) IS NOT NULL
 AND coalesce(to_jsonb(c)->>'entry_status','ACTIVE')='ACTIVE') c WHERE n>1
 UNION ALL SELECT org_id,'CREDIT_NUMBER_REVIEW',id FROM
 (SELECT *,count(*) OVER(PARTITION BY org_id,coalesce(source_activity_id,activity_id),student_no) n
 FROM credit_record c WHERE nullif(student_no,'') IS NOT NULL AND coalesce(source_activity_id,activity_id) IS NOT NULL
 AND coalesce(to_jsonb(c)->>'entry_status','ACTIVE')='ACTIVE') c WHERE n>1 AND user_id IS NULL
 UNION ALL SELECT DISTINCT p.org_id,'STAGE_MISMATCH',p.id FROM party_member p
 JOIN party_stage s ON s.org_id=p.org_id AND s.member_id=p.id AND s.status='CURRENT'
 WHERE p.deleted=0 AND p.political_status IS DISTINCT FROM (CASE s.stage
   WHEN 'APPLICANT' THEN '入党申请人' WHEN 'ACTIVE' THEN '入党积极分子'
   WHEN 'DEVELOPMENT' THEN '重点发展对象' WHEN 'PROBATIONARY' THEN '预备党员' WHEN 'FULL' THEN '正式党员' END)
 UNION ALL SELECT org_id,'STAGE_CONFLICT',member_id FROM party_stage WHERE status='CURRENT'
 GROUP BY org_id,member_id HAVING count(*)>1
 UNION ALL SELECT g.org_id,'ROLE_SINGLE_ONLY',g.role_id FROM role_grant g JOIN permission p ON p.id=g.permission_id
 GROUP BY g.org_id,g.role_id HAVING bool_or(p.code='quality:add') AND NOT bool_or(p.code='quality:activity_add')
)
\if :show_details
SELECT * FROM risks ORDER BY 1,2,3;
\else
SELECT org_id,kind,count(*) FROM risks GROUP BY 1,2 ORDER BY 1,2;
\endif
SELECT org_id,count(*) AS entries,sum(credit) AS effective FROM credit_record c
WHERE coalesce(to_jsonb(c)->>'entry_status','ACTIVE')='ACTIVE' GROUP BY 1 ORDER BY 1;
-- V86 没有项目代码。未知项目单列，不输出自由填写的项目名称。
SELECT org_id,'CREDIT_PROJECT',to_jsonb(c)->>'project_code' AS project_code,count(*),sum(credit)
FROM credit_record c WHERE coalesce(to_jsonb(c)->>'entry_status','ACTIVE')='ACTIVE'
GROUP BY 1,3 ORDER BY 1,3;
SELECT org_id,'ACTIVITY',CASE WHEN to_jsonb(a)->>'cancelled_at' IS NOT NULL THEN 'CANCELLED' ELSE status END,count(*)
FROM activity a WHERE deleted=0 GROUP BY 1,3 ORDER BY 1,3;
SELECT org_id,'OPEN_SHIFT',count(*) FROM schedule WHERE coalesce(status,'') NOT IN ('ENDED','CANCELLED')
GROUP BY 1 ORDER BY 1;
SELECT org_id,'OPEN_TASK',count(*) FROM task WHERE deleted=0 AND status IS DISTINCT FROM 'DONE'
GROUP BY 1 ORDER BY 1;
SELECT org_id,'APPROVED_MINUTES',sum(service_minutes) FROM volunteer_record WHERE status='APPROVED'
GROUP BY 1 ORDER BY 1;
COMMIT;

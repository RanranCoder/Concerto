-- Run as an authorised operator with explicit reviewed IDs. No matching by name.
-- psql -v org=... -v actor=... -v batch=... -v member=... -v account=... -v start=... -v finish=... -f ...
-- An empty finish denotes an ongoing term. Undo with the same org/actor/batch and -v undo=1.
\set ON_ERROR_STOP on
\if :{?undo}
\else
\set undo 0
\endif
SELECT :'undo' = '1' AS is_undo, :'undo' IN ('0','1') AS valid_mode \gset
\if :valid_mode
\else
DO $$ BEGIN RAISE EXCEPTION 'undo must be 0 or 1'; END $$;
\endif
BEGIN;
SET LOCAL search_path=pams;
SET LOCAL lock_timeout='5s';
SELECT id FROM organization WHERE id=:'org' FOR UPDATE;
CREATE TEMP TABLE reviewed_link ON COMMIT DROP AS
 SELECT :'org'::bigint AS org_id, :'actor'::bigint AS actor_id, 'audit:' || :'batch' AS source;
DO $$
BEGIN
 IF NOT EXISTS (SELECT 1 FROM reviewed_link r JOIN sys_user u ON u.org_id=r.org_id AND u.id=r.actor_id
    WHERE u.deleted=0 AND u.status=1 AND length(r.source) BETWEEN 7 AND 60) THEN
   RAISE EXCEPTION 'invalid actor or batch';
 END IF;
END $$;
\if :is_undo
-- Retain the original link, actor, and interval for audit. Refuse if later entries depend on the link.
DO $$
BEGIN
 IF EXISTS (SELECT 1 FROM member_account_link l JOIN reviewed_link r USING(org_id,source)
     WHERE l.revision<>0 OR l.verified_by<>r.actor_id OR EXISTS
        (SELECT 1 FROM credit_record c WHERE c.org_id=l.org_id AND c.user_id=l.user_id AND c.created_at>=l.created_at)) THEN
   RAISE EXCEPTION 'batch changed or subsequently used; manual review required';
 END IF;
END $$;
UPDATE member_account_link l SET source='void:'||CASE WHEN l.valid_to IS NULL THEN 'O:' ELSE 'C:' END||substr(l.source,7),revision=revision+1,
 valid_to=coalesce(l.valid_to,greatest(CURRENT_TIMESTAMP,l.valid_from+interval '1 second')), updated_at=CURRENT_TIMESTAMP
FROM reviewed_link r WHERE l.org_id=r.org_id AND l.source=r.source;
\else
SELECT id FROM member WHERE org_id=:'org' AND id=:'member' FOR UPDATE;
SELECT id FROM sys_user WHERE org_id=:'org' AND id=:'account' FOR UPDATE;
INSERT INTO member_account_link(org_id,member_id,user_id,session_id,valid_from,valid_to,source,verified_by)
SELECT r.org_id,m.id,u.id,m.session_id,:'start'::timestamp,NULLIF(:'finish','')::timestamp,r.source,r.actor_id
FROM reviewed_link r JOIN member m ON m.org_id=r.org_id AND m.id=:'member'
 JOIN sys_user u ON u.org_id=r.org_id AND u.id=:'account'
WHERE m.deleted=0 AND u.deleted=0 AND u.status=1 AND nullif(m.student_no,'')=u.student_no
 AND NOT EXISTS (SELECT 1 FROM member_account_link l WHERE l.org_id=r.org_id AND l.member_id=m.id
   AND l.source IN ('void:O:'||substr(r.source,7),'void:C:'||substr(r.source,7)))
 AND NOT EXISTS (SELECT 1 FROM member_account_link l WHERE l.org_id=r.org_id
   AND (l.member_id=m.id OR l.user_id=u.id) AND l.source NOT LIKE 'void:%'
   AND tsrange(l.valid_from,l.valid_to) && tsrange(:'start'::timestamp,NULLIF(:'finish','')::timestamp))
 AND NOT EXISTS (SELECT 1 FROM credit_record c WHERE c.org_id=r.org_id AND c.student_no=m.student_no
   AND c.entry_status='ACTIVE' AND c.user_id IS DISTINCT FROM u.id);
\endif
SELECT l.org_id,l.member_id,l.user_id,l.session_id,l.valid_from,l.valid_to,l.source,l.verified_by
FROM member_account_link l JOIN reviewed_link r ON r.org_id=l.org_id
WHERE l.source IN (r.source,'void:O:'||substr(r.source,7),'void:C:'||substr(r.source,7)) ORDER BY l.id;
COMMIT;

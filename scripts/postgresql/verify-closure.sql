-- V87 rollout gates. Use a candidate connection. Nonzero findings require a decision.
\set ON_ERROR_STOP on
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL search_path=pams;
SELECT org_id, count(*) AS recorded,
 count(*) FILTER (WHERE entry_status='ACTIVE') AS active,
 count(*) FILTER (WHERE entry_status='REVERSED') AS reversed,
 sum(credit) AS original_points,
 coalesce(sum(credit) FILTER (WHERE entry_status='ACTIVE'),0) AS effective_points,
 coalesce(sum(credit) FILTER (WHERE entry_status='REVERSED'),0) AS reversed_points
FROM credit_record GROUP BY org_id ORDER BY org_id;
SELECT org_id,status,source_type,count(*) AS items,count(*) FILTER(WHERE owner_id IS NULL) AS unassigned
FROM activity_exception GROUP BY 1,2,3 ORDER BY 1,2,3;
SELECT org_id,count(*) AS corrections FROM party_stage_correction GROUP BY org_id ORDER BY org_id;
SELECT to_regclass('pams.uq_stage_current') IS NOT NULL AS current_stage_index;
DO $$
BEGIN
 IF EXISTS (SELECT 1 FROM credit_record c LEFT JOIN credit_reversal r ON c.org_id=r.org_id AND c.id=r.record_id
            WHERE (c.entry_status='REVERSED')<>(r.id IS NOT NULL) OR c.entry_status NOT IN ('ACTIVE','REVERSED')) THEN
   RAISE EXCEPTION 'credit reversal audit mismatch';
 END IF;
 IF EXISTS (SELECT 1 FROM credit_batch b LEFT JOIN credit_record c ON c.org_id=b.org_id AND c.batch_id=b.id
            GROUP BY b.org_id,b.id,b.added HAVING count(c.id)<>b.added) THEN
   RAISE EXCEPTION 'receipt count mismatch';
 END IF;
 IF EXISTS (SELECT 1 FROM member_account_link l JOIN member_account_link r
            ON l.org_id=r.org_id AND l.user_id=r.user_id AND l.id<r.id
            WHERE l.source NOT LIKE 'void:%' AND r.source NOT LIKE 'void:%'
              AND tsrange(l.valid_from,l.valid_to) && tsrange(r.valid_from,r.valid_to)) THEN
   RAISE EXCEPTION 'overlapping membership intervals';
 END IF;
 IF EXISTS (SELECT 1 FROM activity_event e JOIN activity a ON e.org_id=a.org_id AND e.activity_id=a.id
            WHERE e.action='ARCHIVE' AND (a.status IS DISTINCT FROM 'ARCHIVED' OR EXISTS
             (SELECT 1 FROM schedule s WHERE s.org_id=e.org_id AND s.activity_id=e.activity_id
               AND coalesce(s.status,'') NOT IN ('CANCELLED','ENDED')) OR EXISTS
             (SELECT 1 FROM task t WHERE t.org_id=e.org_id AND t.activity_id=e.activity_id
               AND t.deleted=0 AND t.status IS DISTINCT FROM 'DONE'))) THEN
   RAISE EXCEPTION 'new archive has open work';
 END IF;
END $$;
COMMIT;

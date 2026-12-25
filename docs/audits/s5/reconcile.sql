-- V91 后只读核对。所有差异列应为零，组织业务总量与迁移前分组结果对比。
BEGIN READ ONLY;
SET LOCAL search_path TO pams;

WITH lines AS (
  SELECT org_id,batch_id,count(*) AS total,
         count(*) FILTER (WHERE result='SUCCESS') AS succeeded,
         count(*) FILTER (WHERE result='FAILED') AS failed
  FROM external_receipt_item GROUP BY org_id,batch_id
)
SELECT b.org_id,count(*) AS batches,sum(b.succeeded) AS succeeded,sum(b.failed) AS failed,
       count(*) FILTER (WHERE l.total IS DISTINCT FROM b.succeeded+b.failed
         OR l.succeeded IS DISTINCT FROM b.succeeded OR l.failed IS DISTINCT FROM b.failed) AS mismatched
FROM external_receipt_batch b LEFT JOIN lines l ON l.org_id=b.org_id AND l.batch_id=b.id
GROUP BY b.org_id ORDER BY b.org_id;

SELECT i.org_id,count(*) FILTER (WHERE c.id IS NULL) AS unmatched,
       count(*) FILTER (WHERE c.entry_status<>'ACTIVE') AS reversed_after_receipt
FROM external_receipt_item i
JOIN external_receipt_batch b ON b.org_id=i.org_id AND b.id=i.batch_id
LEFT JOIN credit_record c ON c.org_id=b.org_id AND c.batch_id=b.credit_batch_id AND c.id=i.record_id
WHERE i.result='SUCCESS' GROUP BY i.org_id ORDER BY i.org_id;

SELECT f.org_id,count(*) AS tracked,
       count(*) FILTER (WHERE coalesce(i.id,t.id) IS NULL) AS missing_record,
       count(*) FILTER (WHERE f.status='RECEIVED' AND a.id IS NULL) AS missing_proof,
       count(*) FILTER (WHERE f.status='STOPPED' AND nullif(trim(f.reason),'') IS NULL) AS missing_reason
FROM party_followup f
LEFT JOIN party_investigation i ON i.org_id=f.org_id AND i.id=f.investigation_id
LEFT JOIN party_transfer t ON t.org_id=f.org_id AND t.id=f.transfer_id
LEFT JOIN file_record a ON a.org_id=f.org_id AND a.id=f.receipt_file_id AND a.uploader_id=f.closed_by
GROUP BY f.org_id ORDER BY f.org_id;
COMMIT;

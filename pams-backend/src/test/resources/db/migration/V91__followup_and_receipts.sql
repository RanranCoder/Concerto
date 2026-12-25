CREATE TABLE party_followup (
 org_id bigint NOT NULL, record_type varchar(20) NOT NULL, record_id bigint NOT NULL,
 owner_id bigint NOT NULL, due_at timestamp NOT NULL, created_by bigint NOT NULL,
 status varchar(16) NOT NULL DEFAULT 'OPEN', receipt_file_id bigint REFERENCES file_record(id),
 reason varchar(500), closed_at timestamp, closed_by bigint,
 PRIMARY KEY(org_id,record_type,record_id),
 CHECK(record_type IN ('investigation','transfer')),
 CHECK(status='OPEN' OR (status='RECEIVED' AND receipt_file_id IS NOT NULL)
       OR (status='STOPPED' AND nullif(trim(reason),'') IS NOT NULL))
);
CREATE TABLE external_receipt_batch (
 id varchar(36) PRIMARY KEY, org_id bigint NOT NULL, source varchar(60) NOT NULL,
 credit_batch_id varchar(36) NOT NULL, fingerprint varchar(64) NOT NULL, actor_id bigint NOT NULL,
 created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, succeeded int NOT NULL, failed int NOT NULL,
 UNIQUE(org_id,source,id)
);
CREATE TABLE external_receipt_item (
 org_id bigint NOT NULL, source varchar(60) NOT NULL, batch_id varchar(36) NOT NULL,
 line_no int NOT NULL, record_id bigint, external_ref varchar(100), result varchar(16) NOT NULL,
 reason varchar(500), PRIMARY KEY(batch_id,line_no),
 FOREIGN KEY(org_id,source,batch_id) REFERENCES external_receipt_batch(org_id,source,id)
);

SET LOCAL search_path TO pams;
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
 credit_batch_id varchar(36) NOT NULL REFERENCES credit_batch(id), actor_id bigint NOT NULL,
 created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, succeeded int NOT NULL, failed int NOT NULL,
 UNIQUE(org_id,source,id)
);
CREATE TABLE external_receipt_item (
 org_id bigint NOT NULL, source varchar(60) NOT NULL, batch_id varchar(36) NOT NULL,
 line_no int NOT NULL, record_id bigint, external_ref varchar(100), result varchar(16) NOT NULL,
 reason varchar(500), PRIMARY KEY(batch_id,line_no),
 FOREIGN KEY(org_id,source,batch_id) REFERENCES external_receipt_batch(org_id,source,id)
);
CREATE UNIQUE INDEX external_ref_once ON external_receipt_item(org_id,source,external_ref) WHERE result='SUCCESS';
CREATE UNIQUE INDEX external_record_once ON external_receipt_item(org_id,source,record_id) WHERE result='SUCCESS';
ALTER TABLE party_followup
 ADD investigation_id bigint GENERATED ALWAYS AS (CASE WHEN record_type='investigation' THEN record_id END) STORED REFERENCES party_investigation(id),
 ADD transfer_id bigint GENERATED ALWAYS AS (CASE WHEN record_type='transfer' THEN record_id END) STORED REFERENCES party_transfer(id),
 ADD FOREIGN KEY(org_id,owner_id) REFERENCES sys_user(org_id,id);
ALTER TABLE external_receipt_batch ADD fingerprint varchar(64) NOT NULL, ADD UNIQUE(org_id,fingerprint);

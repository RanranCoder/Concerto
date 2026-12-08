ALTER TABLE file_record ADD COLUMN upload_request_id varchar(36);
ALTER TABLE file_record ADD COLUMN upload_request_hash varchar(64);

CREATE UNIQUE INDEX uq_file_upload_receipt ON file_record (org_id, uploader_id, upload_request_id);

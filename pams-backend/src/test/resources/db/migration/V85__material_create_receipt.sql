ALTER TABLE material ADD COLUMN create_file_id bigint;
ALTER TABLE material ADD COLUMN create_request_id varchar(36);
ALTER TABLE material ADD COLUMN create_request_hash varchar(64);

CREATE UNIQUE INDEX uq_material_create_receipt
    ON material (org_id, uploader_id, create_file_id, create_request_id);

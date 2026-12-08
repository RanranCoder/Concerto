ALTER TABLE pams.material
    ADD COLUMN create_file_id bigint,
    ADD COLUMN create_request_id varchar(36),
    ADD COLUMN create_request_hash varchar(64);

CREATE UNIQUE INDEX uq_material_create_receipt
    ON pams.material (org_id, uploader_id, create_file_id, create_request_id)
    WHERE create_request_id IS NOT NULL;

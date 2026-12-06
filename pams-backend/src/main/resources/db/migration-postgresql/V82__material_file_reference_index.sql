CREATE INDEX idx_material_org_file ON pams.material (org_id, file_id) WHERE file_id IS NOT NULL;

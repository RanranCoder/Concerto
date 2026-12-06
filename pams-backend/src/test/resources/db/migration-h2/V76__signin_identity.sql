ALTER TABLE activity ADD COLUMN checkin_mode varchar(10);
ALTER TABLE signin ADD COLUMN scan_verification varchar(15);
ALTER TABLE signin ADD COLUMN scan_identity_key varchar(80);
CREATE UNIQUE INDEX uq_signin_scan_identity ON signin (org_id, activity_id, scan_identity_key);

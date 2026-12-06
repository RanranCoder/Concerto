ALTER TABLE pams.activity ADD COLUMN checkin_mode varchar(10);
ALTER TABLE pams.signin ADD COLUMN scan_verification varchar(15);
ALTER TABLE pams.signin ADD COLUMN scan_identity_key varchar(80);

CREATE UNIQUE INDEX uq_signin_scan_identity
    ON pams.signin (org_id, activity_id, scan_identity_key)
    WHERE scan_identity_key IS NOT NULL;

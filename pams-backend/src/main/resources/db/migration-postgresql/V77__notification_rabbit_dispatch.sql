ALTER TABLE pams.notification_outbox ADD COLUMN dispatch_version bigint NOT NULL DEFAULT 0;

CREATE TABLE pams.notification_dispatch (
    org_id bigint NOT NULL,
    job_id bigint NOT NULL REFERENCES pams.notification_outbox(id) ON DELETE CASCADE,
    dispatch_version bigint NOT NULL CHECK (dispatch_version > 0),
    kind varchar(8) NOT NULL CHECK (kind IN ('WORK', 'DEAD')),
    created_at timestamp without time zone NOT NULL DEFAULT clock_timestamp(),
    next_publish_at timestamp without time zone NOT NULL,
    publish_attempts integer NOT NULL DEFAULT 0,
    publish_token varchar(36),
    publish_until timestamp without time zone,
    published_at timestamp without time zone,
    last_error varchar(100),
    PRIMARY KEY (job_id, dispatch_version)
);

CREATE INDEX idx_notification_dispatch_unconfirmed
    ON pams.notification_dispatch (next_publish_at, job_id) WHERE published_at IS NULL;

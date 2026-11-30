package com.pams.module.notification.service;

import com.pams.common.BizException;
import jakarta.annotation.PostConstruct;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import static com.pams.module.notification.service.NotificationDispatchEvent.Kind.DEAD;
import static com.pams.module.notification.service.NotificationDispatchEvent.Kind.WORK;

@Service
@Profile("postgresql & !postgresql-candidate & !test")
@ConditionalOnProperty(name = "pams.notification.rabbit-enabled", havingValue = "true")
public class NotificationDispatchStore {
  private static final List<Integer> RETRY_SECONDS = List.of(30, 120, 600);
  private final JdbcTemplate db;
  private final TransactionTemplate tx;

  record Job(long id, long org, int attempt, boolean expiredRabbitLease) {}
  record Lease(String token, int attempt) {}
  record Publication(NotificationDispatchEvent event, String token, int attempt) {}
  record Backlog(long awaitingPublish, long awaitingClaim) {}

  public NotificationDispatchStore(JdbcTemplate db, PlatformTransactionManager manager) {
    this.db = db;
    this.tx = new TransactionTemplate(manager);
  }

  @PostConstruct
  void requireSchema() {
    db.queryForList("SELECT dispatch_version FROM notification_outbox WHERE false");
    db.queryForList("SELECT job_id FROM notification_dispatch WHERE false");
  }

  // The caller is either the creating business transaction or a transaction holding the job row lock.
  void enqueue(long org, long id) {
    advance(org, id, WORK, 0, null);
  }

  void recover() {
    tx.executeWithoutResult(status -> {
      var jobs = db.query("""
          SELECT id,org_id,attempts,status FROM notification_outbox
          WHERE (status IN ('PENDING','PROCESSING') AND next_attempt_at<=clock_timestamp()
                 AND (lease_until IS NULL OR lease_until<=clock_timestamp()))
             OR (status='LEASED' AND lease_until<=clock_timestamp())
          ORDER BY id LIMIT 50 FOR UPDATE SKIP LOCKED
          """, (row, index) -> new Job(row.getLong(1), row.getLong(2), row.getInt(3),
              row.getString(4).equals("LEASED")));
      for (var job : jobs) {
        if (job.expiredRabbitLease()) {
          retryAfterFailure(job.org(), job.id(), job.attempt(), "LEASE_EXPIRED");
        } else {
          enqueue(job.org(), job.id());
        }
      }
    });
  }

  Lease claim(NotificationDispatchEvent event) {
    return tx.execute(status -> {
      String token = UUID.randomUUID().toString();
      var claimed = db.query("""
          UPDATE notification_outbox
          SET status='LEASED',attempts=attempts+1,lease_token=?,lease_until=clock_timestamp()+interval '60 seconds'
          WHERE id=? AND org_id=? AND dispatch_version=? AND status='QUEUED' AND next_attempt_at<=clock_timestamp()
          RETURNING attempts
          """, (row, index) -> new Lease(token, row.getInt(1)),
          token, event.jobId(), event.orgId(), event.version());
      if (claimed.isEmpty()) return null;
      Lease lease = claimed.getFirst();
      if (lease.attempt() > 1) {
        db.update("""
            INSERT INTO notification_metric(org_id,metric_key,total_value) VALUES(?,'outbox_retry_claims',1)
            ON CONFLICT(org_id,metric_key) DO UPDATE SET total_value=notification_metric.total_value+1
            """, event.orgId());
      }
      return lease;
    });
  }

  void fail(NotificationDispatchEvent event, Lease lease, String reason) {
    tx.executeWithoutResult(status -> {
      var active = db.queryForList("""
          SELECT id FROM notification_outbox WHERE id=? AND org_id=? AND dispatch_version=?
          AND status='LEASED' AND attempts=? AND lease_token=? AND lease_until>clock_timestamp() FOR UPDATE
          """, Long.class, event.jobId(), event.orgId(), event.version(), lease.attempt(), lease.token());
      if (!active.isEmpty()) retryAfterFailure(event.orgId(), event.jobId(), lease.attempt(), reason);
    });
  }

  private void retryAfterFailure(long org, long id, int attempt, String reason) {
    if (attempt > RETRY_SECONDS.size()) {
      advance(org, id, DEAD, 0, reason);
    } else {
      advance(org, id, WORK, RETRY_SECONDS.get(attempt - 1), reason);
    }
  }

  private void advance(long org, long id, NotificationDispatchEvent.Kind kind, int delay, String reason) {
    db.update("""
        WITH advanced AS (
          UPDATE notification_outbox SET dispatch_version=dispatch_version+1,status=?,
            next_attempt_at=clock_timestamp()+(? * interval '1 second'),
            lease_token=NULL,lease_until=NULL,last_error=?
          WHERE id=? AND org_id=?
          RETURNING id,org_id,dispatch_version,next_attempt_at
        )
        INSERT INTO notification_dispatch(org_id,job_id,dispatch_version,kind,next_publish_at)
        SELECT org_id,id,dispatch_version,?,next_attempt_at FROM advanced
        """, kind == WORK ? "QUEUED" : "DEAD", delay, reason, id, org, kind.name());
  }

  Publication claimPublication() {
    String token = UUID.randomUUID().toString();
    return tx.execute(status -> db.query("""
        WITH due AS (
          SELECT d.job_id,d.dispatch_version FROM notification_dispatch d
          JOIN notification_outbox o ON o.id=d.job_id AND o.org_id=d.org_id
          WHERE d.published_at IS NULL AND d.next_publish_at<=clock_timestamp()
            AND (d.publish_until IS NULL OR d.publish_until<=clock_timestamp())
            AND (d.kind='DEAD' OR (o.status='QUEUED' AND o.dispatch_version=d.dispatch_version))
          ORDER BY d.next_publish_at,d.job_id LIMIT 1 FOR UPDATE OF d SKIP LOCKED
        )
        UPDATE notification_dispatch d SET publish_attempts=publish_attempts+1,
          publish_token=?,publish_until=clock_timestamp()+interval '30 seconds'
        FROM due WHERE d.job_id=due.job_id AND d.dispatch_version=due.dispatch_version
        RETURNING d.org_id,d.job_id,d.dispatch_version,d.kind,d.publish_attempts
        """, (row, index) -> new Publication(NotificationDispatchEvent.create(row.getLong(1), row.getLong(2),
            row.getLong(3), NotificationDispatchEvent.Kind.valueOf(row.getString(4))), token, row.getInt(5)),
        token).stream().findFirst().orElse(null));
  }

  void finishPublication(Publication publication, String error) {
    var event = publication.event();
    int delay = Math.min(300, 5 << Math.min(6, publication.attempt() - 1));
    db.update("""
        UPDATE notification_dispatch SET
          published_at=CASE WHEN ? THEN clock_timestamp() ELSE NULL END,
          next_publish_at=clock_timestamp()+(? * interval '1 second'),
          last_error=?,publish_token=NULL,publish_until=NULL
        WHERE org_id=? AND job_id=? AND dispatch_version=? AND publish_token=?
        """, error == null, delay, error, event.orgId(), event.jobId(), event.version(), publication.token());
  }

  Backlog backlog(int ageSeconds) {
    return db.queryForObject("""
        SELECT COUNT(*) FILTER (WHERE d.published_at IS NULL),
               COUNT(*) FILTER (WHERE d.kind='WORK' AND d.published_at IS NOT NULL)
        FROM notification_dispatch d JOIN notification_outbox o ON o.id=d.job_id AND o.org_id=d.org_id
        WHERE (d.kind='DEAD' AND d.published_at IS NULL OR
               d.kind='WORK' AND o.status='QUEUED' AND o.dispatch_version=d.dispatch_version)
          AND COALESCE(d.published_at,
              CASE WHEN d.kind='DEAD' THEN d.created_at ELSE o.next_attempt_at END)
              <=clock_timestamp()-(? * interval '1 second')
        """, (row, index) -> new Backlog(row.getLong(1), row.getLong(2)), ageSeconds);
  }

  // Called by the tenant-authorized operations endpoint inside its audit transaction.
  @Transactional(propagation = Propagation.MANDATORY)
  public int replay(long org, long id, boolean redispatch) {
    var attempts = db.queryForList("""
        SELECT o.attempts FROM notification_outbox o
        WHERE o.org_id=? AND o.id=? AND (
          (NOT ? AND o.status IN ('FAILED','DEAD')) OR
          (? AND o.status='QUEUED' AND EXISTS (
            SELECT 1 FROM notification_dispatch d WHERE d.job_id=o.id AND d.org_id=o.org_id
              AND d.dispatch_version=o.dispatch_version AND d.published_at IS NOT NULL
          ))
        ) FOR UPDATE OF o
        """, Integer.class, org, id, redispatch, redispatch);
    if (attempts.isEmpty()) throw new BizException(409, "记录不存在或当前状态无需重新派发");
    if (!redispatch) {
      db.update("UPDATE notification_outbox SET attempts=0,completed_at=NULL WHERE id=? AND org_id=?", id, org);
    }
    enqueue(org, id);
    return attempts.getFirst();
  }
}

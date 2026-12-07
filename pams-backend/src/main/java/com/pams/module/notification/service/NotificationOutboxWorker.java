package com.pams.module.notification.service;

import com.pams.common.BusinessTime;
import com.pams.config.SqlDialect;
import com.pams.common.OrgContext;
import com.pams.module.notification.repository.NotificationRepository;
import java.time.LocalDateTime;
import java.util.*;
import org.slf4j.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class NotificationOutboxWorker {
  @org.springframework.beans.factory.annotation.Autowired
  private NotificationPolicyService policies;
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private NotificationDispatchStore dispatch;
  private static final Logger log=LoggerFactory.getLogger(NotificationOutboxWorker.class);
  private final JdbcTemplate db;private final NotificationRepository messages;
  private final NotificationVisibility visibility;private final NotificationStreamRegistry streams;
  private final TransactionTemplate tx;private final TransactionTemplate dispatchTx;
  private final Environment environment;
  public NotificationOutboxWorker(JdbcTemplate db,NotificationRepository messages,NotificationVisibility visibility,
      NotificationStreamRegistry streams,PlatformTransactionManager manager,Environment environment) {
    this.db=db;this.messages=messages;this.visibility=visibility;this.streams=streams;this.environment=environment;
    tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    dispatchTx=new TransactionTemplate(manager);
    dispatchTx.setTimeout(30);
  }
  @Scheduled(fixedDelayString="${pams.notification.poll-ms:1000}",initialDelay=3000)
  public void scheduled(){if(!environment.matchesProfiles("test"))tick();}
  public synchronized void tick(){
    if(dispatch==null)process("notification_outbox",false);
    process("notification_delivery",true);
  }
  private void process(String table,boolean delivery) {
    // Deliberate cross-tenant metadata scan. Business reads start in a new tenant transaction below.
    var rows=db.queryForList("SELECT id,org_id,attempts FROM "+table+" WHERE (status='PENDING' OR status='PROCESSING') "
      +"AND next_attempt_at<=CURRENT_TIMESTAMP AND (lease_until IS NULL OR lease_until<CURRENT_TIMESTAMP) ORDER BY id LIMIT 50");
    for(var row:rows) {
      long id=((Number)row.get("id")).longValue(),org=((Number)row.get("org_id")).longValue();
      String lease=UUID.randomUUID().toString();
      int claimed=tx.execute(s->{
        int changed=db.update("UPDATE "+table+" SET status='PROCESSING',lease_token=?,lease_until=?,attempts=attempts+1 "
          +"WHERE id=? AND org_id=? AND status IN ('PENDING','PROCESSING') AND next_attempt_at<=CURRENT_TIMESTAMP AND (lease_until IS NULL OR lease_until<CURRENT_TIMESTAMP)",lease,BusinessTime.now().plusSeconds(60),id,org);
        if(changed>0 && db.queryForObject("SELECT attempts FROM "+table+" WHERE id=? AND org_id=?",Integer.class,id,org)>1)db.update("INSERT INTO notification_metric(org_id,metric_key,total_value) VALUES(?,?,1)" + SqlDialect.upsert(db,"org_id,metric_key","total_value=notification_metric.total_value+1"),org,delivery?"delivery_retry_claims":"outbox_retry_claims");
        return changed;
      });
      if(claimed==0)continue;
      Long previous=OrgContext.get();OrgContext.set(org);
      try {
        if(delivery)deliver(id,org,lease);
        else tx.executeWithoutResult(s->materialize(id,org,lease,null,null));
      } catch(Exception e) {
        log.warn("通知处理失败，保留重试 table={} id={} error={}",table,id,e.getClass().getSimpleName());
        int attempt=((Number)row.get("attempts")).intValue()+1;
        long[] delays={5,30,120,600,1800};
        tx.executeWithoutResult(s->db.update("UPDATE "+table+" SET status=?,next_attempt_at=?,lease_token=NULL,lease_until=NULL,last_error=? WHERE id=? AND org_id=? AND lease_token=?",
          attempt>=6?"FAILED":"PENDING",BusinessTime.now().plusSeconds(delays[Math.min(attempt-1,4)]),e.getClass().getSimpleName(),id,org,lease));
      } finally {if(previous==null)OrgContext.clear();else OrgContext.set(previous);}
    }
  }
  void materializeDispatched(NotificationDispatchEvent event, NotificationDispatchStore.Lease lease) {
    Long previous=OrgContext.get();
    OrgContext.set(event.orgId());
    try {
      dispatchTx.executeWithoutResult(status -> materialize(event.jobId(),event.orgId(),lease.token(),event.version(),lease.attempt()));
    } finally {
      if(previous==null)OrgContext.clear();else OrgContext.set(previous);
    }
  }

  private void materialize(long id,long org,String lease,Long version,Integer attempt) {
    String activeDispatch = version==null ? "" :
        " AND status='LEASED' AND dispatch_version=? AND attempts=? AND lease_until>clock_timestamp()";
    Object[] claim = version==null ? new Object[]{id,org,lease} : new Object[]{id,org,lease,version,attempt};
    var rows=db.queryForList("SELECT message_id FROM notification_outbox WHERE id=? AND org_id=? AND lease_token=?"
        +activeDispatch+" FOR UPDATE",claim);
    if(rows.isEmpty())return;
    long message=((Number)rows.getFirst().get("message_id")).longValue();
    var n=messages.findById(message).orElseThrow();
    if(!Objects.equals(n.getOrgId(),org))throw new IllegalStateException("notification tenant mismatch");
    var recipients=db.queryForList("SELECT user_id FROM notification_outbox_recipient WHERE outbox_id=?",Long.class,id);
    int skipped=0,duplicate=0;
    var policy=policies==null?null:policies.get();
    boolean silent=policy!=null && NotificationPolicyService.INFORMATION.contains(n.getType()) && !NotificationPolicyService.allowImmediate(policy,n.getType(),n.getCreatedAt(),LocalDateTime.now(PendingWorkService.ZONE));
    for(Long uid:recipients) {
      if(!visibility.canRead(uid,n)){skipped++;continue;}
      if(db.queryForObject("SELECT COUNT(*) FROM notification_inbox WHERE org_id=? AND message_id=? AND user_id=?",Long.class,org,message,uid)>0)duplicate++;
      db.update("INSERT INTO notification_inbox(org_id,message_id,user_id,created_at,silent_at_materialization) VALUES(?,?,?,?,?) "
        +SqlDialect.insertOnce(db,"org_id,message_id,user_id","user_id"),org,message,uid,n.getCreatedAt(),silent);
      db.update("INSERT INTO notification_delivery(org_id,message_id,user_id,status,next_attempt_at,created_at) VALUES(?,?,?,'PENDING',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) "
        +SqlDialect.insertOnce(db,"org_id,message_id,user_id","user_id"),org,message,uid);
    }
    if(duplicate>0)db.update("INSERT INTO notification_metric(org_id,metric_key,total_value) VALUES(?,'inbox_duplicate_hits',?)" + SqlDialect.upsert(db,"org_id,metric_key","total_value=notification_metric.total_value+?"),org,duplicate,duplicate);
    var completion = new ArrayList<Object>();
    completion.add(recipients.size());
    completion.add(skipped);
    completion.addAll(Arrays.asList(claim));
    int complete=db.update("UPDATE notification_outbox SET status='COMPLETED',lease_token=NULL,lease_until=NULL,last_error=NULL,completed_at=CURRENT_TIMESTAMP,recipient_count=?,skipped_count=? WHERE id=? AND org_id=? AND lease_token=?"
        +activeDispatch,completion.toArray());
    if(complete!=1)throw new IllegalStateException("Notification execution lease is no longer valid");
  }
  private void deliver(long id,long org,String lease) {
    var rows=db.queryForList("SELECT user_id FROM notification_delivery WHERE id=? AND org_id=? AND lease_token=?",id,org,lease);
    if(rows.isEmpty())return;
    long uid=((Number)rows.getFirst().get("user_id")).longValue();
    // Network writes occur outside a database transaction. A failed/disconnected stream recovers through REST.
    String status=streams.changed(org,uid)?"SIGNAL_QUEUED":"OFFLINE_SKIPPED";
    tx.executeWithoutResult(s->db.update("UPDATE notification_delivery SET status=?,lease_token=NULL,lease_until=NULL,completed_at=CURRENT_TIMESTAMP WHERE id=? AND org_id=? AND lease_token=?",status,id,org,lease));
  }
}

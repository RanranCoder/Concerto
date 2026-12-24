package com.pams.module.notification.service;

import com.pams.config.SqlDialect;
import com.pams.common.*;
import com.pams.module.notification.dto.*;
import com.pams.module.notification.entity.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Predicate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly=true)
public class NotificationService {
  private static final String VISIBLE_PACK_NOTICES = " AND ((n.type<>'PARTY_SUMMARY' AND "
      + "(n.entity_type IS NULL OR n.entity_type NOT LIKE 'PARTY!_%' ESCAPE '!')) OR EXISTS "
      + "(SELECT 1 FROM org_domain_pack p WHERE p.org_id=n.org_id AND p.pack_code='party' AND p.enabled=1))";
  private static final String INBOX = """
       FROM notification_inbox i JOIN notification n ON n.id=i.message_id AND n.org_id=i.org_id
      """;
  private static final String PAGE_FIELDS = """
      SELECT n.*,i.read_at AS personal_read_at,i.silent_at_materialization AS personal_silent,
             u.real_name AS sender_name,
             EXISTS (SELECT 1 FROM notification_preference pref
                       WHERE pref.org_id=i.org_id AND pref.user_id=i.user_id
                         AND pref.event_type=n.type AND pref.enabled=FALSE) AS preference_disabled,
             CASE WHEN n.type='ANNOUNCEMENT' THEN EXISTS (
                 SELECT 1 FROM announcement a WHERE a.org_id=n.org_id AND a.id=n.entity_id
                 AND a.deleted=0 AND (a.important=TRUE OR a.require_confirmation=TRUE)
             ) END AS announcement_immediate,
             CASE WHEN n.type='PLAN_SUBMITTED' THEN COALESCE((
                 SELECT CASE WHEN p.status='PENDING' AND r.approved IS NULL THEN 'open'
                             WHEN p.status IN ('WITHDRAWN','REJECTED') THEN 'cancelled' ELSE 'completed' END
                 FROM activity_plan p JOIN activity_plan_review r ON r.plan_id=p.id
                 WHERE p.org_id=n.org_id AND p.id=n.entity_id AND r.reviewer_id=i.user_id
             ),'completed')
               WHEN n.type IN ('TASK_ASSIGNED','TASK_CHANGED','TASK_DUE_REMINDER','TASK_OVERDUE_REMINDER')
               THEN COALESCE((
                 SELECT CASE WHEN t.terminated_at IS NOT NULL THEN 'cancelled' WHEN t.status='DONE' THEN 'completed'
                             WHEN t.assignee_user_id IS NULL OR t.assignee_user_id=i.user_id THEN 'open'
                             ELSE 'cancelled' END
                 FROM task t WHERE t.org_id=n.org_id AND t.id=n.entity_id AND t.deleted=0
               ),'cancelled')
             END AS action_state,
             CASE WHEN n.type IN ('TASK_DUE_REMINDER','TASK_OVERDUE_REMINDER','TASK_OVERDUE_DIGEST',
                                  'SCHEDULE_START_REMINDER','ARTICLE_DEADLINE_REMINDER')
             THEN EXISTS (
                 SELECT 1 FROM notification_reminder r JOIN notification_reminder_source s
                   ON s.org_id=r.org_id AND s.resource_type=r.resource_type AND s.resource_id=r.resource_id
                 WHERE r.org_id=i.org_id AND r.message_id=n.id AND r.user_id=i.user_id
                   AND r.generation=s.generation AND s.active=TRUE
                   AND (r.expires_at IS NULL OR r.expires_at>CURRENT_TIMESTAMP)
             ) ELSE TRUE END AS current_reminder
      """;
  @org.springframework.beans.factory.annotation.Autowired
  private NotificationPolicyService policies;
  private final JdbcTemplate db;
  private final NotificationPipeline pipeline;
  private final NotificationVisibility visibility;
  public NotificationService(JdbcTemplate db,NotificationPipeline pipeline,NotificationVisibility visibility) {
    this.db=db;this.pipeline=pipeline;this.visibility=visibility;
  }
  @Transactional
  public Notification createAndSave(NotificationType type,String title,String content,String entity,Long id,
                                    Long sender,Long user,String role,Long dept) {
    return pipeline.record(type,title,content,entity,id,sender,user,role,dept);
  }
  public List<NotificationVO> findForUser(Long uid,String role,Long dept) {
    return pageForUser(uid,role,dept,null,1,50).getRecords();
  }
  public long countUnreadForUser(Long uid,String role,Long dept) {
    return db.queryForObject("SELECT COUNT(*) FROM notification_inbox i JOIN notification n ON n.id=i.message_id AND n.org_id=i.org_id "
      +"WHERE i.org_id=? AND i.user_id=? AND i.read_at IS NULL AND i.archived_at IS NULL AND n.deleted=0"
      + VISIBLE_PACK_NOTICES,Long.class,NotificationPipeline.org(),uid);
  }
  public PageResult<NotificationVO> pageForUser(Long uid,String role,Long dept,NotificationType type,int page,int size) {
    int current = PageBounds.page(page), limit = PageBounds.size(size);
    String where=" WHERE i.org_id=? AND i.user_id=? AND n.deleted=0"+VISIBLE_PACK_NOTICES+(type==null?"":" AND n.type=?");
    var args=new ArrayList<Object>(List.of(NotificationPipeline.org(),uid));if(type!=null)args.add(type.name());
    PageResult<NotificationVO> result=new PageResult<>();result.setCurrent(current);result.setSize(limit);
    result.setTotal(db.queryForObject("SELECT COUNT(*)"+INBOX+where,Long.class,args.toArray()));
    long offset = (long) (current - 1) * limit;
    if (offset >= result.getTotal()) {
      result.setRecords(List.of());
      return result;
    }
    args.add(limit);args.add(offset);
    var policy=policies==null?null:policies.get();var now=java.time.LocalDateTime.now(PendingWorkService.ZONE);
    var canRead = visibility.forRecipient(uid);
    result.setRecords(db.query(PAGE_FIELDS + INBOX
      + " LEFT JOIN sys_user u ON u.id=n.sender_id AND u.org_id=n.org_id AND u.deleted=0 "
      + where +" ORDER BY i.created_at DESC,i.id DESC LIMIT ? OFFSET ?",
      (rs,row)->toVO(rs,canRead,policy,now),args.toArray()));
    return result;
  }
  private NotificationVO toVO(ResultSet rs,Predicate<Notification> canRead,NotificationPolicyService.Policy policy,LocalDateTime now) throws SQLException {
    Notification n=new Notification();n.setId(rs.getLong("id"));n.setOrgId(rs.getLong("org_id"));
    n.setType(NotificationType.valueOf(rs.getString("type")));n.setEntityType(rs.getString("entity_type"));
    n.setEntityId(rs.getObject("entity_id",Long.class));n.setActivityId(rs.getObject("activity_id",Long.class));
    NotificationVO v=new NotificationVO();v.setId(n.getId());v.setType(n.getType().name());
    v.setRead(rs.getObject("personal_read_at",LocalDateTime.class)!=null);v.setCreatedAt(rs.getObject("created_at",LocalDateTime.class));
    v.setPriority(n.getType().name().contains("CANCEL")?"URGENT":"NORMAL");
    if(!canRead.test(n)) {
      v.setTitle("业务通知");v.setContent("当前没有该业务内容的查看权限");return v;
    }
    v.setTitle(rs.getString("title"));v.setContent(rs.getString("content"));v.setSenderName(rs.getString("sender_name"));
    v.setNotify(!rs.getBoolean("preference_disabled"));
    if(n.getType()==NotificationType.GOVERNANCE_CHANGED)v.setNotify(true);
    if(n.getType()==NotificationType.ANNOUNCEMENT && !rs.getBoolean("announcement_immediate"))v.setNotify(false);
    v.setEntityType(n.getEntityType());v.setEntityId(n.getEntityId());v.setActivityId(n.getActivityId());
    v.setActionState(rs.getString("action_state"));
    if((n.getType()==NotificationType.PLAN_SUBMITTED || n.getType()==NotificationType.TASK_ASSIGNED) && !"open".equals(v.getActionState())) v.setNotify(false);
    if(Set.of(NotificationType.TASK_DUE_REMINDER,NotificationType.TASK_OVERDUE_REMINDER,NotificationType.TASK_OVERDUE_DIGEST,NotificationType.SCHEDULE_START_REMINDER,NotificationType.ARTICLE_DEADLINE_REMINDER).contains(n.getType())) {
      if(!rs.getBoolean("current_reminder") || "completed".equals(v.getActionState()) || "cancelled".equals(v.getActionState()))v.setNotify(false);
    }
    if(policy!=null && !NotificationPolicyService.allowImmediate(policy,n.getType(),v.getCreatedAt(),now))v.setNotify(false);
    if(rs.getBoolean("personal_silent"))v.setNotify(false);
    return v;
  }
  @Transactional
  public void markAsRead(Long id,Long uid) {
    long org=NotificationPipeline.org();
    if(db.queryForObject("SELECT COUNT(*) FROM notification_inbox WHERE org_id=? AND user_id=? AND message_id=?",Long.class,org,uid,id)==0)
      throw new BizException(2050,"通知不存在");
    if(db.update("UPDATE notification_inbox SET read_at=CURRENT_TIMESTAMP WHERE org_id=? AND user_id=? AND message_id=? AND read_at IS NULL",org,uid,id)>0)
      pipeline.invalidate(uid);
  }
  @Transactional
  public void markAllAsRead(Long uid,String role,Long dept) {
    if(db.update("UPDATE notification_inbox SET read_at=CURRENT_TIMESTAMP WHERE org_id=? AND user_id=? AND read_at IS NULL"
        + " AND EXISTS (SELECT 1 FROM notification n WHERE n.org_id=notification_inbox.org_id"
        + " AND n.id=notification_inbox.message_id" + VISIBLE_PACK_NOTICES + ")",NotificationPipeline.org(),uid)>0)
      pipeline.invalidate(uid);
  }
  public List<NotificationPreferenceVO> getPreferences(Long uid) {
    Map<String,Boolean> prefs=new HashMap<>();
    db.query("SELECT event_type,enabled FROM notification_preference WHERE org_id=? AND user_id=?",rs->{prefs.put(rs.getString(1),rs.getBoolean(2));},NotificationPipeline.org(),uid);
    return Arrays.stream(NotificationType.values()).map(t->NotificationPreferenceVO.of(t.name(),t==NotificationType.SYSTEM || t==NotificationType.GOVERNANCE_CHANGED || prefs.getOrDefault(t.name(),true),t==NotificationType.SYSTEM || t==NotificationType.GOVERNANCE_CHANGED)).toList();
  }
  @Transactional
  public void savePreferences(Long uid,List<NotificationPreferenceVO> prefs) {
    if(prefs==null)return;
    for(var p:prefs) {
      if(p==null || p.getType()==null)continue;
      NotificationType t;try{t=NotificationType.valueOf(p.getType());}catch(IllegalArgumentException e){continue;}
      if(t==NotificationType.SYSTEM || t==NotificationType.GOVERNANCE_CHANGED)continue;
      db.update("INSERT INTO notification_preference(org_id,user_id,event_type,enabled) VALUES(?,?,?,?) "
        +SqlDialect.upsert(db,"org_id,user_id,event_type","enabled=?"),NotificationPipeline.org(),uid,t.name(),p.isEnabled(),p.isEnabled());
    }
  }
}

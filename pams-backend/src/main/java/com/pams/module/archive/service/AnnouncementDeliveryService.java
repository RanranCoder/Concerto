package com.pams.module.archive.service;

import com.pams.config.SqlDialect;
import com.pams.common.*;
import com.pams.module.archive.dto.AnnouncementRequest;
import com.pams.module.archive.entity.Announcement;
import com.pams.module.notification.entity.NotificationType;
import com.pams.module.notification.service.NotificationPipeline;
import com.pams.module.permission.service.TenantAuthorizationService;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AnnouncementDeliveryService {
  private final JdbcTemplate db;private final TenantAuthorizationService auth;private final NotificationPipeline pipeline;
  public AnnouncementDeliveryService(JdbcTemplate db,TenantAuthorizationService auth,NotificationPipeline pipeline){this.db=db;this.auth=auth;this.pipeline=pipeline;}
  @Transactional
  public void publish(Announcement a,AnnouncementRequest req,Long sender) {
    long org=NotificationPipeline.org();
    Set<Long> selected=new LinkedHashSet<>(Objects.requireNonNullElse(req.getAudienceUserIds(),List.of()));
    var departments=Objects.requireNonNullElse(req.getAudienceDeptIds(),List.<Long>of());
    if(!req.isAudienceAll() && selected.isEmpty() && departments.isEmpty())throw new BizException(400,"请选择公告通知受众");
    for(Long uid:selected)if(uid==null || db.queryForObject("SELECT COUNT(*) FROM sys_user WHERE org_id=? AND id=? AND status=1 AND deleted=0",Long.class,org,uid)==0)throw new BizException(400,"公告受众包含无效账号");
    for(Long dept:departments)if(dept==null || db.queryForObject("SELECT COUNT(*) FROM sys_department WHERE org_id=? AND id=?",Long.class,org,dept)==0)throw new BizException(400,"公告受众包含无效部门");
    for(var row:db.queryForList("SELECT id,dept_id FROM sys_user WHERE org_id=? AND status=1 AND deleted=0",org)) {
      long uid=((Number)row.get("id")).longValue();
      Long dept=row.get("dept_id")==null?null:((Number)row.get("dept_id")).longValue();
      if(Objects.equals(sender,uid) || !(req.isAudienceAll() || selected.contains(uid) || (dept!=null && departments.contains(dept))) || !auth.business(uid).contains("notice:view"))continue;
      if(a.isRequireConfirmation())db.update("INSERT INTO announcement_receipt(org_id,announcement_id,user_id,version) VALUES(?,?,?,?)"
        +SqlDialect.insertOnce(db,"org_id,announcement_id,user_id,version","user_id"),org,a.getId(),uid,a.getConfirmationVersion());
      pipeline.record(NotificationType.ANNOUNCEMENT,req.isImportantCorrection()?"公告重要更正":"新公告",
          "《"+a.getTitle()+"》"+(a.isRequireConfirmation()?"需要你单独确认，请查看公告。":"已发布，请查看公告。"),"ANNOUNCEMENT",a.getId(),sender,uid,null,null);
      pipeline.invalidate(uid);
    }
  }
  public List<Map<String,Object>> receipts(long id,long uid) {
    long org=NotificationPipeline.org();requireReader(uid,org);
    // Only one's own confirmation state is exposed by this endpoint.
    return db.queryForList("SELECT r.version,r.confirmed_at FROM announcement_receipt r JOIN announcement a ON a.id=r.announcement_id AND a.org_id=r.org_id WHERE r.org_id=? AND r.announcement_id=? AND r.user_id=? AND r.invalid_reason IS NULL AND a.deleted=0 AND a.require_confirmation=TRUE AND r.version=a.confirmation_version",org,id,uid);
  }
  public record Reminder(int version,int round,List<Long> userIds) {}

  @Transactional
  public Map<String,Object> followUp(long id,long actor,Reminder request) {
    long org=NotificationPipeline.org();
    requireReader(actor,org);
    if(!auth.business(actor).contains("notice:manage")) throw new BizException(403,"无公告管理权");
    var versions=db.queryForList("""
        SELECT confirmation_version FROM announcement WHERE org_id=? AND id=?
          AND deleted=0 AND require_confirmation=TRUE FOR UPDATE
        """,Integer.class,org,id);
    if(versions.isEmpty()) throw new BizException(404,"本轮公告不存在");
    int version=versions.getFirst();
    int round=db.queryForObject("""
        SELECT COALESCE(MAX(round_no),0) FROM announcement_reminder
        WHERE org_id=? AND announcement_id=? AND version=?
        """,Integer.class,org,id,version);
    if(request!=null) {
      if(request.version()!=version || request.round()>round+1) throw new BizException(409,"请刷新公告轮次");
      if(request.round()<1 || request.userIds()==null || request.userIds().isEmpty())
        throw new BizException(400,"请选择催办对象");
    }
    var selected=request==null ? Set.<Long>of() : new HashSet<>(request.userIds());
    if(request!=null && request.round()<=round) {
      selected.removeAll(db.queryForList("""
          SELECT user_id FROM announcement_reminder WHERE org_id=? AND announcement_id=? AND version=? AND round_no=?
          """,Long.class,org,id,version,request.round()));
    }
    var rows=db.queryForList("""
        SELECT r.user_id,u.real_name,r.confirmed_at,r.invalid_reason FROM announcement_receipt r
        LEFT JOIN sys_user u ON u.org_id=r.org_id AND u.id=r.user_id
        WHERE r.org_id=? AND r.announcement_id=? AND r.version=? ORDER BY r.user_id
        """,org,id,version);
    int confirmed=0,invalid=0;
    for(var row:rows) {
      long uid=((Number)row.get("user_id")).longValue();
      if(row.get("confirmed_at")!=null){confirmed++;continue;}
      if(row.get("invalid_reason")!=null){invalid++;continue;}
      if(!auth.valid(uid) || !auth.business(uid).contains("notice:view")) {
        String reason=auth.valid(uid)?"公告访问权已撤销":"账号已失效";
        db.update("""
            UPDATE announcement_receipt SET invalid_reason=?,invalid_at=CURRENT_TIMESTAMP
            WHERE org_id=? AND announcement_id=? AND version=? AND user_id=?
            """,reason,org,id,version,uid);
        row.put("invalid_reason",reason);
        invalid++;
      } else if(request!=null && request.round()>=round && selected.contains(uid)) {
        db.update("""
            INSERT INTO announcement_reminder(org_id,announcement_id,version,user_id,round_no,actor_id)
            VALUES(?,?,?,?,?,?)
            """,org,id,version,uid,request.round(),actor);
        pipeline.record(NotificationType.ANNOUNCEMENT,"公告确认提醒",
            "请确认公告 #"+id+" 第 "+version+" 版（第 "+request.round()+" 轮提醒）",
            "ANNOUNCEMENT",id,actor,uid,null,null);
        pipeline.invalidate(uid);
      }
    }
    return Map.of("version",version,"total",rows.size(),"confirmed",confirmed,"invalid",invalid,
        "pending",rows.size()-confirmed-invalid,"items",rows,"history",db.queryForList("""
          SELECT user_id,actor_id,round_no,created_at FROM announcement_reminder
          WHERE org_id=? AND announcement_id=? AND version=? ORDER BY round_no DESC,user_id
          """,org,id,version));
  }

  private void requireReader(long uid,long org) {
    if(!auth.valid(uid) || ((Number)auth.identity(uid).get("org_id")).longValue()!=org || !auth.business(uid).contains("notice:view"))throw new BizException(403,"没有公告访问权限");
  }
  @Transactional
  public void confirm(long id,int version,long uid) {
    long org=NotificationPipeline.org();requireReader(uid,org);
    var current=db.queryForList("SELECT confirmation_version FROM announcement WHERE org_id=? AND id=? AND deleted=0 AND require_confirmation=TRUE FOR UPDATE",org,id);
    if(current.isEmpty() || ((Number)current.getFirst().get("confirmation_version")).intValue()!=version)throw new BizException(409,"公告已变更，请重新查看后确认");
    if(db.queryForObject("SELECT COUNT(*) FROM announcement_receipt WHERE org_id=? AND announcement_id=? AND user_id=? AND version=? AND invalid_reason IS NULL",Long.class,org,id,uid,version)==0)throw new BizException(403,"不在本轮确认受众中");
    db.update("UPDATE announcement_receipt SET confirmed_at=COALESCE(confirmed_at,CURRENT_TIMESTAMP) WHERE org_id=? AND announcement_id=? AND user_id=? AND version=?",org,id,uid,version);
    pipeline.invalidate(uid);
  }
}

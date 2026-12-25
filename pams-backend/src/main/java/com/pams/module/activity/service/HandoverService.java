package com.pams.module.activity.service;

import com.pams.common.BizException;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.notification.service.NotificationPipeline;
import com.pams.module.permission.service.TenantAuthorizationService;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class HandoverService {
    private final JdbcTemplate db;
    private final TenantAuthorizationService auth;
    private final NotificationPipeline pipeline;
    private final TaskService tasks;
    private final PlanHandoffService plans;

    public HandoverService(JdbcTemplate db,TenantAuthorizationService auth,TaskService tasks,PlanHandoffService plans,
                           NotificationPipeline pipeline) {
        this.pipeline=pipeline;
        this.db=db;
        this.auth=auth;
        this.tasks=tasks;
        this.plans=plans;
    }

    public record Request(@Positive long fromUserId,@Positive long toUserId,Long sessionId,String baseline,String operationId) {}
    public record Decision(boolean accept,@NotBlank @Size(max=500) String reason) {}
    public record Duty(String type,long id,long revision,long activityId,String title,long ownerId) {}
    public record Preview(boolean allowed,List<String> blockers,List<String> warnings,List<Duty> items,String baseline) {}

    private void check(long org,long user,boolean manager) {
        if (!auth.valid(user) || !Objects.equals(auth.identity(user).get("org_id"),org)
                || manager && !auth.capabilities(user).contains("org:manage"))
            throw new BizException(403,"账号或组织管理权已失效");
    }

    public static List<Duty> scan(JdbcTemplate db,long org,long from) {
        return responsibilities(db,org,from);
    }

    public static List<Duty> orphaned(JdbcTemplate db,long org) {
        return responsibilities(db,org,null);
    }

    private static List<Duty> responsibilities(JdbcTemplate db,long org,Long from) {
        String scope=from==null ? "(u.status=0 OR u.deleted<>0)" : "u.id=?";
        return db.query("""
            SELECT d.* FROM (
              SELECT 'TASK' AS kind,t.id,t.revision,t.activity_id,t.name,t.assignee_user_id AS responsible FROM task t
              JOIN activity a ON a.org_id=t.org_id AND a.id=t.activity_id
              WHERE t.org_id=? AND t.deleted=0 AND t.terminated_at IS NULL
              AND t.status<>'DONE' AND COALESCE(t.progress,0)<100 AND a.deleted=0
              AND a.cancelled_at IS NULL AND a.status<>'ARCHIVED'
            UNION ALL
              SELECT 'PLAN',p.id,p.revision,p.activity_id,a.name,COALESCE(p.managing_owner_id,p.owner_id,p.submitter_id,a.created_by)
              FROM activity_plan p JOIN activity a ON a.org_id=p.org_id AND a.id=p.activity_id
              WHERE p.org_id=? AND a.deleted=0 AND a.cancelled_at IS NULL AND a.status<>'ARCHIVED'
              AND NOT EXISTS (SELECT 1 FROM activity_plan n WHERE n.org_id=p.org_id
                AND n.activity_id=p.activity_id AND n.version>p.version)
            UNION ALL
              SELECT 'EXCEPTION',e.id,e.revision,e.activity_id,a.name,e.owner_id FROM activity_exception e
              JOIN activity a ON a.org_id=e.org_id AND a.id=e.activity_id
              WHERE e.org_id=? AND e.status IN ('OPEN','TRANSFERRED') AND a.deleted=0
            UNION ALL
              SELECT 'ARTICLE',r.id,r.revision,COALESCE(r.activity_id,0),r.title,r.author_id FROM article r
              LEFT JOIN activity a ON a.org_id=r.org_id AND a.id=r.activity_id
              WHERE r.org_id=? AND r.deleted=0 AND r.status IN ('DRAFT','REJECTED')
                AND (r.activity_id IS NULL OR (a.deleted=0 AND a.cancelled_at IS NULL))
            ) d JOIN sys_user u ON u.org_id=? AND u.id=d.responsible WHERE
            """+scope+" ORDER BY d.kind,d.id",
            (r,n)->new Duty(r.getString(1),r.getLong(2),r.getLong(3),r.getLong(4),r.getString(5),r.getLong(6)),
            from==null ? new Object[]{org,org,org,org,org} : new Object[]{org,org,org,org,org,from});
    }

    public static boolean unfinished(JdbcTemplate db,long org,long from) {
        if(!scan(db,org,from).isEmpty()) return true;
        var now=com.pams.common.BusinessTime.now();
        return !db.queryForList("""
            SELECT s.id FROM schedule_person p JOIN schedule s ON s.org_id=p.org_id AND s.id=p.schedule_id
            WHERE p.org_id=? AND p.user_id=? AND s.status='PUBLISHED' AND
              (s.schedule_date>? OR (s.schedule_date=? AND (s.end_time IS NULL OR s.end_time>?)))
            UNION ALL
            SELECT p.id FROM activity_plan p JOIN activity_plan_review r ON r.plan_id=p.id
              JOIN activity a ON a.org_id=p.org_id AND a.id=p.activity_id
            WHERE p.org_id=? AND r.reviewer_id=? AND r.approved IS NULL AND p.status='PENDING'
              AND a.deleted=0 AND a.cancelled_at IS NULL AND a.status<>'ARCHIVED'
              AND NOT EXISTS(SELECT 1 FROM activity_plan n WHERE n.org_id=p.org_id
                AND n.activity_id=p.activity_id AND n.version>p.version)
            """,org,from,now.toLocalDate(),now.toLocalDate(),now.toLocalTime(),org,from).isEmpty();
    }

    public Preview preview(Request req,long actor) {
        long org=NotificationPipeline.org();
        check(org,actor,true);
        check(org,req.toUserId(),false);
        if(req.fromUserId()==req.toUserId()) throw new BizException(400,"不能交给本人");
        if(db.queryForList("SELECT id FROM sys_user WHERE org_id=? AND id=?",org,req.fromUserId()).isEmpty()
                || req.sessionId()!=null && db.queryForList("SELECT id FROM member_session WHERE org_id=? AND id=? AND deleted=0",
                org,req.sessionId()).isEmpty()) throw new BizException(404,"用户或届别不存在");
        var duties=new ArrayList<Duty>();
        var warnings=new ArrayList<String>();
        warnings.add("按账号汇总跨届责任，治理权限须另行委派。排班与策划审核人请在原业务中调整。");
        var rights=auth.business(req.toUserId());
        for(var d:scan(db,org,req.fromUserId())) {
            if(eligible(db,org,d,req.toUserId(),rights)) duties.add(d);
            else warnings.add(d.type()+" #"+d.id()+" 接收资格不足，本批不移交，请另选接收人");
        }
        var blockers=duties.isEmpty()?List.of("没有适合该接收人的交接事项"):List.<String>of();
        var key=org+"/"+actor+"/"+req.fromUserId()+"/"+req.toUserId()+"/"+req.sessionId()+"/"+duties;
        return new Preview(blockers.isEmpty(),blockers,warnings,duties,UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString());
    }

    private boolean eligible(long org,Duty duty,long uid) {
        return eligible(db,org,duty,uid,auth.business(uid));
    }

    public static boolean eligible(JdbcTemplate db,long org,Duty duty,long uid,Set<String> rights) {
        return switch(duty.type()) {
            case "TASK" -> rights.contains("task:view") && (rights.contains("task:progress") || rights.contains("task:manage")) && !db.queryForList("""
                SELECT t.id FROM task t JOIN sys_user u ON u.org_id=t.org_id AND u.dept_id=t.dept_id
                WHERE t.org_id=? AND t.id=? AND u.id=?
                """,org,duty.id(),uid).isEmpty();
            case "PLAN" -> rights.containsAll(Set.of("plan:view","plan:edit","plan:submit","activity:view"))
                && db.queryForList("""
                    SELECT p.id FROM activity_plan p JOIN activity_plan_review r ON r.plan_id=p.id
                    WHERE p.org_id=? AND p.id=? AND p.status='PENDING' AND r.reviewer_id=?
                    """,org,duty.id(),uid).isEmpty();
            case "EXCEPTION" -> rights.containsAll(Set.of("activity:view","activity:transition"));
            case "ARTICLE" -> rights.containsAll(Set.of("content:view","article:edit","article:submit","article:publish"));
            default -> false;
        };
    }

    private void lock(long org) {
        db.queryForList("SELECT id FROM organization WHERE id=? FOR UPDATE",org);
    }

    public long create(Request req,long actor) {
        long org=NotificationPipeline.org();
        lock(org);
        check(org,actor,true);
        if(req.operationId()==null || req.operationId().isBlank() || req.operationId().length()>64)
            throw new BizException(400,"缺少操作号");
        var existing=db.queryForList("SELECT * FROM handover_batch WHERE org_id=? AND operation_id=?",org,req.operationId());
        if(!existing.isEmpty()) {
            var row=existing.getFirst();
            if(!Objects.equals(actor,row.get("actor_id")) || !Objects.equals(req.baseline(),row.get("baseline"))
                    || !Objects.equals(req.fromUserId(),row.get("from_user_id")) || !Objects.equals(req.sessionId(),row.get("session_id"))
                    || db.queryForList("SELECT id FROM handover_item WHERE org_id=? AND batch_id=? AND to_user_id=?",
                    org,row.get("id"),req.toUserId()).isEmpty()) throw new BizException(409,"操作号冲突");
            return (long)row.get("id");
        }
        var snapshot=preview(req,actor);
        if(!snapshot.allowed() || !snapshot.baseline().equals(req.baseline())) throw new BizException(409,"请重新预览");
        db.update("""
            INSERT INTO handover_batch(org_id,from_user_id,session_id,operation_id,actor_id,baseline)
            VALUES(?,?,?,?,?,?)
            """,org,req.fromUserId(),req.sessionId(),req.operationId(),actor,snapshot.baseline());
        long batch=db.queryForObject("SELECT id FROM handover_batch WHERE org_id=? AND operation_id=?",Long.class,org,req.operationId());
        for(var d:snapshot.items()) {
            db.update("""
                UPDATE handover_item SET status='SUPERSEDED',revision=revision+1,updated_at=CURRENT_TIMESTAMP
                WHERE org_id=? AND object_type=? AND object_id=? AND status='PENDING'
                """,org,d.type(),d.id());
            db.update("""
                INSERT INTO handover_item(org_id,batch_id,object_type,object_id,source_revision,to_user_id)
                VALUES(?,?,?,?,?,?)
                """,org,batch,d.type(),d.id(),d.revision(),req.toUserId());
        }
        closeFinished(org);
        pipeline.record(com.pams.module.notification.entity.NotificationType.SYSTEM,"待确认的交接",
                "请逐项核对交接批次 #"+batch+"，共 "+snapshot.items().size()+" 项。","HANDOVER",
                batch,actor,req.toUserId(),null,null);
        pipeline.invalidate(req.toUserId());
        return batch;
    }

    private void closeFinished(long org) {
        db.update("""
            UPDATE handover_batch SET status='CLOSED',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE org_id=? AND status='OPEN' AND NOT EXISTS (SELECT 1 FROM handover_item i
            WHERE i.org_id=handover_batch.org_id AND i.batch_id=handover_batch.id AND i.status='PENDING')
            """,org);
    }

    public List<Map<String,Object>> list(long actor) {
        long org=NotificationPipeline.org();
        check(org,actor,false);
        return db.queryForList("""
            SELECT i.*,b.from_user_id,b.session_id FROM handover_item i
            JOIN handover_batch b ON b.org_id=i.org_id AND b.id=i.batch_id
            WHERE i.org_id=? AND (i.to_user_id=? OR ?=1) ORDER BY i.id DESC
            """,org,actor,auth.capabilities(actor).contains("org:manage")?1:0);
    }

    public void decide(long batch,long item,Decision input,ToolContext actor) {
        long org=NotificationPipeline.org(),uid=actor.getUserId();
        lock(org);
        check(org,uid,false);
        var rows=db.queryForList("""
            SELECT i.*,b.from_user_id,b.actor_id FROM handover_item i JOIN handover_batch b
            ON b.org_id=i.org_id AND b.id=i.batch_id WHERE i.org_id=? AND i.batch_id=? AND i.id=? AND i.to_user_id=? FOR UPDATE
            """,org,batch,item,uid);
        if(rows.isEmpty()) throw new BizException(404,"交接项不存在");
        var row=rows.getFirst();
        String status=input.accept()?"ACCEPTED":"REJECTED";
        if(status.equals(row.get("status")) && input.reason().equals(row.get("decision"))) return;
        if(!"PENDING".equals(row.get("status"))) throw new BizException(409,"交接项已处理");
        long from=(long)row.get("from_user_id");
        if(input.accept()) {
            check(org,(long)row.get("actor_id"),true);
            Duty duty=scan(db,org,from).stream().filter(d->d.type().equals(row.get("object_type"))
                    && Objects.equals(d.id(),row.get("object_id")) && Objects.equals(d.revision(),row.get("source_revision")))
                    .findFirst().orElseThrow(()->new BizException(409,"原责任已变化，请重新交接"));
            if(!eligible(org,duty,uid)) throw new BizException(403,"接收资格不足");
            switch(duty.type()) {
                case "TASK" -> tasks.acceptHandover(duty.id(),duty.revision(),from,uid);
                case "PLAN" -> plans.transferAuthorized(duty.activityId(),
                        new PlanHandoffService.Request(duty.id(),duty.revision(),uid),actor,org,from);
                case "EXCEPTION" -> changed(db.update("""
                    UPDATE activity_exception SET owner_id=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP
                    WHERE org_id=? AND id=? AND revision=? AND owner_id=? AND status IN ('OPEN','TRANSFERRED')
                    """,uid,org,duty.id(),duty.revision(),from));
                case "ARTICLE" -> {
                    changed(db.update("""
                        UPDATE article SET author_id=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP
                        WHERE org_id=? AND id=? AND revision=? AND author_id=? AND deleted=0 AND status IN ('DRAFT','REJECTED')
                        """,uid,org,duty.id(),duty.revision(),from));
                    db.update("""
                        UPDATE activity_closure_item SET owner_id=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP
                        WHERE org_id=? AND kind='ARTICLE' AND source_id=? AND owner_id=? AND status='DEFERRED'
                        """,uid,org,duty.id(),from);
                }
            }
        }
        db.update("UPDATE handover_item SET status=?,decision=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP WHERE org_id=? AND id=?",
                status,input.reason(),org,item);
        closeFinished(org);
        pipeline.invalidate(uid);
        pipeline.invalidate(from);
        pipeline.invalidate((long)row.get("actor_id"));
    }

    private void changed(int count) {
        if(count!=1) throw new BizException(409,"责任已变化");
    }
}

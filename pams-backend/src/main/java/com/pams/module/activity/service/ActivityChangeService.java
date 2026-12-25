package com.pams.module.activity.service;

import com.pams.common.BizException;
import com.pams.common.BusinessTime;
import com.pams.module.activity.entity.*;
import com.pams.module.activity.repository.ActivityRepository;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.notification.entity.NotificationType;
import com.pams.module.notification.service.NotificationReminderService;
import com.pams.module.notification.service.NotificationService;
import com.pams.module.routine.service.ActivityScheduleService;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ActivityChangeService {
    public record BindingChanged(Long previous,Long current) {}
    private final org.springframework.context.ApplicationEventPublisher events;
    private final ActivityRepository activities;
    private final ActivityScheduleService schedules;
    private final JdbcTemplate db;
    private final NotificationService notices;
    private final PlanAccessService access;
    private final NotificationReminderService reminders;

    public record Binding(Long planId,Long revision,Long activityRevision) {}
    public record Change(String action,LocalDate startDate,LocalDate endDate,String reason,
                         String operationId,@com.fasterxml.jackson.annotation.JsonAlias("baseline") String fingerprint,Map<String,Boolean> choices) {}
    public record Preview(String fingerprint,long days,List<Map<String,Object>> tasks,
                          List<Map<String,Object>> shifts,List<Map<String,Object>> announcements) {
        public boolean isAllowed() { return true; }
        public String getBaseline() { return fingerprint; }
        public List<String> getBlockers() { return List.of(); }
        public List<String> getWarnings() { return List.of("执行变更后，原签到码失效"); }
        public Map<String,Integer> getItems() {
            return Map.of("tasks",tasks.size(),"shifts",shifts.size(),"announcements",announcements.size());
        }
    }

    private Activity lock(Long id) {
        return activities.lockById(id).orElseThrow(() -> new BizException(404,"活动不存在"));
    }

    private static void live(Activity a) {
        if (a.getCancelledAt()!=null || a.getStatus().ordinal()>=ActivityStatus.FINISHED.ordinal())
            throw new BizException(409,"已取消或结束");
    }

    @Transactional
    public void bind(Long id,Binding req) {
        Activity a=lock(id);
        live(a);
        if (req.planId()==null || !access.canRead(req.planId(),ToolContext.current(null,null))
                || req.activityRevision()!=null && !req.activityRevision().equals(a.getRevision())
                || db.queryForList("""
                SELECT id FROM activity_plan WHERE org_id=? AND activity_id=? AND id=? AND revision=? AND status='APPROVED'
                """,a.getOrgId(),id,req.planId(),req.revision()).isEmpty())
            throw new BizException(409,"请选择本活动已审核通过的最新定稿快照");
        if (Objects.equals(req.planId(),a.getEffectivePlanId())) return;
        String diff=a.getEffectivePlanId()+" -> "+req.planId();
        events.publishEvent(new BindingChanged(a.getEffectivePlanId(),req.planId()));
        a.setEffectivePlanId(req.planId());
        activities.saveAndFlush(a);
        record(a,"EXECUTION_PLAN",UUID.randomUUID().toString(),"执行定稿变更",diff);
    }

    private void record(Activity a,String action,String op,String reason,String impact) {
        Long actor=ToolContext.current(null,null).getUserId();
        var users=new LinkedHashSet<>(db.queryForList("""
                SELECT DISTINCT assignee_user_id FROM task WHERE org_id=? AND activity_id=? AND deleted=0 AND assignee_user_id IS NOT NULL
                UNION SELECT author_id FROM article WHERE org_id=? AND activity_id=? AND deleted=0 AND author_id IS NOT NULL
                """,Long.class,a.getOrgId(),a.getId(),a.getOrgId(),a.getId()));
        if (a.getCreatedBy()!=null) users.add(a.getCreatedBy());
        var refs=new LinkedHashSet<Long>();
        String title=switch(action) {
            case "CANCEL" -> "活动已取消";
            case "RESCHEDULE" -> "活动已改期至 "+a.getStartDate();
            default -> "执行定稿已更新";
        };
        for (var user:users) {
            var notice=notices.createAndSave(NotificationType.SYSTEM,title,a.getName()+" · "+reason,
                    "ACTIVITY",a.getId(),actor,user,null,null);
            refs.add(notice.getId());
        }
        db.update("""
                INSERT INTO activity_event(org_id,activity_id,action,from_status,to_status,actor_id,operation_id,reason,impact,dispatch_ref)
                VALUES(?,?,?,?,?,?,?,?,?,?)
                """,a.getOrgId(),a.getId(),action,a.getStatus().name(),a.getStatus().name(),actor,op,reason,impact,refs.toString());
    }

    @Transactional
    public Preview preview(Long id,Change req) {
        schedules.lockPublicationOrg();
        var preview=snapshot(lock(id),req);
        var actor=ToolContext.current(null,null);
        if (!actor.hasPermission("task:view")) preview.tasks().forEach(row -> row.keySet().retainAll(Set.of("id")));
        if (!actor.hasPermission("schedule:view")) preview.shifts().forEach(row -> row.keySet().retainAll(Set.of("id")));
        if (!actor.hasPermission("notice:view")) preview.announcements().forEach(row -> row.keySet().retainAll(Set.of("id")));
        return preview;
    }

    private Preview snapshot(Activity a,Change req) {
        live(a);
        long days=0;
        if ("RESCHEDULE".equals(req.action())) {
            if (req.startDate()==null || req.endDate()!=null && req.endDate().isBefore(req.startDate()))
                throw new BizException(400,"改期日期无效");
            if (a.getStartDate()!=null) days=ChronoUnit.DAYS.between(a.getStartDate(),req.startDate());
        } else if (!"CANCEL".equals(req.action())) throw new BizException(400,"未知变更类型");
        var tasks=db.queryForList("""
                SELECT id,name,start_date,end_date,revision,acceptance_state FROM task
                WHERE org_id=? AND activity_id=? AND deleted=0 AND terminated_at IS NULL AND status<>'DONE' ORDER BY id FOR UPDATE
                """,a.getOrgId(),a.getId());
        var shifts=db.queryForList("""
                SELECT id,schedule_date,start_time,end_time,status,revision FROM schedule
                WHERE org_id=? AND activity_id=? AND schedule_type='ACTIVITY' AND status IN ('DRAFT','PUBLISHED') ORDER BY id FOR UPDATE
                """,a.getOrgId(),a.getId());
        var announcements=db.queryForList("""
                SELECT id,title,publish_time,confirmation_version FROM announcement
                WHERE org_id=? AND activity_id=? AND deleted=0 ORDER BY id FOR UPDATE
                """,a.getOrgId(),a.getId());
        var data=Arrays.asList(a.getOrgId(),a.getId(),a.getRevision(),req.action(),req.startDate(),req.endDate(),tasks,shifts,announcements);
        return new Preview(UUID.nameUUIDFromBytes(data.toString().getBytes(StandardCharsets.UTF_8)).toString(),
                days,tasks,shifts,announcements);
    }

    private static Set<Long> selected(Change req,String prefix,List<Map<String,Object>> rows) {
        Set<Long> result=new HashSet<>();
        for (var row:rows) {
            var id=(Long)row.get("id");
            var choice=req.choices()==null?null:req.choices().get(prefix+id);
            if (choice==null) throw new BizException(400,"请逐项确认影响");
            if (choice) result.add(id);
        }
        return result;
    }

    @Transactional
    public void change(Long id,Change req) {
        if (req.operationId()==null || req.operationId().isBlank() || req.operationId().length()>64
                || req.reason()==null || req.reason().isBlank() || req.reason().length()>500)
            throw new BizException(400,"请填写变更原因和操作号");
        schedules.lockPublicationOrg();
        var a=lock(id);
        var ctx=ToolContext.current(null,null);
        var previous=db.queryForList("SELECT activity_id,actor_id,impact FROM activity_event WHERE org_id=? AND action=? AND operation_id=?",
                a.getOrgId(),req.action(),req.operationId());
        String request=req.action()+"|"+req.startDate()+"|"+req.endDate()+"|"+req.fingerprint()+"|"+req.reason()+"|"+new TreeMap<>(Objects.requireNonNullElse(req.choices(),Map.<String,Boolean>of()));
        if (!previous.isEmpty()) {
            var row=previous.getFirst();
            if (id.equals(row.get("activity_id")) && ctx.getUserId().equals(row.get("actor_id"))
                    && row.get("impact").toString().startsWith(request+"\n")) return;
            throw new BizException(409,"操作号已使用");
        }
        var preview=snapshot(a,req);
        if (!preview.fingerprint().equals(req.fingerprint())) throw new BizException(409,"影响已改变，请重新预览");
        var oldDates=a.getStartDate()+".."+a.getEndDate();
        var now=BusinessTime.now();
        a.setCheckinToken(null);
        a.setCheckinExpiresAt(null);
        if ("CANCEL".equals(req.action())) {
            a.setCancelledAt(now);
            a.setCancelReason(req.reason());
            activities.saveAndFlush(a);
            schedules.cancelForActivityDeletion(id);
            db.update("""
                    UPDATE volunteer_record r SET version=version+1,terminal_reason='活动取消',
                    review_required=(r.status='APPROVED'),status=CASE WHEN r.status='APPROVED' THEN 'APPROVED' ELSE 'CANCELLED' END
                    WHERE r.org_id=? AND r.volunteer_activity_id IN (SELECT id FROM volunteer_activity WHERE org_id=? AND activity_id=?)
                    AND r.status IN ('REGISTERED','PENDING','RETURNED','APPROVED')
                    """,a.getOrgId(),a.getOrgId(),id);
            db.update("""
                    UPDATE task SET terminated_at=?,terminated_by=?,termination_reason=?,acceptance_state='TERMINATED',revision=revision+1
                    WHERE org_id=? AND activity_id=? AND deleted=0 AND terminated_at IS NULL AND status<>'DONE'
                    """,now,ctx.getUserId(),req.reason(),a.getOrgId(),id);
            db.update("""
                    UPDATE task_delivery SET revision=revision+1,updated_at=CURRENT_TIMESTAMP,decision='TERMINATED',reviewed_at=? WHERE org_id=? AND decision='PENDING'
                    AND task_id IN (SELECT id FROM task WHERE org_id=? AND activity_id=?)
                    """,now,a.getOrgId(),a.getOrgId(),id);
            db.update("UPDATE activity_plan SET status='WITHDRAWN',revision=revision+1 WHERE org_id=? AND activity_id=? AND status='PENDING'",a.getOrgId(),id);
            db.update("UPDATE activity_closure_item SET revision=revision+1,updated_at=CURRENT_TIMESTAMP,status='CANCELLED' WHERE org_id=? AND activity_id=? AND status<>'DONE'",a.getOrgId(),id);
        } else {
            var tasks=selected(req,"task:",preview.tasks());
            var shifts=selected(req,"shift:",preview.shifts());
            var announcements=selected(req,"notice:",preview.announcements());
            if (!tasks.isEmpty() && !ctx.hasPermission("task:manage") || !shifts.isEmpty() && !ctx.hasPermission("schedule:publish")
                    || !announcements.isEmpty() && !ctx.hasPermission("notice:publish"))
                throw new BizException(403,"缺少所选事项的修改权限");
            if (!shifts.isEmpty()) schedules.moveForActivity(id,shifts,preview.days());
            for (var row:preview.tasks()) if (tasks.contains(row.get("id"))) {
                if (row.get("start_date")==null || row.get("end_date")==null || "PENDING".equals(row.get("acceptance_state")))
                    throw new BizException(409,"待验收或无日期任务请选择保留");
                db.update("UPDATE task SET start_date=?,end_date=?,revision=revision+1 WHERE org_id=? AND id=?",
                        LocalDate.parse(row.get("start_date").toString()).plusDays(preview.days()),
                        LocalDate.parse(row.get("end_date").toString()).plusDays(preview.days()),a.getOrgId(),row.get("id"));
            }
            for (var row:preview.announcements()) if (announcements.contains(row.get("id"))) {
                var time=(java.sql.Timestamp)row.get("publish_time");
                if (time==null || !time.toLocalDateTime().isAfter(now) || !time.toLocalDateTime().plusDays(preview.days()).isAfter(now))
                    throw new BizException(409,"已发布公告请保留并另发更正");
                db.update("UPDATE announcement SET publish_time=? WHERE org_id=? AND id=?",
                        time.toLocalDateTime().plusDays(preview.days()),a.getOrgId(),row.get("id"));
            }
            a.setStartDate(req.startDate());
            a.setEndDate(req.endDate());
        }
        a.setUpdatedAt(now);
        activities.saveAndFlush(a);
        if (a.getCancelledAt()!=null) {
            for (var article:db.queryForList("SELECT id FROM article WHERE org_id=? AND activity_id=? AND deleted=0",Long.class,a.getOrgId(),id))
                reminders.reconcile("ARTICLE",article,now);
        }
        for (var t:preview.tasks()) reminders.reconcile("TASK",(Long)t.get("id"),now);
        record(a,req.action(),req.operationId(),req.reason(),request+"\n"+oldDates+" "+preview);
    }
}

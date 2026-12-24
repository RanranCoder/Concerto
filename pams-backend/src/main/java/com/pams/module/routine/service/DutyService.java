package com.pams.module.routine.service;

import com.pams.common.*;
import com.pams.module.activity.repository.ActivityRepository;
import com.pams.module.notification.entity.NotificationType;
import com.pams.module.notification.service.NotificationBusinessEvents;
import com.pams.module.notification.service.NotificationService;
import com.pams.module.org.service.PackWorkspace;
import com.pams.module.routine.dto.AttendanceStatusRequest;
import com.pams.module.routine.entity.*;
import com.pams.module.routine.repository.*;
import com.pams.security.LoginUser;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DutyService {
    private final JdbcTemplate db;
    private final PackWorkspace data;
    private final DutyOperations operations;
    private final ScheduleRepository schedules;
    private final SchedulePersonRepository people;
    private final AttendanceRepository rows;
    private final ActivityRepository activities;
    private final ActivityScheduleService publication;
    private final AttendanceManageService attendance;
    private final NotificationBusinessEvents events;
    private final NotificationService notices;

    public record Command(String operationId, String action, String reason, Long replacementId,
                          Long revision, String newStatus, Long evidenceId) {}

    private static String decision(Command c) {
        if (c.action()==null || c.action().length()>20) throw new BizException(400,"决定无效");
        return c.action();
    }

    private long org() { return data.org(); }
    private static BizException conflict() { return new BizException(409,"申请、人员或考勤已变化，请刷新核对"); }
    private static void require(boolean ok) { if (!ok) throw new BizException(403,"无权处理此申请"); }

    private Schedule lock(long id) {
        var ref=data.one("SELECT activity_id FROM schedule WHERE org_id=? AND id=?","班次不存在",org(),id);
        if (ref.get("activityId") instanceof Long activity)
            activities.lockById(activity).orElseThrow(DutyService::conflict);
        return schedules.lockById(id).orElseThrow(DutyService::conflict);
    }

    private String account(long id) {
        return (String)data.one("""
                SELECT real_name FROM sys_user WHERE org_id=? AND id=? AND deleted=0 AND status=1 FOR SHARE
                ""","账号不可用",org(),id).get("realName");
    }

    private Attendance pending(Schedule s,long person) {
        if (!Schedule.STATUS_PUBLISHED.equals(s.getStatus()) || !publication.hasLiveActivity(s)
                || s.getScheduleDate()==null || s.getStartTime()==null
                || !AttendanceWindow.now().isBefore(s.getScheduleDate().atTime(s.getStartTime()))) throw conflict();
        require(people.findByScheduleId(s.getId()).stream().anyMatch(p->Objects.equals(p.getUserId(),person)));
        return rows.findByScheduleIdAndPersonId(s.getId(),person)
                .filter(a->Attendance.STATUS_PENDING.equals(a.getStatus()) && !Attendance.SOURCE_MANUAL.equals(a.getStatusSource()))
                .orElseThrow(DutyService::conflict);
    }

    public List<Map<String,Object>> changes(long user,boolean manager) {
        return data.rows("""
                SELECT r.*,s.schedule_date,s.start_time,s.end_time,u.real_name AS requester,v.real_name AS replacement,
                (r.expires_at<=? AND r.status IN ('OFFERED','PENDING')) AS expired
                FROM schedule_change_request r JOIN schedule s ON s.org_id=r.org_id AND s.id=r.schedule_id
                JOIN sys_user u ON u.org_id=r.org_id AND u.id=r.requester_id
                LEFT JOIN sys_user v ON v.org_id=r.org_id AND v.id=r.replacement_id
                WHERE r.org_id=? AND (? OR r.requester_id=? OR r.replacement_id=?) ORDER BY r.id DESC
                """,AttendanceWindow.now(),org(),manager,user,user);
    }

    @Transactional
    public long request(long id,Command c,LoginUser user) {
        long actor=user.getId();
        return operations.execute(c.operationId(),actor,"CHANGE",c.reason(),id+":"+c,()->{
            Schedule s=lock(id);
            pending(s,actor);
            if (c.revision()!=null && !c.revision().equals(s.getRevision())) throw conflict();
            boolean swap="SWAP".equals(c.action());
            if ((!swap && !"LEAVE".equals(c.action())) || swap!=(c.replacementId()!=null)
                    || Objects.equals(actor,c.replacementId())) throw new BizException(400,"请核对申请类型和替班人");
            if (swap) account(c.replacementId());
            if (!db.queryForList("""
                    SELECT id FROM schedule_change_request WHERE org_id=? AND schedule_id=? AND requester_id=?
                    AND status IN ('OFFERED','PENDING')
                    """,org(),id,actor).isEmpty()) throw conflict();
            long result=db.queryForObject("""
                    INSERT INTO schedule_change_request(org_id,schedule_id,requester_id,replacement_id,type,reason,
                    status,schedule_revision,expires_at) VALUES(?,?,?,?,?,?,?,?,?) RETURNING id
                    """,Long.class,org(),id,actor,c.replacementId(),c.action(),c.reason(),swap?"OFFERED":"PENDING",
                    s.getRevision(),s.getScheduleDate().atTime(s.getStartTime()));
            if (swap) notifyPerson(id,c.replacementId(),"有替班邀请，请在我的排班确认");
            return result;
        });
    }

    private void notifyPerson(long schedule,long person,String message) {
        notices.createAndSave(NotificationType.SCHEDULE_CHANGED,"班次申请",message,"SCHEDULE",schedule,null,person,null,null);
    }

    @Transactional
    public long decide(long id,Command c,LoginUser user,boolean manager) {
        long actor=user.getId();
        return operations.execute(c.operationId(),actor,"CHANGE_"+decision(c),c.reason(),id+":"+c,()->{
            var r=data.one("SELECT * FROM schedule_change_request WHERE org_id=? AND id=?","申请不存在",org(),id);
            long owner=(long)r.get("requesterId");
            Long other=(Long)r.get("replacementId");
            String state=(String)r.get("status");
            if (!Objects.equals(c.revision(),r.get("revision")) || !Set.of("OFFERED","PENDING").contains(state)) throw conflict();
            Schedule s=lock((long)r.get("scheduleId"));
            String next;
            if ("WITHDRAW".equals(c.action())) { require(actor==owner); next="WITHDRAWN"; }
            else if ("ACCEPT".equals(c.action()) || "DECLINE".equals(c.action())) {
                require(Objects.equals(actor,other) && "OFFERED".equals(state));
                next="ACCEPT".equals(c.action())?"PENDING":"DECLINED";
            } else {
                require(manager && actor!=owner && !Objects.equals(actor,other));
                if (!"PENDING".equals(state) || !("APPROVE".equals(c.action()) || "REJECT".equals(c.action()))) throw conflict();
                next="APPROVE".equals(c.action())?"APPROVED":"REJECTED";
            }
            if (!AttendanceWindow.now().isBefore((java.time.LocalDateTime)r.get("expiresAt"))) next="EXPIRED";
            if ("APPROVED".equals(next) || "PENDING".equals(next)) {
                if (!Objects.equals(s.getRevision(),r.get("scheduleRevision"))) throw conflict();
                var row=pending(s,owner);
                if ("APPROVED".equals(next)) {
                    if (other==null) correct(row.getId(),"LEAVE",c.reason(),user);
                    else replace(s,owner,other);
                }
            }
            PackWorkspace.changed(db.update("""
                    UPDATE schedule_change_request SET status=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP
                    WHERE org_id=? AND id=? AND revision=?
                    """,next,org(),id,c.revision()));
            notifyPerson(s.getId(),owner,"班次申请 #"+id+" · "+next);
            return id;
        });
    }

    private void replace(Schedule s,long owner,long other) {
        var before=events.snapshot(s);
        if (rows.findByScheduleIdAndPersonId(s.getId(),other).isPresent()) throw conflict();
        var person=people.findByScheduleId(s.getId()).stream().filter(p->Objects.equals(p.getUserId(),owner))
                .findFirst().orElseThrow(DutyService::conflict);
        person.setPersonName(account(other));
        person.setUserId(other);
        people.saveAndFlush(person);
        publication.validateForPublication(s);
        publication.syncAttendanceRows(s);
        s.setUpdatedAt(BusinessTime.now());
        schedules.saveAndFlush(s);
        events.scheduleChanged(before,s);
    }

    private void correct(long id,String status,String reason,LoginUser actor) {
        var req=new AttendanceStatusRequest();
        req.setNewStatus(status);
        req.setRemark(reason);
        attendance.updateStatus(id,req,actor.getId(),actor.getRealName());
    }

    public List<Map<String,Object>> appeals(long actor,boolean manager) {
        return data.rows("""
                SELECT a.*,t.status AS current_status,s.evidence_status,
                (SELECT sum(credit) FROM credit_record c WHERE c.org_id=a.org_id AND c.evidence_id=a.evidence_id
                  AND c.entry_status='ACTIVE') AS points,
                (SELECT count(*) FROM credit_record c WHERE c.org_id=a.org_id AND c.evidence_id=a.evidence_id) AS credits,
                (SELECT sum(service_minutes) FROM volunteer_record v WHERE v.org_id=a.org_id AND v.signin_id=a.evidence_id
                  AND v.status='APPROVED') AS minutes
                FROM attendance_appeal a JOIN attendance t ON t.org_id=a.org_id AND t.id=a.attendance_id
                LEFT JOIN signin s ON s.org_id=a.org_id AND s.id=a.evidence_id
                WHERE a.org_id=? AND (? OR a.actor_id=?) ORDER BY a.id DESC
                """,org(),manager,actor);
    }

    private Attendance lockedAttendance(long id) {
        var ref=data.one("SELECT schedule_id FROM attendance WHERE org_id=? AND id=?","考勤不存在",org(),id);
        if (ref.get("scheduleId") instanceof Long schedule) lock(schedule);
        rows.flush();
        return attendance.lockAttendance(id);
    }

    @Transactional
    public long appeal(long id,Command c,LoginUser user) {
        long actor=user.getId();
        return operations.execute(c.operationId(),actor,"APPEAL",c.reason(),id+":"+c,()->{
            var a=lockedAttendance(id);
            require(Objects.equals(actor,a.getPersonId()));
            if ("PENDING".equals(a.getStatus()) || !db.queryForList("""
                    SELECT id FROM attendance_appeal WHERE org_id=? AND attendance_id=? AND status='PENDING'
                    """,org(),id).isEmpty()) throw conflict();
            var signs=data.rows("""
                    SELECT id,revision FROM signin WHERE org_id=? AND schedule_id=? AND person_id=? AND evidence_status='VALID'
                    ORDER BY id DESC LIMIT 1 FOR UPDATE
                    """,org(),a.getScheduleId(),actor);
            Map<String,Object> sign=signs.isEmpty()?Map.of():signs.getFirst();
            return db.queryForObject("""
                    INSERT INTO attendance_appeal(org_id,attendance_id,actor_id,original_status,reason,status,evidence_id,evidence_revision)
                    VALUES(?,?,?,?,?,'PENDING',?,?) RETURNING id
                    """,Long.class,org(),id,actor,a.getStatus(),c.reason(),sign.get("id"),sign.get("revision"));
        });
    }

    @Transactional
    public long resolve(long id,Command c,LoginUser user) {
        long actor=user.getId();
        return operations.execute(c.operationId(),actor,"APPEAL_"+decision(c),c.reason(),id+":"+c,()->{
            var r=data.one("SELECT * FROM attendance_appeal WHERE org_id=? AND id=?","异议不存在",org(),id);
            require(!Objects.equals(actor,r.get("actorId")));
            if (!"PENDING".equals(r.get("status")) || !Objects.equals(c.revision(),r.get("revision"))) throw conflict();
            var a=lockedAttendance((long)r.get("attendanceId"));
            if (!Objects.equals(a.getPersonId(),r.get("actorId"))) throw conflict();
            if (!"REJECT".equals(c.action()) && !Objects.equals(a.getStatus(),r.get("originalStatus"))) throw conflict();
            var last=attendance.audits(a.getId()).stream().max(Comparator.comparing(AttendanceAudit::getId));
            require(last.isEmpty() || !Objects.equals(last.get().getOperatorId(),actor));
            if ("CORRECT".equals(c.action())) correct(a.getId(),c.newStatus(),c.reason(),user);
            else if ("INVALIDATE".equals(c.action())) {
                if (c.evidenceId()==null || !c.evidenceId().equals(r.get("evidenceId"))) throw conflict();
                invalidate(id,c.evidenceId(),(long)r.get("evidenceRevision"));
            } else if (!"REJECT".equals(c.action())) throw new BizException(400,"请选择复核结论");
            db.update("""
                    UPDATE attendance_appeal SET status=?,decision=?,reviewer_id=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP
                    WHERE org_id=? AND id=?
                    """,c.action(),c.reason(),actor,org(),id);
            return id;
        });
    }

    private void invalidate(long appeal,long evidence,long version) {
        if (db.update("""
                UPDATE signin SET evidence_status='INVALID',revision=revision+1
                WHERE org_id=? AND id=? AND revision=? AND evidence_status='VALID'
                """,org(),evidence,version)!=1) throw conflict();
        db.update("""
                UPDATE volunteer_record SET review_required=true,version=version+1
                WHERE org_id=? AND signin_id=? AND status IN ('PENDING','APPROVED')
                """,org(),evidence);
        db.update("""
                INSERT INTO evidence_review(org_id,evidence_id,appeal_id,credit_id)
                SELECT org_id,evidence_id,?,id FROM credit_record WHERE org_id=? AND evidence_id=? AND entry_status='ACTIVE'
                """,appeal,org(),evidence);
    }
}

package com.pams.module.volunteer;

import static com.pams.module.org.service.PackWorkspace.changed;
import static com.pams.module.org.service.PackWorkspace.text;

import com.pams.common.BizException;
import com.pams.common.PageResult;
import com.pams.module.activity.dto.ActivityRequest;
import com.pams.module.activity.service.ActivityService;
import com.pams.module.org.service.DomainPacks;
import com.pams.module.org.service.PackWorkspace;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VolunteerService {
    private static final String RECORD_FROM = "FROM volunteer_record r JOIN volunteer_activity v "
            + "ON v.org_id=r.org_id AND v.id=r.volunteer_activity_id JOIN member m ON m.org_id=r.org_id AND m.id=r.member_id "
            + "WHERE r.org_id=? AND r.volunteer_activity_id=?";
    private static final String RECORD_FIELDS = "r.id,r.member_id,m.name AS member_name,r.student_no,"
            + "r.signin_at,r.service_minutes,r.status,r.decision,r.reviewed_at,r.version,r.review_required,r.terminal_reason,"
            + "(SELECT e.old_minutes FROM volunteer_record_event e WHERE e.org_id=r.org_id AND e.record_id=r.id "
            + "AND e.action='CORRECT' ORDER BY e.id DESC LIMIT 1) AS previous_minutes";

    private static final String SIGN_MATCH = """
            FROM signin s JOIN sys_user u ON u.org_id=s.org_id AND u.id=s.person_id
            WHERE s.org_id=r.org_id AND s.activity_id=v.activity_id AND s.student_no=r.student_no
            AND m.student_no=r.student_no AND m.deleted=0 AND m.status='ACTIVE'
            AND u.student_no=r.student_no AND u.status=1 AND u.deleted=0
            AND s.evidence_status='VALID' AND s.sign_time IS NOT NULL
            AND (s.scan_verification='ACCOUNT' OR s.sign_type IN ('SELF','MANUAL'))
            AND NOT EXISTS (SELECT 1 FROM member_account_link l WHERE l.org_id=r.org_id AND l.valid_to IS NULL
                AND ((l.user_id=u.id AND l.member_id<>m.id) OR (l.member_id=m.id AND l.user_id<>u.id)))
            AND NOT EXISTS (SELECT 1 FROM sys_user x WHERE x.org_id=u.org_id AND x.student_no=u.student_no
                AND x.deleted=0 AND x.id<>u.id)
            """;
    private String evidence(boolean submitted) {
        String fields=submitted ? "matched.id" : "matched.id,matched.sign_time";
        String filter=submitted ? " AND matched.id=r.signin_id AND matched.sign_time=r.signin_at AND r.service_minutes BETWEEN 0 AND v.max_minutes"
                : " ORDER BY matched.sign_time,matched.id LIMIT 1";
        if (!com.pams.config.SqlDialect.postgresql(db)) {
            // H2 has no LATERAL. Apply the same identity predicates with ordinary joins.
            return "SELECT "+fields.replace("matched.","s.")+"""
                 FROM volunteer_record r JOIN volunteer_activity v ON v.org_id=r.org_id AND v.id=r.volunteer_activity_id
                 JOIN member m ON m.org_id=r.org_id AND m.id=r.member_id
                """+SIGN_MATCH.replace("FROM signin","CROSS JOIN signin")
                +" AND r.org_id=? AND r.id=?"+filter.replace("matched.","s.")+" FOR UPDATE";
        }
        return "SELECT "+fields+" "+"""
            FROM volunteer_record r JOIN volunteer_activity v ON v.org_id=r.org_id AND v.id=r.volunteer_activity_id
            JOIN member m ON m.org_id=r.org_id AND m.id=r.member_id
            JOIN LATERAL (SELECT s.id,s.sign_time
            """ + SIGN_MATCH + """
            ORDER BY s.sign_time,s.id FOR UPDATE OF s,u) matched ON true
            WHERE r.org_id=? AND r.id=?
            """+filter+" FOR UPDATE OF m";
    }

    private final JdbcTemplate db;
    private final PackWorkspace workspace;
    private final ActivityService activities;
    private final com.pams.module.routine.service.DutyOperations operations;

    public VolunteerService(JdbcTemplate db, PackWorkspace workspace, ActivityService activities, com.pams.module.routine.service.DutyOperations operations) {
        this.operations=operations;
        this.db = db;
        this.workspace = workspace;
        this.activities = activities;
    }

    public record ActivityInput(Long activityId, String name, LocalDate date, @Min(1) @Max(10080) int maxMinutes) {}
    public record Registration(@NotNull @Positive Long memberId) {}
    public record Submission(@NotNull Integer version, @Min(1) @Max(10080) int minutes) {}
    public record Review(@NotNull Integer version, @NotNull Boolean approved, String decision) {}

    @Transactional(readOnly = true)
    public PageResult<Map<String, Object>> activities(int page) {
        return workspace.page("r.id,r.activity_id,r.max_minutes,a.name,a.start_date,a.status,a.deleted AS activity_deleted,"
                + "(SELECT COUNT(*) FROM volunteer_record v WHERE v.org_id=r.org_id AND v.volunteer_activity_id=r.id) AS registered,"
                + "(SELECT COUNT(*) FROM volunteer_record v WHERE v.org_id=r.org_id AND v.volunteer_activity_id=r.id AND v.status='PENDING') AS pending,"
                + "(SELECT COALESCE(SUM(v.service_minutes),0) FROM volunteer_record v WHERE v.org_id=r.org_id "
                + "AND v.volunteer_activity_id=r.id AND v.status='APPROVED') AS approved_minutes",
                "FROM volunteer_activity r JOIN activity a ON a.org_id=r.org_id AND a.id=r.activity_id WHERE r.org_id=?", page, workspace.org());
    }

    @Transactional
    public void addActivity(ActivityInput input, boolean createAllowed) {
        workspace.lockEnabled(DomainPacks.VOLUNTEER);
        long org = workspace.org();
        Long activityId = input.activityId();
        if (activityId == null) {
            if (!createAllowed) throw new BizException(403, "当前账号没有创建活动权限");
            if (input.date() == null) throw new BizException(400, "请选择活动日期");
            var activity = new ActivityRequest();
            activity.setName(text(input.name(), 100, "活动名称", true));
            activity.setType("VOLUNTEER");
            activity.setStartDate(input.date());
            activity.setEndDate(input.date());
            activityId = activities.create(activity);
        } else workspace.requireActivity(activityId);
        if (db.queryForObject("SELECT COUNT(*) FROM volunteer_activity WHERE org_id=? AND activity_id=?", Integer.class, org, activityId) > 0) {
            throw new BizException(409, "该活动已关联志愿服务");
        }
        db.update("INSERT INTO volunteer_activity(org_id,activity_id,max_minutes) VALUES(?,?,?)", org, activityId, input.maxMinutes());
    }

    private Map<String, Object> activity(long id) {
        return workspace.one("SELECT v.activity_id,v.max_minutes,a.deleted AS activity_deleted,a.name "
                + "FROM volunteer_activity v JOIN activity a ON a.org_id=v.org_id AND a.id=v.activity_id "
                + "WHERE v.org_id=? AND v.id=?", "志愿活动不存在", workspace.org(), id);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> details(long id, int page, String status) {
        return details(id,page,status,null);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> details(long id, int page, String status, Long recordId) {
        var activity = activity(id);
        if (status != null && !List.of("REGISTERED","PENDING","RETURNED","APPROVED","WITHDRAWN","ABSENT","CANCELLED","OPEN","REVIEW").contains(status))
            throw new BizException(400,"服务记录状态无效");
        String select = RECORD_FIELDS + ",CASE WHEN EXISTS (SELECT 1 " + SIGN_MATCH + ") THEN 1 ELSE 0 END AS has_signin";
        String from = RECORD_FROM;
        boolean exact = status!=null && !"OPEN".equals(status) && !"REVIEW".equals(status);
        if ("OPEN".equals(status)) from+=" AND (r.status IN ('REGISTERED','PENDING','RETURNED') OR r.review_required)";
        if ("REVIEW".equals(status)) from+=" AND r.review_required";
        if(recordId!=null) {
            var focused=exact ? workspace.page(select,from+" AND r.status=? AND r.id=?",page,workspace.org(),id,status,recordId)
                    : workspace.page(select,from+" AND r.id=?",page,workspace.org(),id,recordId);
            return Map.of("activity",activity,"records",focused);
        }
        var records = exact ? workspace.page(select,from+" AND r.status=?",page,workspace.org(),id,status)
                : workspace.page(select,from,page,workspace.org(),id);
        return Map.of("activity", activity, "records", records);
    }

    @Transactional
    public void register(long id, Registration input) {
        workspace.lockEnabled(DomainPacks.VOLUNTEER);
        requireActiveActivity(activity(id));
        long org = workspace.org();
        var member = workspace.one("SELECT student_no FROM member WHERE org_id=? AND id=? AND deleted=0 AND status='ACTIVE'",
                "未找到在册成员", org, input.memberId());
        String studentNo = (String) member.get("studentNo");
        if (studentNo == null || studentNo.isBlank()) throw new BizException(400, "请先在成员资料中补齐学号，以便核对签到");
        studentNo = studentNo.trim();
        if (db.queryForObject("SELECT COUNT(*) FROM volunteer_record WHERE org_id=? AND volunteer_activity_id=? "
                + "AND (member_id=? OR student_no=?)", Integer.class, org, id, input.memberId(), studentNo) > 0) {
            throw new BizException(409, "该成员或学号已报名此活动");
        }
        db.update("INSERT INTO volunteer_record(org_id,volunteer_activity_id,member_id,student_no) VALUES(?,?,?,?)",
                org, id, input.memberId(), studentNo);
    }

    @Transactional
    public void submit(long id, Submission input, long actor) {
        workspace.lockEnabled(DomainPacks.VOLUNTEER);
        long org = workspace.org();
        var row = workspace.one("SELECT r.student_no,v.activity_id,v.max_minutes,a.deleted AS activity_deleted "
                + "FROM volunteer_record r JOIN volunteer_activity v ON v.org_id=r.org_id AND v.id=r.volunteer_activity_id "
                + "JOIN activity a ON a.org_id=v.org_id AND a.id=v.activity_id WHERE r.org_id=? AND r.id=?",
                "服务记录不存在", org, id);
        requireActiveActivity(row);
        if (input.minutes() > ((Number) row.get("maxMinutes")).intValue()) throw new BizException(400, "服务时长超过该活动的核定上限");
        var signs = workspace.rows(evidence(false),org,id);
        if (signs.isEmpty()) throw new BizException(400, "未找到与报名学号匹配的签到记录");
        var sign = signs.getFirst();
        changed(db.update("UPDATE volunteer_record SET signin_id=?,signin_at=?,service_minutes=?,submitted_by=?,"
                + "submitted_at=CURRENT_TIMESTAMP,review_required=false,status='PENDING',version=version+1 WHERE org_id=? AND id=? "
                + "AND version=? AND status IN ('REGISTERED','RETURNED')", sign.get("id"), sign.get("signTime"),
                input.minutes(), actor, org, id, input.version()));
    }

    @Transactional
    public void review(long id, Review input, long actor) {
        workspace.lockEnabled(DomainPacks.VOLUNTEER);
        long org = workspace.org();
        String decision = text(input.decision(), 4000, "审核意见", !input.approved());
        if (input.approved()) {
            requireActiveActivity(record(id));
            verify(id);
        }
        changed(db.update("UPDATE volunteer_record SET status=?,decision=?,reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP,version=version+1 "
                + "WHERE org_id=? AND id=? AND version=? AND status='PENDING'",
                input.approved() ? "APPROVED" : "RETURNED", decision, actor, org, id, input.version()));
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> approvedRecords(long id) {
        activity(id);
        return workspace.rows("SELECT " + RECORD_FIELDS + " " + RECORD_FROM + " AND r.status='APPROVED' ORDER BY r.id",
                workspace.org(), id);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> overview() {
        return workspace.one("SELECT COUNT(DISTINCT a.id) AS activities,COUNT(r.id) AS registrations,"
                + "COALESCE(SUM(CASE WHEN r.status='PENDING' THEN 1 ELSE 0 END),0) AS pending,"
                + "COALESCE(SUM(CASE WHEN r.status='APPROVED' THEN r.service_minutes ELSE 0 END),0) AS approved_minutes "
                + "FROM volunteer_activity a LEFT JOIN volunteer_record r ON r.org_id=a.org_id AND r.volunteer_activity_id=a.id "
                + "WHERE a.org_id=?", "没有志愿服务数据", workspace.org());
    }

    public record Correction(@NotNull Integer version,String action,String reason,String operationId,Integer minutes) {}

    private Map<String,Object> record(long id) {
        return workspace.one("""
                SELECT r.*,v.activity_id,v.max_minutes,a.deleted AS activity_deleted,a.cancelled_at
                FROM volunteer_record r JOIN volunteer_activity v ON v.org_id=r.org_id AND v.id=r.volunteer_activity_id
                JOIN activity a ON a.org_id=v.org_id AND a.id=v.activity_id WHERE r.org_id=? AND r.id=?
                ""","服务记录不存在",workspace.org(),id);
    }

    private void verify(long id) {
        if (workspace.rows(evidence(true),workspace.org(),id).isEmpty()) throw new BizException(409,"核定凭证或报名人员已变化，请重新核对");
    }

    @Transactional
    public long correct(long id,Correction input,long actor) {
        return operations.execute(input.operationId(),actor,"VOLUNTEER",input.reason(),id+":"+input,()->{
            workspace.lockEnabled(DomainPacks.VOLUNTEER);
            var row=record(id);
            long org=workspace.org();
            String state=(String)row.get("status");
            Integer minutes=input.minutes();
            String next;
            if ("CORRECT".equals(input.action()) && "APPROVED".equals(state)) {
                if (minutes==null || minutes<0 || minutes>((Number)row.get("maxMinutes")).intValue())
                    throw new BizException(400,"请核对修正分钟与上限");
                if (minutes>0) {
                    if (row.get("cancelledAt")!=null || ((Number)row.get("activityDeleted")).intValue()!=0)
                        throw new BizException(409,"活动已取消或删除");
                    verify(id);
                }
                next="APPROVED";
            } else if (("WITHDRAWN".equals(input.action()) || "ABSENT".equals(input.action()))
                    && List.of("REGISTERED","RETURNED").contains(state)) {
                next=input.action();
                minutes=null;
            } else throw new BizException(409,"服务状态已变化，请刷新");
            changed(db.update("""
                    UPDATE volunteer_record SET status=?,service_minutes=?,decision=?,reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP,
                    terminal_reason=?,review_required=false,version=version+1 WHERE org_id=? AND id=? AND version=?
                    """,next,minutes,input.reason(),actor,minutes==null?input.reason():null,org,id,input.version()));
            db.update("""
                    INSERT INTO volunteer_record_event(org_id,record_id,actor_id,old_minutes,new_minutes,reason,signin_id,action)
                    VALUES(?,?,?,?,?,?,?,?)
                    """,org,id,actor,row.get("serviceMinutes"),minutes,input.reason(),row.get("signinId"),input.action());
            return id;
        });
    }

    private void requireActiveActivity(Map<String, Object> activity) {
        if (db.queryForList("SELECT id FROM activity WHERE org_id=? AND id=? AND deleted=0 AND cancelled_at IS NULL AND status<>'ARCHIVED' FOR UPDATE",
                workspace.org(),activity.get("activityId")).isEmpty()) throw new BizException(409,"关联活动不可用");
        if (((Number) activity.get("activityDeleted")).intValue() != 0) throw new BizException(409, "关联活动已删除");
    }
}

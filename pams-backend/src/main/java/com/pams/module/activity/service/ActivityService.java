package com.pams.module.activity.service;

import com.pams.common.BizException;
import com.pams.common.PageResult;
import com.pams.common.PageBounds;
import com.pams.module.activity.dto.ActivityRequest;
import com.pams.module.activity.entity.Activity;
import com.pams.module.activity.entity.ActivityStatus;
import com.pams.module.activity.repository.ActivityRepository;
import com.pams.module.org.service.PackWorkspace;
import com.pams.module.routine.service.ActivityScheduleService;
import com.pams.security.LoginUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

@Service
public class ActivityService {
    @org.springframework.beans.factory.annotation.Autowired
    private PackWorkspace packWorkspace;
    @org.springframework.beans.factory.annotation.Autowired
    private ActivityClosureService followUp;

    private static final Map<String, String> PACK_BY_TYPE = Map.of(
            "PARTY_LESSON", "party", "PARTY_DAY", "party", "DATE", "youth", "YOUTH_LESSON", "youth", "VOLUNTEER", "volunteer");
    private final ActivityRepository repository;
    private final ActivityScheduleService schedules;

    public ActivityService(ActivityRepository repository, ActivityScheduleService schedules) {
        this.repository = repository;
        this.schedules = schedules;
    }

    /** 从 SecurityContext 取当前登录用户 ID，未登录返回 null */
    private Long currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof LoginUser u) {
            return u.getId();
        }
        return null;
    }

    public PageResult<Map<String, Object>> page(String keyword, String status, String type, int page, int size) {
        return page(keyword, status, type, null, null, page, size);
    }

    public java.util.List<String> organizers() { return repository.organizers(); }

    public PageResult<Map<String, Object>> page(String keyword, String status, String type, String organizer, String dateOrder, int page, int size) {
        page = PageBounds.page(page);
        size = PageBounds.size(size);

        Page<Activity> p = repository.findAll((root, q, cb) -> {
            var preds = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            if (keyword != null && !keyword.isBlank()) {
                String like = "%" + keyword.trim() + "%";
                preds.add(cb.or(cb.like(root.get("name"), like), cb.like(root.get("theme"), like), cb.like(root.get("leader"), like)));
            }
            // B1 fix: String → Enum 转换，防止 Hibernate 报错
            if (status != null && !status.isBlank()) {
                try {
                    preds.add(cb.equal(root.get("status"), ActivityStatus.valueOf(status)));
                } catch (IllegalArgumentException ignored) {
                    // 非法状态值直接跳过该筛选条件
                }
            }
            if (type != null && !type.isBlank()) preds.add(cb.equal(root.get("type"), type));
            if (organizer != null && !organizer.isBlank()) preds.add(cb.equal(root.get("organizer"), organizer));
            return cb.and(preds.toArray(new jakarta.persistence.criteria.Predicate[0]));
        }, PageRequest.of(page - 1, size, dateOrder == null ? Sort.by(Sort.Direction.DESC, "id")
                : Sort.by("asc".equalsIgnoreCase(dateOrder) ? Sort.Direction.ASC : Sort.Direction.DESC, "startDate").and(Sort.by(Sort.Direction.DESC, "id"))));

        var ids = p.getContent().stream().map(Activity::getId).toList();
        Map<Long, Object[]> tasks = new java.util.HashMap<>();
        Map<Long, Long> materials = new java.util.HashMap<>();
        if (!ids.isEmpty()) {
            repository.taskCounts(ids).forEach(row -> tasks.put(((Number) row[0]).longValue(), row));
            repository.materialCounts(ids).forEach(row -> materials.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue()));
        }

        PageResult<Map<String, Object>> r = new PageResult<>();
        r.setRecords(p.getContent().stream().map(a -> {
            // 用 LinkedHashMap 而非 Map.of：Map.of 最多 10 对键值，且遇 null value 抛 NPE
            // （startDate/endDate/createdAt 等 DB 列可为空）
            Map<String, Object> vo = new java.util.LinkedHashMap<>();
            vo.put("executionStarted",a.getExecutionStarted());
            vo.put("cancelledAt",a.getCancelledAt()); vo.put("id", a.getId()); vo.put("name", a.getName()); vo.put("theme", a.getTheme() == null ? "" : a.getTheme());
            vo.put("type", a.getType() == null ? "OTHER" : a.getType()); vo.put("status", a.getStatus().name());
            vo.put("startDate", a.getStartDate()); vo.put("endDate", a.getEndDate()); vo.put("location", a.getLocation() == null ? "" : a.getLocation());
            vo.put("organizer", a.getOrganizer() == null ? "" : a.getOrganizer()); vo.put("host", a.getHost() == null ? "" : a.getHost());
            vo.put("leader", a.getLeader() == null ? "" : a.getLeader()); vo.put("createdAt", a.getCreatedAt());
            Object[] task = tasks.get(a.getId());
            vo.put("taskCount", task == null ? 0 : ((Number) task[1]).longValue());
            vo.put("completedTaskCount", task == null ? 0 : ((Number) task[2]).longValue());
            vo.put("materialCount", materials.getOrDefault(a.getId(), 0L));
            return vo;
        }).toList());
        r.setTotal(p.getTotalElements()); r.setCurrent(page); r.setSize(size);
        return r;
    }

    public Activity getEntity(Long id) {
        return repository.findById(id).orElseThrow(() -> new BizException(2001, "活动不存在"));
    }

    public Map<String, Object> detail(Long id) {
        Activity a = getEntity(id);
        Map<String, Object> vo = new java.util.LinkedHashMap<>();
        vo.put("cancelledAt",a.getCancelledAt()); vo.put("id", a.getId()); vo.put("name", a.getName()); vo.put("theme", a.getTheme() == null ? "" : a.getTheme());
        vo.put("type", a.getType() == null ? "OTHER" : a.getType()); vo.put("status", a.getStatus().name());
        vo.put("startDate", a.getStartDate()); vo.put("endDate", a.getEndDate()); vo.put("location", a.getLocation() == null ? "" : a.getLocation());
        vo.put("organizer", a.getOrganizer() == null ? "" : a.getOrganizer());
        vo.put("targetAudience", a.getTargetAudience() == null ? "" : a.getTargetAudience());
        vo.put("host", a.getHost() == null ? "" : a.getHost()); vo.put("leader", a.getLeader() == null ? "" : a.getLeader());
        vo.put("revision",a.getRevision());
        vo.put("cancelReason",a.getCancelReason());
        vo.put("planRequired",a.getPlanRequired());
        vo.put("effectivePlanId",a.getEffectivePlanId());
        vo.put("executionStarted",a.getExecutionStarted());
        if (followUp!=null) {
            for (var item:followUp.items(a)) {
                if ("MATERIAL".equals(item.get("kind"))) vo.put("materialStatus",
                        item.get("material_name")==null ? "必交材料待补交或关联" : "必交材料已关联");
            }
        }
        vo.put("description", a.getDescription() == null ? "" : a.getDescription());
        return vo;
    }

    @Transactional
    public Long create(ActivityRequest req) {
        requireActivityType(req.getType());
        Activity a = new Activity();
        a.setStatus(ActivityStatus.ASSIGNED);
        apply(a, req);
        a.setDeleted(0);
        // B4 fix: 记录创建人
        a.setCreatedBy(currentUserId());
        a.setCreatedAt(LocalDateTime.now());
        a.setUpdatedAt(LocalDateTime.now());
        a.setPlanRequired(req.getPlanRequired());
        Activity saved=repository.save(a);
        if (Boolean.TRUE.equals(req.getMaterialRequired())) followUp.promise(saved,"MATERIAL");
        if (Boolean.TRUE.equals(req.getArticleRequired())) followUp.promise(saved,"ARTICLE");
        return saved.getId();
    }

    @Transactional
    public void update(Long id, ActivityRequest req) {
        Activity a = lockForChildWrite(id);
        // LOGIC-2 fix: FINISHED / ARCHIVED 状态禁止编辑
        if (a.getStatus() == ActivityStatus.FINISHED || a.getStatus() == ActivityStatus.ARCHIVED) {
            throw new BizException(2008, "已结束或已归档的活动不可编辑");
        }
        if (!java.util.Objects.equals(a.getType(), req.getType())) requireActivityType(req.getType());
        checkDateChange(a,req.getStartDate(),req.getEndDate());
        apply(a, req);
        repository.save(a);
    }

    static void checkDateChange(Activity a,java.time.LocalDate start,java.time.LocalDate end) {
        if ((a.getStartDate()!=null || a.getEndDate()!=null || a.getStatus()==ActivityStatus.EXECUTING || a.getStatus()==ActivityStatus.FINISHED)
                && (!java.util.Objects.equals(a.getStartDate(),start) || !java.util.Objects.equals(a.getEndDate(),end)))
            throw new BizException(409,"日期变化请通过活动改期预览确认");
    }

    private void requireActivityType(String type) {
        String pack = type == null ? null : PACK_BY_TYPE.get(type);
        if (pack != null && packWorkspace != null) packWorkspace.lockEnabled(pack);
    }

    @Transactional
    public void changeStatus(Long id, ActivityStatus target) {
        changeStatus(id,target,null,null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate db;

    private long count(Activity a, String from) {
        return db.queryForObject("SELECT count(*) FROM " + from,Long.class,a.getOrgId(),a.getId());
    }

    private Map<String,Long> blockers(Activity a) {
        var rows = new java.util.LinkedHashMap<String,Long>();
        rows.put("任务",count(a,"task WHERE org_id=? AND activity_id=? AND deleted=0 AND terminated_at IS NULL AND coalesce(status,'')<>'DONE'"));
        rows.put("班次",count(a,"schedule WHERE org_id=? AND activity_id=? AND coalesce(status,'') NOT IN ('CANCELLED','ENDED')"));
        rows.put("策划",count(a,"activity_plan WHERE org_id=? AND activity_id=? AND status='PENDING'"));
        rows.put("稿件",count(a,"article r WHERE org_id=? AND activity_id=? AND deleted=0 AND coalesce(status,'')<>'PUBLISHED' AND NOT EXISTS (SELECT 1 FROM activity_closure_item c WHERE c.org_id=r.org_id AND c.activity_id=r.activity_id AND c.source_id=r.id AND c.kind='ARTICLE' AND c.status='DEFERRED')"));
        rows.put("志愿审核",count(a,"volunteer_activity v JOIN volunteer_record r ON r.org_id=v.org_id AND r.volunteer_activity_id=v.id WHERE v.org_id=? AND v.activity_id=? AND r.status IN ('PENDING','RETURNED')"));
        rows.put("团务记录",count(a,"youth_life WHERE org_id=? AND activity_id=? AND archived_at IS NULL"));
        followUp.check(a,rows);
        if (Boolean.TRUE.equals(a.getPlanRequired()) && a.getEffectivePlanId()==null) rows.put("执行定稿",1L);
        rows.values().removeIf(n -> n==0);
        return rows;
    }

    @Transactional(readOnly=true)
    public Map<String,Object> closure(Long id) {
        var a = repository.findById(id).orElseThrow(() -> new BizException(404,"活动不存在"));
        var issues = blockers(a);
        var items = db.queryForList("SELECT id,source_type,source_id,status,decision,owner_id FROM activity_exception WHERE org_id=? AND activity_id=? ORDER BY id",
                a.getOrgId(),id);
        return Map.of("commitments",followUp.visibleItems(a),"allowed",a.getCancelledAt()==null && issues.isEmpty() && a.getStatus()==ActivityStatus.FINISHED,"blockers",issues,
                "warnings",java.util.List.of(),"items",items,"baseline",a.getRevision());
    }

    @Transactional
    public void resolve(Long id,Long itemId,String decision,String reason) {
        if (reason==null || reason.isBlank() || reason.length()>500 || decision==null) throw new BizException(400,"请填写核实决定和原因");
        schedules.lockPublicationOrg();
        var a = repository.lockById(id).filter(row -> row.getStatus()==ActivityStatus.ARCHIVED)
                .orElseThrow(() -> new BizException(404,"归档活动不存在"));
        var rows = db.queryForList("SELECT * FROM activity_exception WHERE org_id=? AND activity_id=? AND id=? FOR UPDATE",a.getOrgId(),id,itemId);
        if (rows.isEmpty()) throw new BizException(404,"复核项不存在");
        var row = rows.getFirst();
        var actor = com.pams.module.agent.core.ToolContext.current(null,null);
        boolean shift = "SHIFT".equals(row.get("source_type"));
        if (shift && (!actor.hasPermission("schedule:manage") || !actor.hasPermission("attendance:manage")))
            throw new BizException(403,"需要排班及考勤管理权限");
        if (!shift && !actor.hasPermission("task:manage")) throw new BizException(403,"需要任务管理权限");
        if (!shift && "TRANSFERRED".equals(row.get("status")) && "CLOSE".equals(decision)
                && currentUserId().equals(row.get("owner_id"))) {
            db.update("UPDATE activity_exception SET status='RESOLVED',decision='CLOSE',reason=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP WHERE org_id=? AND id=?",
                    reason,a.getOrgId(),itemId);
            db.update("INSERT INTO activity_event(org_id,activity_id,action,actor_id,operation_id,reason) VALUES(?,?,'TASK_HANDOFF',?,?,?)",
                    a.getOrgId(),id,currentUserId(),"exception-"+itemId,row.get("reason"));
            return;
        }
        if (!"OPEN".equals(row.get("status"))) {
            if (decision.equals(row.get("decision")) && reason.equals(row.get("reason")) && currentUserId().equals(row.get("actor_id"))) return;
            throw new BizException(409,"复核项已处理");
        }
        if (shift && ("SETTLE".equals(decision) || "CANCEL".equals(decision))) {
            schedules.resolveArchivedShift(id,((Number)row.get("source_id")).longValue(),"SETTLE".equals(decision));
        } else if (shift || !"TRANSFER".equals(decision)) throw new BizException(400,"不支持的处置决定");
        db.update("UPDATE activity_exception SET status=?,decision=?,reason=?,actor_id=?,owner_id=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP WHERE org_id=? AND id=?",
                shift?"RESOLVED":"TRANSFERRED",decision,reason,currentUserId(),currentUserId(),a.getOrgId(),itemId);
    }

    @Transactional
    public void changeStatus(Long id, ActivityStatus target,Long expected,String operation) {
        if (target==ActivityStatus.ARCHIVED) schedules.lockPublicationOrg();
        Activity a = repository.lockById(id).orElseThrow(() -> new BizException(2001,"活动不存在"));
        if (a.getCancelledAt()!=null) throw new BizException(409,"活动已取消");
        if (target==ActivityStatus.EXECUTING) {
            if (Boolean.TRUE.equals(a.getPlanRequired()) && a.getEffectivePlanId()==null
                    || a.getEffectivePlanId()!=null && db.queryForList("SELECT id FROM activity_plan WHERE org_id=? AND activity_id=? AND id=? AND status='APPROVED'",
                    a.getOrgId(),id,a.getEffectivePlanId()).isEmpty())
                throw new BizException(409,"请先绑定已通过的执行定稿");
            if (db!=null && count(a,"""
                    task t WHERE t.org_id=? AND t.activity_id=? AND t.deleted=0 AND t.terminated_at IS NULL
                    AND t.required_for_closure=true AND (t.end_date IS NULL OR NOT EXISTS
                    (SELECT 1 FROM sys_user u WHERE u.org_id=t.org_id AND u.id=t.assignee_user_id AND u.status=1 AND u.deleted=0))
                    """)>0) throw new BizException(409,"必要任务缺少有效账号或期限");
            a.setExecutionStarted(true);
        }
        if (target==ActivityStatus.ARCHIVED) {
            if (operation==null || operation.isBlank()) operation=java.util.UUID.randomUUID().toString();
            var prior = db.queryForList("SELECT actor_id,activity_id FROM activity_event WHERE org_id=? AND action='ARCHIVE' AND operation_id=?",a.getOrgId(),operation);
            if (!prior.isEmpty()) {
                if (id.equals(prior.getFirst().get("activity_id")) && currentUserId().equals(prior.getFirst().get("actor_id"))
                        && (expected==null || a.getRevision()==expected+1)) return;
                throw new BizException(409,"操作号已使用");
            }
            if (a.getStatus()!=ActivityStatus.FINISHED || (expected!=null && !expected.equals(a.getRevision())) || !blockers(a).isEmpty())
                throw new BizException(409,"活动已变化或仍有未结事项，请重新检查");
            db.update("INSERT INTO activity_event(org_id,activity_id,action,from_status,to_status,actor_id,operation_id) VALUES(?,?,'ARCHIVE','FINISHED','ARCHIVED',?,?)",
                    a.getOrgId(),id,currentUserId(),operation);
        } else if (a.getStatus()==ActivityStatus.ARCHIVED) throw new BizException(409,"活动已归档");
        if (!a.getStatus().canGoTo(target)) {
            throw new BizException(2002, "活动状态不允许从 " + a.getStatus() + " 变更为 " + target);
        }
        if (a.getStatus()==ActivityStatus.EXECUTING) a.setExecutionStarted(true);
        a.setStatus(target);
        a.setUpdatedAt(LocalDateTime.now());
        repository.save(a);
    }

    @Transactional
    public void delete(Long id) {
        Activity a = lockForChildWrite(id);
        if (Boolean.TRUE.equals(a.getExecutionStarted()) || a.getStatus().ordinal()>=ActivityStatus.EXECUTING.ordinal()
                || db!=null && (count(a,"signin WHERE org_id=? AND activity_id=?")>0
                || count(a,"schedule WHERE org_id=? AND activity_id=? AND status IN ('PUBLISHED','ENDED')")>0))
            throw new BizException(409,"活动已有执行记录，请使用取消");
        schedules.cancelForActivityDeletion(id);
        a.setDeleted(1);
        a.setUpdatedAt(LocalDateTime.now());
        repository.save(a);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Activity lockForChildWrite(Long id) {
        return repository.lockById(id).filter(a -> a.getCancelledAt()==null && a.getStatus()!=ActivityStatus.ARCHIVED).orElseThrow(() -> new BizException(2001, "活动不存在"));
    }

    private void apply(Activity a, ActivityRequest req) {
        // EDGE-3: 校验日期先后关系
        if (req.getStartDate() != null && req.getEndDate() != null && req.getEndDate().isBefore(req.getStartDate())) {
            throw new BizException(2007, "结束日期不能早于开始日期");
        }
        a.setName(req.getName()); a.setTheme(req.getTheme()); a.setType(req.getType());
        a.setStartDate(req.getStartDate()); a.setEndDate(req.getEndDate()); a.setLocation(req.getLocation());
        a.setOrganizer(req.getOrganizer()); a.setTargetAudience(req.getTargetAudience());
        a.setHost(req.getHost()); a.setLeader(req.getLeader()); a.setDescription(req.getDescription());
        a.setUpdatedAt(LocalDateTime.now());
    }
}

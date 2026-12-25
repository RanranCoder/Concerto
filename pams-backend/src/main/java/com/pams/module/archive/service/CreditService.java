package com.pams.module.archive.service;

import com.pams.common.PageBounds;

import com.pams.common.BizException;
import com.pams.module.notification.service.BusinessNoticeService;
import com.pams.module.notification.service.BusinessNoticeService.Domain;
import com.pams.module.notification.service.BusinessNoticeService.Action;
import com.pams.common.PageResult;
import com.pams.module.archive.dto.CreditRequest;
import com.pams.module.archive.entity.CreditRecord;
import com.pams.module.archive.repository.CreditRecordRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class CreditService {
    @org.springframework.beans.factory.annotation.Autowired
    private BusinessNoticeService notices;
    private void notice(Domain domain,Action action,int count,Long actor) { if(notices!=null)notices.add(domain,action,count,actor); }
    private final CreditRecordRepository repository;
    private final org.springframework.jdbc.core.JdbcTemplate db;
    public CreditService(CreditRecordRepository repository, org.springframework.jdbc.core.JdbcTemplate db) {
        this.repository = repository;
        this.db = db;
    }

    public PageResult<Map<String, Object>> page(String keyword, Long userId, Long activityId, int page, int size) {
        page = PageBounds.page(page);
        size = PageBounds.size(size);
        Specification<CreditRecord> spec = (root, q, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            ps.add(cb.equal(root.get("entryStatus"), "ACTIVE"));
            if (keyword != null && !keyword.isBlank()) {
                String like = "%" + keyword.trim() + "%";
                ps.add(cb.or(cb.like(root.get("personName"), like),
                        cb.like(root.get("studentNo"), like),
                        cb.like(root.get("project"), like)));
            }
            if (userId != null) ps.add(cb.equal(root.get("userId"), userId));
            if (activityId != null) ps.add(cb.equal(root.get("activityId"), activityId));
            return cb.and(ps.toArray(new Predicate[0]));
        };
        Page<CreditRecord> p = repository.findAll(spec, PageRequest.of(page - 1, size, Sort.by(Sort.Direction.DESC, "id")));

        PageResult<Map<String, Object>> r = new PageResult<>();
        r.setRecords(p.getContent().stream().map(this::toVo).toList());
        r.setTotal(p.getTotalElements()); r.setCurrent(page); r.setSize(size);
        return r;
    }

    public Map<String, Object> toVo(CreditRecord c) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", c.getId());
        vo.put("userId", c.getUserId());
        vo.put("personName", c.getPersonName());
        vo.put("studentNo", c.getStudentNo() == null ? "" : c.getStudentNo());
        vo.put("activityId", c.getActivityId());
        vo.put("sourceActivityId", c.getSourceActivityId());
        vo.put("batchId", c.getBatchId());
        vo.put("project", c.getProject());
        vo.put("credit", c.getCredit());
        vo.put("basis", c.getBasis() == null ? "" : c.getBasis());
        vo.put("remark", c.getRemark() == null ? "" : c.getRemark());
        vo.put("recordBy", c.getRecordBy());
        vo.put("createdAt", c.getCreatedAt());
        return vo;
    }

    public Map<String,Object> summary(String keyword) {
        String like = "%" + (keyword==null?"":keyword.trim()) + "%";
        return db.queryForMap("""
            SELECT count(*) AS entries,coalesce(sum(credit),0) AS points FROM credit_record
            WHERE org_id=? AND entry_status='ACTIVE' AND (person_name LIKE ? OR student_no LIKE ? OR project LIKE ?)
            """,org(),like,like,like);
    }

    public List<Map<String,Object>> sources() {
        return db.queryForList("SELECT id,name FROM activity WHERE org_id=? AND deleted=0 ORDER BY id DESC",org());
    }

    @Transactional
    public CreditRecord create(Long recordBy, CreditRequest req) {
        String operation=req.getOperationId();
        if (operation!=null) {
            lockOperation(operation);
            var receipt=existing(operation,digest(req),recordBy);
            if (receipt!=null) return repository.findByBatchId(receipt.batchId()).getFirst();
        }
        CreditRecord c = new CreditRecord();
        c.setRecordBy(recordBy);
        c.setCreatedAt(LocalDateTime.now());
        validate(req.getProject(),req.getCredit(),req.getRemark());
        c.setProject(req.getProject().trim());
        c.setCredit(req.getCredit().setScale(2));
        c.setBasis(req.getBasis());
        c.setRemark(req.getRemark());
        c.setPersonName(req.getPersonName().trim());
        c.setStudentNo(req.getStudentNo());
        c.setBatchId(UUID.randomUUID().toString());
        if (req.getActivityId()!=null) {
            activity(req.getActivityId(),true);
            var preview = evaluate(new Batch(req.getActivityId(),req.getProject(),req.getCredit(),req.getRemark(),null,null,null),true);
            var matches = preview.items().stream().filter(i -> "ELIGIBLE".equals(i.status())
                    && i.personName().equals(c.getPersonName())
                    && (req.getUserId()!=null ? req.getUserId().equals(i.userId())
                        : req.getStudentNo()!=null && !req.getStudentNo().isBlank() && req.getStudentNo().equals(i.studentNo()))).toList();
            if (matches.size()!=1) throw new BizException(409,"无法唯一核验签到资格或已入账");
            identify(c,matches.getFirst(),req.getActivityId());
        } else {
            if (req.getUserId()==null && (req.getStudentNo()==null || req.getStudentNo().isBlank()))
                throw new BizException(400,"请提供账号或学号");
            String key = req.getUserId()==null ? "student_no" : "id";
            var users = db.queryForList("SELECT id,student_no,real_name FROM sys_user WHERE org_id=? AND "+key
                    +"=? AND status=1 AND deleted=0 ORDER BY id FOR UPDATE",
                    org(),req.getUserId()==null?req.getStudentNo().trim():req.getUserId());
            if (users.size()!=1 || !c.getPersonName().equals(users.getFirst().get("real_name"))
                    || (req.getStudentNo()!=null && !req.getStudentNo().trim().equals(users.getFirst().get("student_no"))))
                throw new BizException(409,"无法唯一核验账号，请核对姓名和学号");
            c.setUserId((Long)users.getFirst().get("id"));
            c.setStudentNo((String)users.getFirst().get("student_no"));
            c.setSubjectKey("user:"+c.getUserId());
        }
        CreditRecord saved=repository.save(c);
        if (operation!=null) {
            db.update("""
                INSERT INTO credit_batch(id,org_id,activity_id,project_code,actor_id,operation_id,baseline,status,added,skipped,review_count)
                VALUES(?,?,?,?,?,?,?,'POSTED',1,0,0)
                """,c.getBatchId(),org(),c.getActivityId(),c.getProjectCode(),recordBy,operation,digest(req));
        }
        notice(Domain.QUALITY,Action.ADD,1,recordBy);
        return saved;
    }

    private static final String PROJECT = "PARTICIPATE";
    public record Batch(Long sourceActivityId, String project, BigDecimal credit, String remark,
                        List<Long> sourceIds, String baseline, String operationId) {}
    public record Candidate(long sourceId, Long userId, String personName, String studentNo,
                            String status, String reason, String signedAt, String verification) {}
    public record Preview(boolean allowed, List<String> blockers, List<String> warnings,
                          List<Candidate> items, String baseline) {}
    public record Receipt(String batchId,int added,int skipped,int reviewCount) {}
    public record Reversal(List<Long> recordIds,String reason,String operationId) {}

    private long org() {
        Long org = com.pams.common.OrgContext.get();
        if (org==null) throw new BizException(403,"请先登录组织");
        return org;
    }

    private static void validate(String project, BigDecimal credit, String remark) {
        if (project==null || project.isBlank() || project.length()>100 || (remark!=null && remark.length()>200))
            throw new BizException(400,"请检查项目或备注长度");
        if (credit==null || credit.signum()<=0 || credit.scale()>2 || credit.compareTo(new BigDecimal("99.99"))>0)
            throw new BizException(400,"加分值应为 0.01 到 99.99，最多两位小数");
    }

    private void activity(Long id,boolean lock) {
        if (id==null) throw new BizException(400,"请选择活动");
        if (db.queryForList("SELECT id FROM activity WHERE org_id=? AND id=? AND deleted=0"+(lock?" FOR UPDATE":""),org(),id).isEmpty())
            throw new BizException(404,"活动不存在");
    }

    private static String digest(Object value) {
        try {
            byte[] bytes = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(value);
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception ex) { throw new IllegalStateException(ex); }
    }

    @Transactional(readOnly=true)
    public Preview preview(Batch request) {
        activity(request.sourceActivityId(),false);
        return evaluate(request,false);
    }

    private Preview evaluate(Batch request,boolean lock) {
        validate(request.project(),request.credit(),request.remark());
        var ids = request.sourceIds();
        if (ids!=null && (ids.isEmpty() || ids.size()>5000 || ids.stream().anyMatch(java.util.Objects::isNull)))
            throw new BizException(400,"请选择有效签到编号");
        var selected = ids==null ? null : new java.util.HashSet<>(ids);
        var seen = new java.util.HashSet<Long>();
        var rows = new ArrayList<Candidate>();
        var prior = repository.findBySourceActivityId(request.sourceActivityId()).stream()
                .filter(c -> "ACTIVE".equals(c.getEntryStatus())).toList();
        var credited = prior.stream().map(CreditRecord::getUserId).collect(java.util.stream.Collectors.toSet());
        var legacy = db.queryForList("SELECT id FROM credit_record WHERE org_id=? AND activity_id=? AND source_activity_id IS NULL AND entry_status='ACTIVE'",org(),request.sourceActivityId());
        if (lock) db.queryForList("""
            SELECT id FROM sys_user WHERE org_id=? AND id IN
            (SELECT person_id FROM signin WHERE org_id=? AND activity_id=?) ORDER BY id FOR UPDATE
            """, org(),org(),request.sourceActivityId());
        var evidence = db.queryForList("""
            SELECT s.id,s.person_id,s.sign_time,s.sign_type,s.scan_verification,s.student_no AS evidence_no,
                   u.real_name,u.student_no,u.status,u.deleted
            FROM signin s LEFT JOIN sys_user u ON u.org_id=s.org_id AND u.id=s.person_id
            WHERE s.org_id=? AND s.activity_id=? AND s.evidence_status='VALID' ORDER BY s.id
            """+(lock?" FOR UPDATE OF s":""),org(),request.sourceActivityId());
        for (var row:evidence) {
            long id = ((Number)row.get("id")).longValue();
            if (selected!=null && !selected.remove(id)) continue;
            Long user = (Long)row.get("person_id");
            String name = (String)row.get("real_name");
            String no = (String)row.get("student_no");
            String status = "ELIGIBLE", reason = "已核验";
            if (name==null || row.get("sign_time")==null || !"1".equals(String.valueOf(row.get("status")))
                    || !"0".equals(String.valueOf(row.get("deleted")))
                    || "SELF_REPORTED".equals(row.get("scan_verification"))
                    || !("ACCOUNT".equals(row.get("scan_verification")) || "MANUAL".equals(row.get("sign_type")))
                    || (row.get("evidence_no")!=null && !row.get("evidence_no").equals(no))) {
                status="REVIEW"; reason="账号、学号或签到凭证待核对";
            } else if (!legacy.isEmpty() || credited.contains(null)) {
                status="REVIEW"; reason="本场存在未核实历史账";
            } else if (!seen.add(user) || credited.contains(user)) {
                status="SKIP"; reason="同一账号本场重复";
            }
            rows.add(new Candidate(id,user,name,no,status,reason,String.valueOf(row.get("sign_time")),
                    row.get("sign_type")+":"+row.get("scan_verification")));
        }
        if (selected!=null && !selected.isEmpty()) throw new BizException(409,"签到来源已变化，请重新预览");
        boolean allowed = rows.stream().anyMatch(c -> "ELIGIBLE".equals(c.status()));
        String baseline = digest(java.util.Arrays.asList(org(),request.sourceActivityId(),request.project(),request.credit(),request.remark(),rows));
        return new Preview(allowed,allowed?List.of():List.of("没有可入账人员"),List.of(),rows,baseline);
    }

    private void identify(CreditRecord c,Candidate item,Long activityId) {
        c.setSourceActivityId(activityId);
        c.setActivityId(activityId);
        c.setProjectCode(PROJECT);
        c.setUserId(item.userId());
        c.setSubjectKey("user:"+item.userId());
        c.setEvidenceId(item.sourceId());
        c.setPersonName(item.personName());
        c.setStudentNo(item.studentNo());
    }

    private void lockOperation(String operation) {
        if (operation==null || operation.isBlank() || operation.length()>64) throw new BizException(400,"请提供操作号");
        db.queryForList("SELECT id FROM organization WHERE id=? FOR UPDATE",org());
    }

    private Receipt existing(String operation,String fingerprint,Long actor) {
        var replay = db.query("SELECT * FROM credit_batch WHERE org_id=? AND operation_id=?",(rs,n) -> {
            if (!actor.equals(rs.getLong("actor_id")) || !fingerprint.equals(rs.getString("baseline")))
                throw new BizException(409,"操作号已使用");
            return new Receipt(rs.getString("id"),rs.getInt("added"),rs.getInt("skipped"),rs.getInt("review_count"));
        },org(),operation);
        return replay.isEmpty()?null:replay.getFirst();
    }

    @Transactional
    public Receipt confirm(Batch request,Long actor) {
        if (request.baseline()==null) throw new BizException(409,"请升级客户端并重新预览");
        lockOperation(request.operationId());
        activity(request.sourceActivityId(),true);
        String fingerprint = digest(request);
        var replay=existing(request.operationId(),fingerprint,actor);
        if (replay!=null) return replay;
        Preview preview=evaluate(request,true);
        if (!preview.allowed() || !preview.baseline().equals(request.baseline())) throw new BizException(409,"资格已变化，请重新预览");
        String id=UUID.randomUUID().toString();
        int added=0, skipped=0, review=0;
        for (var item:preview.items()) {
            if ("SKIP".equals(item.status())) { skipped++; continue; }
            if (!"ELIGIBLE".equals(item.status())) { review++; continue; }
            var c=new CreditRecord();
            identify(c,item,request.sourceActivityId());
            c.setBatchId(id);
            c.setRecordBy(actor);
            c.setCreatedAt(LocalDateTime.now());
            c.setProject(request.project().trim());
            c.setBasis(PROJECT);
            c.setCredit(request.credit());
            c.setRemark(request.remark());
            repository.save(c);
            added++;
        }
        db.update("""
            INSERT INTO credit_batch(id,org_id,activity_id,project_code,actor_id,operation_id,baseline,status,added,skipped,review_count)
            VALUES(?,?,?,?,?,?,?,'POSTED',?,?,?)
            """,id,org(),request.sourceActivityId(),PROJECT,actor,request.operationId(),fingerprint,added,skipped,review);
        notice(Domain.QUALITY_BATCH,Action.ADD,added,actor);
        return new Receipt(id,added,skipped,review);
    }

    public List<Map<String,Object>> details(String batch) {
        var rows = db.queryForList("""
            SELECT c.id,c.user_id AS "userId",c.person_name,c.project,c.credit,c.record_by,c.entry_status,r.reason,r.actor_id,c.evidence_id
            FROM credit_record c LEFT JOIN credit_reversal r ON r.org_id=c.org_id AND r.record_id=c.id
            WHERE c.org_id=? AND (c.batch_id=? OR (c.batch_id IS NULL AND concat('single-',c.id)=?)) ORDER BY c.id
            """,org(),batch,batch);
        if (rows.isEmpty()) throw new BizException(404,"批次不存在");
        return rows;
    }

    @Transactional
    public int reverse(String batch,Reversal request,Long actor) {
        var ids=request.recordIds();
        if (ids==null || ids.isEmpty() || ids.stream().anyMatch(java.util.Objects::isNull) || new java.util.HashSet<>(ids).size()!=ids.size()
                || request.reason()==null || request.reason().isBlank() || request.reason().length()>500)
            throw new BizException(400,"请指定明细和冲正原因");
        lockOperation(request.operationId());
        var prior=db.queryForList("SELECT * FROM credit_reversal WHERE org_id=? AND operation_id=?",org(),request.operationId());
        if (!prior.isEmpty()) {
            if (prior.size()==ids.size() && prior.stream().allMatch(r -> actor.equals(r.get("actor_id")) && ids.contains(r.get("record_id"))
                    && batch.equals(r.get("batch_id")) && request.reason().equals(r.get("reason")))) return ids.size();
            throw new BizException(409,"操作号已使用");
        }
        for (Long id:ids.stream().sorted().toList()) {
            if (db.update("""
                UPDATE credit_record SET entry_status='REVERSED' WHERE org_id=? AND id=? AND entry_status='ACTIVE'
                AND (batch_id=? OR (batch_id IS NULL AND concat('single-',id)=?))
                """,org(),id,batch,batch)!=1) throw new BizException(409,"明细不可冲正，请刷新批次");
            db.update("INSERT INTO credit_reversal(org_id,record_id,batch_id,reason,actor_id,operation_id) VALUES(?,?,?,?,?,?)",
                    org(),id,batch,request.reason(),actor,request.operationId());
        }
        notice(Domain.QUALITY_DELETE,Action.ROLLBACK,ids.size(),actor);
        return ids.size();
    }
}

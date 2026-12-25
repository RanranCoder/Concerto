package com.pams.module.party.service;

import com.pams.common.*;
import com.pams.module.permission.service.TenantAuthorizationService;
import com.pams.security.LoginUser;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import com.pams.module.notification.service.BusinessNoticeService;
import com.pams.module.notification.service.BusinessNoticeService.Domain;
import com.pams.module.notification.service.BusinessNoticeService.Action;
import com.pams.module.party.dto.PartyInvestigationRequest;
import com.pams.module.party.dto.PartyRegisterRequest;
import com.pams.module.party.dto.PartyRosterRequest;
import com.pams.module.party.dto.PartyTransferRequest;
import com.pams.module.party.entity.PartyInvestigation;
import com.pams.module.party.entity.PartyRegister;
import com.pams.module.party.entity.PartyRoster;
import com.pams.module.party.entity.PartyTransfer;
import com.pams.module.party.repository.PartyInvestigationRepository;
import com.pams.module.party.repository.PartyMemberRepository;
import com.pams.module.party.repository.PartyRegisterRepository;
import com.pams.module.party.repository.PartyRosterRepository;
import com.pams.module.party.repository.PartyTransferRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 党务台账中的名单/函调/登记/转移 CRUD，均校验所属成员存在。
 */
@Service
public class PartyRecordService {
    @org.springframework.beans.factory.annotation.Autowired
    private BusinessNoticeService notices;
    private void notice(Domain domain,Action action,int count,Long actor) { if(notices!=null)notices.add(domain,action,count,actor); }
    @org.springframework.beans.factory.annotation.Autowired private JdbcTemplate db;
    @org.springframework.beans.factory.annotation.Autowired private TenantAuthorizationService auth;
    private final PartyMemberRepository memberRepo;
    private final PartyRosterRepository rosterRepo;
    private final PartyInvestigationRepository investigationRepo;
    private final PartyRegisterRepository registerRepo;
    private final PartyTransferRepository transferRepo;

    public PartyRecordService(PartyMemberRepository memberRepo,
                              PartyRosterRepository rosterRepo,
                              PartyInvestigationRepository investigationRepo,
                              PartyRegisterRepository registerRepo,
                              PartyTransferRepository transferRepo) {
        this.memberRepo = memberRepo;
        this.rosterRepo = rosterRepo;
        this.investigationRepo = investigationRepo;
        this.registerRepo = registerRepo;
        this.transferRepo = transferRepo;
    }

    private void requireMember(Long memberId) {
        if (memberId == null) {
            throw new BizException(3003, "成员不能为空");
        }
        if (!memberRepo.existsById(memberId)) {
            throw new BizException(3001, "成员不存在");
        }
    }

    // ===================== 名单 roster =====================

    public List<PartyRoster> listRosters(String type, String issueNo) {
        if (issueNo != null && !issueNo.isBlank()) {
            return rosterRepo.findByIssueNo(issueNo);
        }
        if (type != null && !type.isBlank()) {
            return rosterRepo.findByRosterType(type);
        }
        return rosterRepo.findAll();
    }

    @Transactional
    public Long createRoster(PartyRosterRequest req) {
        PartyRoster r = new PartyRoster();
        applyRoster(r, req);
        r.setCreatedAt(LocalDateTime.now());
        Long saved=rosterRepo.save(r).getId();
        notice(Domain.PARTY_RECORD,Action.ADD,1,null);
        return saved;
    }

    @Transactional
    public void updateRoster(Long id, PartyRosterRequest req) {
        PartyRoster r = rosterRepo.findById(id).orElseThrow(() -> new BizException(3004, "名单记录不存在"));
        applyRoster(r, req);
        rosterRepo.save(r);
        notice(Domain.PARTY_RECORD,Action.UPDATE,1,null);
    }

    @Transactional
    public void deleteRoster(Long id) {
        if (!rosterRepo.existsById(id)) {
            throw new BizException(3004, "名单记录不存在");
        }
        rosterRepo.deleteById(id);
        notice(Domain.PARTY_RECORD,Action.DELETE,1,null);
    }

    private void applyRoster(PartyRoster r, PartyRosterRequest req) {
        r.setRosterType(req.getRosterType());
        r.setIssueNo(req.getIssueNo());
        r.setName(req.getName());
        r.setGender(req.getGender());
        r.setStudentNo(req.getStudentNo());
        r.setClassName(req.getClassName());
        r.setBranchName(req.getBranchName());
        r.setRemark(req.getRemark());
    }

    // ===================== 函调 investigation =====================

    public List<PartyInvestigation> listInvestigations(Long memberId) {
        if (memberId != null) {
            return investigationRepo.findByMemberId(memberId);
        }
        return investigationRepo.findAll();
    }

    @Transactional
    public Long createInvestigation(PartyInvestigationRequest req) {
        requireMember(req.getMemberId());
        PartyInvestigation e = new PartyInvestigation();
        applyInvestigation(e, req);
        e.setCreatedAt(LocalDateTime.now());
        Long saved=investigationRepo.save(e).getId();
        notice(Domain.PARTY_LETTER,Action.ADD,1,null);
        return saved;
    }

    @Transactional
    public void updateInvestigation(Long id, PartyInvestigationRequest req) {
        PartyInvestigation e = investigationRepo.findById(id)
                .orElseThrow(() -> new BizException(3005, "函调记录不存在"));
        if(!Objects.equals(e.getMemberId(),req.getMemberId())) ensureUntracked("investigation",id);
        requireMember(req.getMemberId());
        applyInvestigation(e, req);
        investigationRepo.save(e);
        notice(Domain.PARTY_LETTER,Action.UPDATE,1,null);
    }

    @Transactional
    public void deleteInvestigation(Long id) {
        ensureUntracked("investigation",id);
        if (!investigationRepo.existsById(id)) {
            throw new BizException(3005, "函调记录不存在");
        }
        investigationRepo.deleteById(id);
        notice(Domain.PARTY_LETTER,Action.DELETE,1,null);
    }

    private void applyInvestigation(PartyInvestigation e, PartyInvestigationRequest req) {
        e.setMemberId(req.getMemberId());
        e.setFatherName(req.getFatherName());
        e.setFatherBranch(req.getFatherBranch());
        e.setFatherBranchAddr(req.getFatherBranchAddr());
        e.setMotherName(req.getMotherName());
        e.setMotherBranch(req.getMotherBranch());
        e.setMotherBranchAddr(req.getMotherBranchAddr());
        e.setRelativeName(req.getRelativeName());
        e.setRelativeBranch(req.getRelativeBranch());
        e.setRelativeBranchAddr(req.getRelativeBranchAddr());
    }

    // ===================== 登记 register =====================

    public List<PartyRegister> listRegisters(Long memberId) {
        if (memberId != null) {
            return registerRepo.findByMemberId(memberId);
        }
        return registerRepo.findAll();
    }

    @Transactional
    public Long createRegister(PartyRegisterRequest req) {
        requireMember(req.getMemberId());
        PartyRegister e = new PartyRegister();
        applyRegister(e, req);
        e.setCreatedAt(LocalDateTime.now());
        Long saved=registerRepo.save(e).getId();
        notice(Domain.PARTY_RECORD,Action.ADD,1,null);
        return saved;
    }

    @Transactional
    public void updateRegister(Long id, PartyRegisterRequest req) {
        PartyRegister e = registerRepo.findById(id).orElseThrow(() -> new BizException(3006, "登记记录不存在"));
        requireMember(req.getMemberId());
        applyRegister(e, req);
        registerRepo.save(e);
        notice(Domain.PARTY_RECORD,Action.UPDATE,1,null);
    }

    @Transactional
    public void deleteRegister(Long id) {
        if (!registerRepo.existsById(id)) {
            throw new BizException(3006, "登记记录不存在");
        }
        registerRepo.deleteById(id);
        notice(Domain.PARTY_RECORD,Action.DELETE,1,null);
    }

    private void applyRegister(PartyRegister e, PartyRegisterRequest req) {
        e.setMemberId(req.getMemberId());
        e.setCollege(req.getCollege());
        e.setBranch(req.getBranch());
        e.setClassName(req.getClassName());
        e.setName(req.getName());
        e.setGender(req.getGender());
        e.setBirthDate(req.getBirthDate());
        e.setNativePlace(req.getNativePlace());
        e.setNation(req.getNation());
        e.setIdCard(req.getIdCard());
        e.setPhone(req.getPhone());
        e.setHomeAddress(req.getHomeAddress());
        e.setApplyDate(req.getApplyDate());
        e.setEducation(req.getEducation());
        e.setTalkPerson(req.getTalkPerson());
        e.setConditionNote(req.getConditionNote());
        e.setRemark(req.getRemark());
    }

    // ===================== 转移 transfer =====================

    public List<PartyTransfer> listTransfers(Long memberId) {
        if (memberId != null) {
            return transferRepo.findByMemberId(memberId);
        }
        return transferRepo.findAll();
    }

    @Transactional
    public Long createTransfer(PartyTransferRequest req) {
        requireMember(req.getMemberId());
        PartyTransfer e = new PartyTransfer();
        applyTransfer(e, req);
        e.setCreatedAt(LocalDateTime.now());
        Long saved=transferRepo.save(e).getId();
        notice(Domain.PARTY_RECORD,Action.ADD,1,null);
        return saved;
    }

    @Transactional
    public void updateTransfer(Long id, PartyTransferRequest req) {
        PartyTransfer e = transferRepo.findById(id).orElseThrow(() -> new BizException(3007, "转移记录不存在"));
        if(!Objects.equals(e.getMemberId(),req.getMemberId())) ensureUntracked("transfer",id);
        requireMember(req.getMemberId());
        applyTransfer(e, req);
        transferRepo.save(e);
        notice(Domain.PARTY_RECORD,Action.UPDATE,1,null);
    }

    @Transactional
    public void deleteTransfer(Long id) {
        ensureUntracked("transfer",id);
        if (!transferRepo.existsById(id)) {
            throw new BizException(3007, "转移记录不存在");
        }
        transferRepo.deleteById(id);
        notice(Domain.PARTY_RECORD,Action.DELETE,1,null);
    }

    private void applyTransfer(PartyTransfer e, PartyTransferRequest req) {
        e.setMemberId(req.getMemberId());
        e.setClassName(req.getClassName());
        e.setName(req.getName());
        e.setGender(req.getGender());
        e.setNation(req.getNation());
        e.setIsProbationary(req.getIsProbationary());
        e.setIdCard(req.getIdCard());
        e.setReceiveOrg(req.getReceiveOrg());
        e.setPhone(req.getPhone());
        e.setWechat(req.getWechat());
        e.setIsOnline(req.getIsOnline());
        e.setSignDate(req.getSignDate());
        e.setRemark(req.getRemark());
    }
    public List<java.util.Map<String,Object>> progress(String type,long id,LoginUser user) {
        check(type,id,user,false);
        return db.queryForList("SELECT owner_id,due_at,status,receipt_file_id,reason,closed_at FROM party_followup WHERE org_id=? AND record_type=? AND record_id=?",
                user.getOrgId(),type,id);
    }

    private void ensureUntracked(String type,long id) {
        Long org=OrgContext.get();
        if(org==null) throw new BizException(403,"组织不可见");
        db.queryForList("SELECT id FROM party_"+type+" WHERE org_id=? AND id=? FOR UPDATE",org,id);
        if(!db.queryForList("SELECT 1 FROM party_followup WHERE org_id=? AND record_type=? AND record_id=?",org,type,id).isEmpty())
            throw new BizException(409,"已有办理记录，不能删除或转移原台账");
    }

    private void check(String type,long id,LoginUser user,boolean lock) {
        String permission=switch(type) {
            case "investigation" -> "party:letter";
            case "transfer" -> "party:entry";
            default -> throw new BizException(400,"不支持的事项");
        };
        if(!Objects.equals(OrgContext.get(),user.getOrgId()) || !auth.isPackEnabled(user.getOrgId(),"party")
                || !auth.business(user.getId()).contains(permission))
            throw new BizException(403,"没有办理权限");
        if(db.queryForList("SELECT id FROM party_"+type+" WHERE org_id=? AND id=?"+(lock?" FOR UPDATE":""),
                user.getOrgId(),id).isEmpty()) throw new BizException(404,"台账不存在");
    }

    public record FollowupAction(String status,LocalDateTime dueAt,Long receiptFileId,String reason) {}
    @Transactional
    public void act(String type,long id,FollowupAction action,
                    LoginUser user) {
        check(type,id,user,true);
        long org=user.getOrgId(), uid=user.getId();
        var now=LocalDateTime.now(BusinessTime.ZONE);
        if("OPEN".equals(action.status())) {
            if(action.dueAt()==null || !action.dueAt().isAfter(now)) throw new BizException(400,"请选择未来期限");
            if(!db.queryForList("SELECT 1 FROM party_followup WHERE org_id=? AND record_type=? AND record_id=?",
                    org,type,id).isEmpty()) throw new BizException(409,"已登记办理");
            db.update("""
                INSERT INTO party_followup(org_id,record_type,record_id,owner_id,due_at,created_by)
                VALUES(?,?,?,?,?,?)
                """,org,type,id,uid,action.dueAt(),uid);
        } else {
            boolean received="RECEIVED".equals(action.status());
            if(received) {
                if(db.queryForList("SELECT id FROM file_record WHERE org_id=? AND uploader_id=? AND id=? AND biz_type=? FOR UPDATE",
                        org,uid,action.receiptFileId(),"investigation".equals(type)?"PARTY_LETTER_RECEIPT":"PARTY_ENTRY_RECEIPT").isEmpty()) throw new BizException(400,"请提供本人上传的回执");
            } else if(!"STOPPED".equals(action.status()) || action.reason()==null || action.reason().isBlank()
                    || action.reason().length()>500) throw new BizException(400,"请填写终止原因");
            if(db.update("""
                UPDATE party_followup SET status=?,receipt_file_id=?,reason=?,closed_at=?,closed_by=?
                WHERE org_id=? AND record_type=? AND record_id=? AND owner_id=? AND status='OPEN'
                """,action.status(),received?action.receiptFileId():null,received?null:action.reason(),now,uid,
                    org,type,id,uid)!=1) throw new BizException(409,"仅承办人可办理未结事项");
        }

    }
}

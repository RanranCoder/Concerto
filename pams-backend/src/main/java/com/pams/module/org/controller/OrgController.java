package com.pams.module.org.controller;

import com.pams.common.Result;
import com.pams.common.BizException;
import com.pams.module.org.dto.OrgDisplay;
import com.pams.module.org.dto.OrgRegisterRequest;
import com.pams.module.org.dto.OrgUnitVO;
import com.pams.module.org.dto.OrgUpdateRequest;
import com.pams.module.org.dto.UnitSaveRequest;
import com.pams.module.org.entity.OrgInvitation;
import com.pams.module.org.entity.OrgPosition;
import com.pams.module.org.service.OrgRegisterRateLimiter;
import com.pams.module.org.service.OrgService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 组织注册与组织架构。
 *
 * <p>阶段 1：注册免登录（SecurityConfig permitAll）；组织信息读取登录即可；
 * 架构与组织信息修改限 ADMIN（TEACHER / DIRECTOR，与 RoleExprs.ADMIN 一致）。
 */
@RestController
@RequestMapping("/api/orgs")
public class OrgController {

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate db;

    @PreAuthorize("hasAuthority('org:manage')")
    @GetMapping("/current/closure-audit")
    public Result<Map<String,Object>> closureAudit() {
        Long org=com.pams.common.OrgContext.get();
        if (org==null) throw new BizException(403,"组织不可用");
        return Result.ok(db.queryForMap("""
            SELECT (SELECT count(*) FROM activity_exception WHERE org_id=? AND status='OPEN') AS pending,
                   (SELECT count(*) FROM activity_exception WHERE org_id=? AND status='RESOLVED') AS resolved,
                   (SELECT count(*) FROM activity_exception WHERE org_id=? AND status='TRANSFERRED') AS transferred,
                   (SELECT count(*) FROM member m WHERE org_id=? AND deleted=0 AND NOT EXISTS
                      (SELECT 1 FROM member_account_link l WHERE l.member_id=m.id AND l.org_id=m.org_id AND l.source NOT LIKE 'void:%')) AS unlinked,
                   (SELECT count(*) FROM credit_record WHERE org_id=? AND entry_status='ACTIVE' AND subject_key IS NULL) AS unverified,
                   (SELECT count(*) FROM credit_reversal WHERE org_id=?) AS reversals,
                   (SELECT count(*) FROM (SELECT member_id FROM party_stage WHERE org_id=? AND status='CURRENT'
                      GROUP BY member_id HAVING count(*)>1) conflicts) AS conflicts
            """,org,org,org,org,org,org,org));
    }

    private final OrgService orgService;
    private final OrgRegisterRateLimiter rateLimiter;

    public OrgController(OrgService orgService, OrgRegisterRateLimiter rateLimiter) {
        this.orgService = orgService;
        this.rateLimiter = rateLimiter;
    }

    /** 注册组织（含架构树）。免登录 + 按来源限流。 */
    @PostMapping("/register")
    public Result<Map<String, Object>> register(@RequestBody OrgRegisterRequest req,
                                                HttpServletRequest request) {
        return Result.ok(rateLimiter.register(request.getRemoteAddr(), () -> orgService.register(req)));
    }

    /** 组织公开列表（免登录）：登录页组织选择与品牌。仅返回非敏感字段。 */
    @GetMapping("/public")
    public Result<List<Map<String, Object>>> publicList() {
        return Result.ok(orgService.listPublic());
    }

    /** 当前组织信息（品牌 / 术语 / 领域包）。 */
    @GetMapping("/current")
    public Result<OrgDisplay> current() {
        return Result.ok(orgService.currentDisplay());
    }

    /** 修改当前组织信息。限 ADMIN。 */
    @PutMapping("/current")
    @PreAuthorize("hasAuthority('org:manage')")
    public Result<Void> updateCurrent(@RequestBody OrgUpdateRequest req) {
        orgService.updateCurrent(req.getName(), req.getShortName(), req.getLogoUrl(),
                req.getThemeColor(), req.getEnabledPacks());
        return Result.ok(null);
    }

    public record PackChange(Boolean enabled) {}

    @PutMapping("/current/packs/{code}")
    @PreAuthorize("hasAuthority('org:manage')")
    public Result<List<String>> updatePack(@PathVariable String code, @RequestBody PackChange change) {
        if (change.enabled() == null) throw new BizException(400, "请选择是否启用组件包");
        return Result.ok(orgService.updatePack(code, change.enabled()));
    }

    /** 架构树。 */
    @GetMapping("/current/structure")
    @PreAuthorize("hasAuthority('org:manage') or hasAuthority('org:structure:manage')")
    public Result<com.pams.module.org.dto.OrgStructureVO> structure() {
        return Result.ok(orgService.structure());
    }

    @GetMapping("/current/units")
    public Result<List<OrgUnitVO>> units() {
        return Result.ok(orgService.listUnits());
    }

    /** 岗位列表（架构 → 角色映射）。 */
    @GetMapping("/current/positions")
    public Result<List<OrgPosition>> positions() {
        return Result.ok(orgService.listPositions());
    }

    @PostMapping("/current/units")
    @PreAuthorize("hasAuthority('org:structure:manage')")
    public Result<Long> createUnit(@RequestBody UnitSaveRequest req) {
        return Result.ok(orgService.createUnit(req));
    }

    @PutMapping("/current/units/{id}")
    @PreAuthorize("hasAuthority('org:structure:manage')")
    public Result<Void> updateUnit(@PathVariable Long id, @RequestBody UnitSaveRequest req) {
        orgService.updateUnit(id, req);
        return Result.ok(null);
    }

    @DeleteMapping("/current/units/{id}")
    @PreAuthorize("hasAuthority('org:structure:manage')")
    public Result<Void> deleteUnit(@PathVariable Long id) {
        orgService.deleteUnit(id);
        return Result.ok(null);
    }

    @PostMapping("/current/invitations")
    @PreAuthorize("hasAuthority('org:invite')")
    public Result<OrgInvitation> createInvitation(@RequestBody Map<String, Object> body) {
        String roleCode = (String) body.get("roleCode");
        Long orgUnitId = body.get("orgUnitId") == null ? null : Long.valueOf(body.get("orgUnitId").toString());
        Integer ttlHours = body.get("ttlHours") == null ? null : Integer.valueOf(body.get("ttlHours").toString());
        return Result.ok(orgService.createInvitation(roleCode, orgUnitId, ttlHours));
    }
}

package com.pams.module.user;

import com.pams.common.PageBounds;

import com.pams.common.BizException;
import com.pams.common.OrgContext;
import com.pams.common.PageResult;
import com.pams.entity.Department;
import com.pams.entity.Role;
import com.pams.entity.User;
import com.pams.module.user.dto.UserSaveRequest;
import com.pams.repository.DepartmentRepository;
import com.pams.repository.RoleRepository;
import com.pams.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@Service
public class UserService {
    @Autowired(required = false)
    private com.pams.module.permission.service.TenantAuthorizationService authorization;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final DepartmentRepository departmentRepository;
    private final RoleRepository roleRepository;

    @Autowired
    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder,
                       DepartmentRepository departmentRepository, RoleRepository roleRepository) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.departmentRepository = departmentRepository;
        this.roleRepository = roleRepository;
    }

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this(userRepository, passwordEncoder, null, null);
    }

    /**
     * 用户选项（PRD-v5 F5 选人组件数据源）：仅返回 id/姓名/部门/角色等最小字段，
     * 不含用户名/手机号等敏感信息，登录即可用（排班选人、群聊负责人等场景）。
     */
    public java.util.List<Map<String, Object>> options() {
        return options(null);
    }

    @Transactional(readOnly = true)
    public java.util.List<Map<String, Object>> options(Long deptId) {
        var users = deptId == null ? userRepository.findAll(Sort.by(Sort.Direction.ASC, "id"))
                : userRepository.findByOrgIdAndDeptIdAndStatusOrderByIdAsc(OrgContext.getOrDefault(), deptId, 1);
        return users.stream()
                .filter(u -> OrgContext.getOrDefault().equals(u.getOrgId())) // 显式按组织过滤（A3）
                .map(u -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("id", u.getId());
                    m.put("realName", u.getRealName());
                    m.put("deptId", u.getDept() == null ? null : u.getDept().getId());
                    m.put("deptName", u.getDept() == null ? null : u.getDept().getName());
                    m.put("roleName", u.getRole() == null ? null : u.getRole().getName());
                    return m;
                })
                .toList();
    }

    /**
     * 判断角色数据范围是否为本部门（DEPT）。
     * 由 Role.dataScope 决定：干事（STAFF）dataScope=DEPT → 只能看本部门；
     * 部长及以上 dataScope=ALL → 可全量查看。Task 5 预留，Task 26 接入。
     */
    public boolean isDeptScoped(Role role) {
        return role != null && "DEPT".equals(role.getDataScope());
    }

    /**
     * 防提权校验：被授予角色的 level 不得超过当前操作者 level。
     * 部长（level 3）不能创建/改造成主任（4）或指导老师（5）。currentLevel 为 null 时放行（保留旧行为）。
     */
    private void checkAssignableLevel(Role targetRole, Integer currentLevel) {
        if (currentLevel == null) return;
        Integer targetLevel = targetRole.getLevel() == null ? 0 : targetRole.getLevel();
        if (targetLevel > currentLevel) {
            throw new BizException(1007, "不能授予高于自己级别的角色");
        }
    }

    public PageResult<Map<String, Object>> page(String keyword, Long deptId, Long currentDeptId,
                                                boolean forceOwnDept, int page, int size) {
        return page(keyword, deptId, currentDeptId, forceOwnDept, null, null, null, page, size);
    }

    public PageResult<Map<String, Object>> page(String keyword, Long deptId, Long currentDeptId,
            boolean forceOwnDept, String accountStatus, Long roleId, String managementSource, int page, int size) {
        if (accountStatus != null && !java.util.Set.of("ENABLED", "PENDING", "DISABLED").contains(accountStatus))
            throw new BizException(400, "不支持的账号状态");
        if (managementSource != null && !java.util.Set.of("OWNER", "DELEGATED", "NONE").contains(managementSource))
            throw new BizException(400, "不支持的管理身份");
        var identities = authorization == null ? Map.<Long, String>of() : authorization.accountManagementSources();
        var pending = authorization == null ? java.util.Set.<Long>of() : authorization.pendingAccountIds();
        Long filterDept = forceOwnDept ? currentDeptId : deptId;
        Page<User> p = userRepository.findAll((root, q, cb) -> {
            var preds = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            // 账号表未参与 @TenantId 自动过滤（注册需跨租户供给），此处显式按组织过滤（A3）
            preds.add(cb.equal(root.get("orgId"), OrgContext.getOrDefault()));
            if (filterDept != null) preds.add(cb.equal(root.get("dept").get("id"), filterDept));
            if (roleId != null) preds.add(cb.equal(root.get("role").get("id"), roleId));
            if (accountStatus != null) {
                if (accountStatus.equals("ENABLED")) preds.add(cb.equal(root.get("status"), 1));
                else if (accountStatus.equals("PENDING")) preds.add(pending.isEmpty() ? cb.disjunction() : root.get("id").in(pending));
                else {
                    preds.add(cb.equal(root.get("status"), 0));
                    if (!pending.isEmpty()) preds.add(cb.not(root.get("id").in(pending)));
                }
            }
            if (managementSource != null) {
                var ids = identities.entrySet().stream().filter(e -> managementSource.equals(e.getValue())).map(Map.Entry::getKey).toList();
                preds.add(ids.isEmpty() ? cb.disjunction() : root.get("id").in(ids));
            }
            if (keyword != null && !keyword.isBlank()) {
                String like = "%" + keyword.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                preds.add(cb.or(cb.like(root.get("realName"), like, '\\'),
                                cb.like(root.get("username"), like, '\\'), cb.like(root.get("studentNo"), like, '\\')));
            }
            return cb.and(preds.toArray(new jakarta.persistence.criteria.Predicate[0]));
        }, PageRequest.of(PageBounds.page(page) - 1, PageBounds.size(size), Sort.by(Sort.Direction.DESC, "id")));

        PageResult<Map<String, Object>> r = new PageResult<>();
        r.setRecords(p.getContent().stream().map(u -> toVO(u, identities.getOrDefault(u.getId(), "NONE"), pending.contains(u.getId()))).toList());
        r.setTotal(p.getTotalElements());
        r.setCurrent(p.getNumber() + 1);
        r.setSize(p.getSize());
        return r;
    }

    public Map<String, Object> summary() {
        var users = userRepository.findByOrgIdOrderByIdAsc(OrgContext.getOrDefault());
        var identities = authorization == null ? Map.<Long, String>of() : authorization.accountManagementSources();
        var pending = authorization == null ? java.util.Set.<Long>of() : authorization.pendingAccountIds();
        var result = new HashMap<String, Object>();
        result.put("total", users.size());
        result.put("enabled", users.stream().filter(u -> Integer.valueOf(1).equals(u.getStatus())).count());
        result.put("pendingActivation", pending.size());
        result.put("disabled", users.stream().filter(u -> Integer.valueOf(0).equals(u.getStatus()) && !pending.contains(u.getId())).count());
        result.put("ownerCount", identities.values().stream().filter("OWNER"::equals).count());
        result.put("administratorCount", identities.values().stream().filter("DELEGATED"::equals).count());
        result.put("roles", users.stream().map(User::getRole).filter(java.util.Objects::nonNull).distinct()
                .map(r -> Map.of("id", r.getId(), "name", r.getName())).toList());
        return result;
    }

    private Map<String, Object> toVO(User u, String managementSource, boolean pending) {
        // 用 HashMap 而非 Map.of：Map.of 遇 null value 抛 NPE，teacher/admin 无部门（dept 为 null）
        Map<String, Object> vo = new HashMap<>();
        vo.put("id", u.getId());
        vo.put("username", u.getUsername());
        vo.put("realName", u.getRealName());
        vo.put("studentNo", u.getStudentNo() == null ? "" : u.getStudentNo());
        vo.put("phone", u.getPhone() == null ? "" : u.getPhone());
        vo.put("deptId", u.getDept() == null ? null : u.getDept().getId());
        vo.put("deptName", u.getDept() == null ? null : u.getDept().getName());
        vo.put("roleCode", u.getRole() == null ? null : u.getRole().getCode());
        vo.put("roleId", u.getRole() == null ? null : u.getRole().getId());
        vo.put("roleName", u.getRole() == null ? null : u.getRole().getName());
        vo.put("status", u.getStatus());
        vo.put("pendingActivation", pending);
        vo.put("managementSource", managementSource);
        return vo;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long createUser(UserSaveRequest req, Integer currentLevel) {
        if (req.getPassword() == null || req.getPassword().length() < 8) throw new BizException(400,"初始密码至少需要 8 位");
        if (userRepository.existsByUsername(req.getUsername())) {
            throw new BizException(1003, "用户名已存在");
        }
        // C3：若同名账号已被软删，复活该行（setDeleted(0) + 更新字段）而非插入新行，
        //     规避 sys_user.username 硬唯一键与软删冲突（删除账号后无法重建同名）。
        Role role = assignableRole(req.getRoleId(), currentLevel);
        User deleted = userRepository.lockDeletedByUsername(req.getUsername()).orElse(null);
        if (deleted != null) {
            if (!OrgContext.getOrDefault().equals(deleted.getOrgId())) throw new BizException(409,"用户名已被占用");
            deleted.setPassword(passwordEncoder.encode(
                    req.getPassword()));
            apply(deleted, req, role);
            deleted.setDeleted(0L);
            deleted.setTokenInvalidBefore(com.pams.security.JwtUtil.revocationWatermark(LocalDateTime.now(), deleted.getTokenInvalidBefore()));
            deleted.setUpdatedAt(LocalDateTime.now());
            userRepository.save(deleted);
            return deleted.getId();
        }
        User u = new User();
        u.setUsername(req.getUsername());
        u.setPassword(passwordEncoder.encode(
                req.getPassword()));
        apply(u, req, role);
        u.setDeleted(0L);
        return userRepository.save(u).getId();
    }

    /**
     * 仅测试使用，禁止生产调用：传 currentLevel=null，绕过防提权校验（1007）。
     * 生产代码必须走 {@link #createUser(UserSaveRequest, Integer)} 传真实操作者级别。
     */
    @Deprecated
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long createUser(UserSaveRequest req) {
        return createUser(req, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void updateUser(Long id, UserSaveRequest req, Integer currentLevel) {
        if (authorization != null) authorization.verifyUserMutation(id);
        User u = userRepository.findById(id).orElseThrow(() -> new BizException(1004, "用户不存在"));
        if (!OrgContext.getOrDefault().equals(u.getOrgId())) throw new BizException(404,"用户不存在");
        if (authorization != null && !java.util.Objects.equals(u.getRole().getId(),req.getRoleId())) throw new BizException(409,"更换角色请使用角色变更预览");
        apply(u, req, assignableRole(req.getRoleId(), currentLevel));
        userRepository.save(u);
        if (authorization != null) authorization.invalidatePendingAccountCredentials(id);
    }

    /**
     * 仅测试使用，禁止生产调用：传 currentLevel=null，绕过防提权校验（1007）。
     * 生产代码必须走 {@link #updateUser(Long, UserSaveRequest, Integer)} 传真实操作者级别。
     */
    @Deprecated
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void updateUser(Long id, UserSaveRequest req) {
        updateUser(id, req, null);
    }

    private Role assignableRole(Long roleId, Integer currentLevel) {
        Role role = roleRepository.findById(roleId).orElseThrow(() -> new BizException(1006, "角色不存在"));
        if (!OrgContext.getOrDefault().equals(role.getOrgId())) throw new BizException(404,"角色不存在");
        if (authorization != null) authorization.verifyAssignableRole(role.getId());
        else checkAssignableLevel(role, currentLevel);
        return role;
    }

    private void apply(User u, UserSaveRequest req, Role role) {
        u.setRealName(req.getRealName());
        u.setStudentNo(req.getStudentNo());
        u.setPhone(req.getPhone());
        u.setStatus(req.getStatus() == null ? 1 : req.getStatus());
        if (req.getDeptId() != null) {
            Department d = departmentRepository.findById(req.getDeptId()).orElseThrow(() -> new BizException(1005, "部门不存在"));
            if (!OrgContext.getOrDefault().equals(d.getOrgId())) throw new BizException(404,"部门不存在");
            u.setDept(d);
        } else {
            u.setDept(null);
        }
        u.setRole(role);
        u.setOrgId(OrgContext.getOrDefault());
        u.setUpdatedAt(LocalDateTime.now());
        if (authorization != null) authorization.userChanged(OrgContext.getOrDefault());
    }

    /**
     * 防提权校验：被删用户的角色 level ≥ 当前操作者 level 时拒绝（部长不能删主任/指导老师，
     * 也不能删平级部长）。与 createUser/updateUser 的"不能授予高于自己级别角色"形成闭环，
     * 避免"有建无删不一致"。currentLevel 为 null 时放行（保留旧行为）。
     */
    private void checkDeleteLevel(User target, Integer currentLevel) {
        if (currentLevel == null) return;
        Integer targetLevel = target.getRole() == null || target.getRole().getLevel() == null
                ? 0 : target.getRole().getLevel();
        if (targetLevel >= currentLevel) {
            throw new BizException(1008, "不能删除级别不低于自己的用户");
        }
    }

    /**
     * 防提权校验：重置密码等于账号接管（操作者拿到新密码即可登录目标账号），
     * 目标用户角色 level ≥ 当前操作者 level 时拒绝（部长不能重置主任/指导老师的密码，
     * 也不能重置平级部长）。口径与 {@link #checkDeleteLevel} 一致。
     * currentLevel 为 null 时放行（保留旧行为）。
     */
    private void checkResetPasswordLevel(User target, Integer currentLevel) {
        if (currentLevel == null) return;
        Integer targetLevel = target.getRole() == null || target.getRole().getLevel() == null
                ? 0 : target.getRole().getLevel();
        if (targetLevel >= currentLevel) {
            throw new BizException(1008, "不能重置级别不低于自己的账号密码");
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteUser(Long id, Integer currentLevel) {
        if (authorization != null) authorization.verifyUserMutation(id);
        User u = userRepository.lockById(id).orElseThrow(() -> new BizException(1004, "用户不存在"));
        if (!OrgContext.getOrDefault().equals(u.getOrgId())) throw new BizException(404,"用户不存在");
        if (authorization == null) checkDeleteLevel(u, currentLevel);
        u.setDeleted(u.getId());
        u.setTokenInvalidBefore(com.pams.security.JwtUtil.revocationWatermark(LocalDateTime.now(), u.getTokenInvalidBefore()));
        if (authorization != null) authorization.invalidatePendingAccountCredentials(id);
        if (authorization != null) authorization.userChanged(OrgContext.getOrDefault());
        u.setUpdatedAt(LocalDateTime.now());
        userRepository.save(u);
    }

    /**
     * 仅测试使用，禁止生产调用：传 currentLevel=null，绕过防提权校验（1008）。
     * 生产代码必须走 {@link #deleteUser(Long, Integer)} 传真实操作者级别。
     */
    @Deprecated
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteUser(Long id) {
        deleteUser(id, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void resetPassword(Long id, Integer currentLevel) {
        if (authorization != null) authorization.verifyUserMutation(id);
        if (authorization != null) throw new BizException(409,"固定密码重置已关闭，需接入本人一次性设置凭证流程");
        User u = userRepository.lockById(id).orElseThrow(() -> new BizException(1004, "用户不存在"));
        checkResetPasswordLevel(u, currentLevel);
        u.setPassword(passwordEncoder.encode("123456"));
        // 审计 #3：改密即吊销该用户既有 token（推进失效水位），否则旧 token 仍可调用全部 API
        u.setTokenInvalidBefore(com.pams.security.JwtUtil.revocationWatermark(LocalDateTime.now(), u.getTokenInvalidBefore()));
        u.setUpdatedAt(LocalDateTime.now());
        userRepository.save(u);
    }

    /**
     * 仅测试使用，禁止生产调用：传 currentLevel=null，绕过防提权校验（1008）。
     * 生产代码必须走 {@link #resetPassword(Long, Integer)} 传真实操作者级别。
     */
    @Deprecated
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void resetPassword(Long id) {
        resetPassword(id, null);
    }

    /** 当前用户自行修改密码：校验旧密码 + 新密码长度 */
    @Transactional
    public void changePassword(Long userId, String oldPassword, String newPassword) {
        User u = userRepository.lockById(userId).orElseThrow(() -> new BizException(1004, "用户不存在"));
        if (!passwordEncoder.matches(oldPassword, u.getPassword())) {
            throw new BizException(1009, "旧密码不正确");
        }
        if (newPassword == null || newPassword.length() < 6) {
            throw new BizException(1010, "新密码长度不能少于 6 位");
        }
        u.setPassword(passwordEncoder.encode(newPassword));
        // 审计 #3：改密即吊销该用户既有 token（含改密者当前 token，需重新登录）
        u.setTokenInvalidBefore(com.pams.security.JwtUtil.revocationWatermark(LocalDateTime.now(), u.getTokenInvalidBefore()));
        u.setUpdatedAt(LocalDateTime.now());
        userRepository.save(u);
    }
}

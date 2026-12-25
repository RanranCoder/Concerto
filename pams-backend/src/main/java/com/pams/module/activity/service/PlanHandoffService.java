package com.pams.module.activity.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.common.BizException;
import com.pams.common.OrgContext;
import com.pams.entity.User;
import com.pams.module.activity.entity.Activity;
import com.pams.module.activity.entity.ActivityPlan;
import com.pams.module.activity.repository.ActivityPlanRepository;
import com.pams.module.activity.repository.ActivityRepository;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.org.repository.OrganizationRepository;
import com.pams.module.permission.service.TenantAuthorizationService;
import com.pams.repository.UserRepository;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@Service
public class PlanHandoffService {
    private static final Set<String> REQUIRED_PERMISSIONS =
            Set.of("activity:view", "plan:view", "plan:edit", "plan:submit");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ActivityRepository activities;
    private final ActivityPlanRepository plans;
    private final OrganizationRepository organizations;
    private final UserRepository users;
    private final TenantAuthorizationService authorization;
    private final PlanAccessService access;
    private final JdbcTemplate jdbc;

    public PlanHandoffService(ActivityRepository activities, ActivityPlanRepository plans,
                              OrganizationRepository organizations, UserRepository users,
                              TenantAuthorizationService authorization, PlanAccessService access, JdbcTemplate jdbc) {
        this.activities = activities;
        this.plans = plans;
        this.organizations = organizations;
        this.users = users;
        this.authorization = authorization;
        this.access = access;
        this.jdbc = jdbc;
    }

    public record Recipient(Long id, String name, String department) {}
    public record Options(Long planId, Long revision, String currentManager, List<Recipient> recipients) {}
    public record Request(@NotNull @Positive Long expectedPlanId,
                          @NotNull @PositiveOrZero Long expectedRevision,
                          @NotNull @Positive Long recipientId) {}

    @Transactional(readOnly = true)
    public Options options(Long activityId, ToolContext actor) {
        long org = actorOrg(actor);
        requireManager(actor, org);
        activities.findById(activityId).filter(activity -> Objects.equals(activity.getOrgId(), org))
                .orElseThrow(() -> new BizException(2001, "活动不存在"));
        var current = plans.findTopByActivityIdOrderByVersionDesc(activityId)
                .orElseThrow(() -> new BizException(2004, "策划书不存在"));
        Long manager = access.owner(current);
        String managerName = manager == null ? null : users.findById(manager)
                .filter(user -> Objects.equals(user.getOrgId(), org)).map(PlanHandoffService::name).orElse(null);
        var candidates = users.findByOrgIdOrderByIdAsc(org).stream()
                .filter(user -> eligible(user, org, current, manager))
                .map(user -> new Recipient(user.getId(), name(user), user.getDept() == null ? "" : user.getDept().getName()))
                .toList();
        return new Options(current.getId(), current.getRevision(), managerName, candidates);
    }

    @Transactional
    public void transfer(Long activityId, Request request, ToolContext actor) {
        long org = actorOrg(actor);
        organizations.findForUpdate(org).orElseThrow(() -> new BizException(403, "组织不可用"));
        requireManager(actor, org);
        transferAuthorized(activityId,request,actor,org,null);
    }

    // Called under the organization lock after checking the initiating manager and the accepting user.
    void transferAuthorized(Long activityId, Request request, ToolContext actor, long org, Long expectedOwner) {
        // The activity lock also serializes edits, version creation, submissions and review decisions.
        var activity = activities.lockById(activityId).filter(row -> row.getCancelledAt()==null && row.getStatus()!=com.pams.module.activity.entity.ActivityStatus.ARCHIVED && Objects.equals(row.getOrgId(), org))
                .orElseThrow(() -> new BizException(2001, "活动不存在"));
        var chain = plans.findByActivityIdOrderByVersionDesc(activityId);
        if (chain.isEmpty()) throw new BizException(2004, "策划书不存在");
        var current = chain.getFirst();
        if (!Objects.equals(current.getId(), request.expectedPlanId())
                || !Objects.equals(current.getRevision(), request.expectedRevision())) {
            throw new BizException(409, "策划书或负责人已变化，请重新打开交接");
        }
        Long oldManager = access.owner(current);
        if (expectedOwner!=null && !expectedOwner.equals(oldManager)) throw new BizException(409,"负责人已变化");
        var recipient = users.findById(request.recipientId())
                .filter(user -> eligible(user, org, current, oldManager))
                .orElseThrow(() -> new BizException(403, "请选择本组织具备策划权限的有效接收人"));
        for (var plan : chain) {
            // Freeze any legacy inferred author before a new manager can submit this version.
            if (plan.getOwnerId() == null && plan.getManagingOwnerId() == null) plan.setOwnerId(access.author(plan));
            plan.setManagingOwnerId(recipient.getId());
        }
        audit(activity, current, oldManager, recipient.getId(), chain.size(), actor);
    }

    private long actorOrg(ToolContext actor) {
        if (actor == null || actor.getLoginUser() == null || !actor.hasPermission("org:manage")
                || OrgContext.get() == null || !Objects.equals(OrgContext.get(), actor.getLoginUser().getOrgId())) {
            throw new BizException(403, "需要本组织的组织管理权限");
        }
        return OrgContext.get();
    }

    private void requireManager(ToolContext actor, long org) {
        if (!authorization.capabilities(actor.getUserId()).contains("org:manage")
                || !Objects.equals(((Number) authorization.identity(actor.getUserId()).get("org_id")).longValue(), org)) {
            throw new BizException(403, "需要本组织的组织管理权限");
        }
    }

    private boolean eligible(User user, long org, ActivityPlan current, Long manager) {
        return Objects.equals(user.getOrgId(), org) && Integer.valueOf(1).equals(user.getStatus())
                && !Objects.equals(user.getId(), manager)
                && (current.getStatus() != ActivityPlan.PlanStatus.PENDING
                    || current.getReviewers().stream().noneMatch(reviewer -> Objects.equals(reviewer.getUserId(), user.getId())))
                && authorization.valid(user.getId())
                && authorization.business(user.getId()).containsAll(REQUIRED_PERMISSIONS);
    }

    private void audit(Activity activity, ActivityPlan current, Long oldManager, Long recipient, int versions, ToolContext actor) {
        var detail = new LinkedHashMap<String, Object>();
        detail.put("previousManagerId", oldManager);
        detail.put("newManagerId", recipient);
        detail.put("planId", current.getId());
        detail.put("versionCount", versions);
        try {
            jdbc.update("""
                    INSERT INTO org_audit_log(org_id,actor_id,actor_name,action,target_id,target_type,target_name,detail_json,created_at)
                    VALUES (?,?,?,'PLAN_HANDOFF',?,'ACTIVITY',?,?,CURRENT_TIMESTAMP)
                    """, activity.getOrgId(), actor.getUserId(), actor.getLoginUser().getRealName(),
                    activity.getId(), activity.getName(), JSON.writeValueAsString(detail));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize plan handoff audit", ex);
        }
    }

    private static String name(User user) {
        return Objects.toString(user.getRealName(), user.getUsername());
    }
}

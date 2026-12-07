package com.pams.module.activity.controller;

import com.pams.common.BizException;
import com.pams.common.Result;
import com.pams.module.activity.dto.PlanRequest;
import com.pams.module.activity.dto.PlanSubmitRequest;
import com.pams.module.activity.service.PlanAccessService;
import com.pams.module.activity.service.PlanHandoffService;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.activity.dto.PlanReviewRequest;
import com.pams.module.activity.entity.ActivityPlan;
import com.pams.module.activity.service.PlanService;
import com.pams.security.LoginUser;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/plans")
public class PlanController {
    private final PlanService service;

    private final PlanAccessService access;
    private final PlanHandoffService handoff;
    public PlanController(PlanService service, PlanAccessService access, PlanHandoffService handoff) {
        this.service = service;
        this.access = access;
        this.handoff = handoff;
    }
    @GetMapping("/reviewers")
    @PreAuthorize("hasAuthority('plan:submit')")
    public Result<?> reviewers() { return Result.ok(access.candidates(ToolContext.current(null,null))); }
    @GetMapping("/workspace")
    public Result<?> workspace(@RequestParam Long activityId) { return Result.ok(service.workspace(activityId)); }

    @GetMapping("/ownership")
    @PreAuthorize("hasAuthority('org:manage')")
    public Result<PlanHandoffService.Options> handoffOptions(@RequestParam Long activityId) {
        return Result.ok(handoff.options(activityId, ToolContext.current(null, null)));
    }

    @PutMapping("/ownership")
    @PreAuthorize("hasAuthority('org:manage')")
    public Result<Void> handoff(@RequestParam Long activityId, @Valid @RequestBody PlanHandoffService.Request request) {
        handoff.transfer(activityId, request, ToolContext.current(null, null));
        return Result.ok();
    }
    @PostMapping("/{id}/revision")
    @PreAuthorize("hasAuthority('plan:edit')")
    public Result<ActivityPlan> revision(@PathVariable Long id) { return Result.ok(service.revise(id)); }


    @GetMapping
    public Result<ActivityPlan> latest(@RequestParam Long activityId) {
        return Result.ok(service.latest(activityId));
    }

    @GetMapping("/{id}")
    public Result<ActivityPlan> detail(@PathVariable Long id) {
        return Result.ok(service.getEntity(id));
    }

    @GetMapping("/{id}/document")
    public org.springframework.http.ResponseEntity<org.springframework.core.io.Resource> document(@PathVariable Long id) {
        return org.springframework.http.ResponseEntity.ok()
            .contentType(org.springframework.http.MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
            .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=plan.docx")
            .body(service.document(id));
    }

    @PreAuthorize("hasAuthority('plan:edit')")
    @PostMapping
    public Result<ActivityPlan> create(@Valid @RequestBody PlanRequest req) {
        return Result.ok(service.create(req));
    }

    @PreAuthorize("hasAuthority('plan:edit')")
    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody PlanRequest req,
                               @AuthenticationPrincipal LoginUser current) {
        service.update(id, req, current == null ? null : current.getId());
        return Result.ok();
    }

    @PreAuthorize("hasAuthority('plan:submit')")
    @PutMapping("/{id}/submit")
    public Result<Void> submit(@PathVariable Long id, @Valid @RequestBody PlanSubmitRequest req,
                               @AuthenticationPrincipal LoginUser user) {
        service.submit(id, user.getId(),req.getReviewerIds());
        return Result.ok();
    }

    @PreAuthorize("hasAuthority('plan:review')")
    @PutMapping("/{id}/review")
    public Result<Void> review(@PathVariable Long id, @Valid @RequestBody PlanReviewRequest req,
                               @AuthenticationPrincipal LoginUser current) {
        // B5 fix (PlanController): reviewerId 不允许 null — 当前用户必须存在
        if (current == null) {
            throw new BizException(401, "未登录，无法审核");
        }
        // approved 已由 @NotNull 保证非 null
        service.review(id, req.getApproved(), req.getComment(), current.getId());
        return Result.ok();
    }
}

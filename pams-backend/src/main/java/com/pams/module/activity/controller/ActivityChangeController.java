package com.pams.module.activity.controller;

import com.pams.common.Result;
import com.pams.module.activity.service.ActivityChangeService;
import com.pams.module.activity.service.ActivityClosureService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/activities/{id}")
@RequiredArgsConstructor
public class ActivityChangeController {
    private final ActivityChangeService changes;
    private final ActivityClosureService closure;

    @PreAuthorize("hasAuthority('activity:transition') and hasAuthority('plan:view')")
    @PutMapping("/execution-plan")
    public Result<Void> bind(@PathVariable Long id,@RequestBody ActivityChangeService.Binding req) {
        changes.bind(id,req);
        return Result.ok();
    }

    @PreAuthorize("hasAuthority('activity:transition') and hasAuthority('activity:edit')")
    @PostMapping("/change-preview")
    public Result<?> preview(@PathVariable Long id,@RequestBody ActivityChangeService.Change req) {
        return Result.ok(changes.preview(id,req));
    }

    @PreAuthorize("hasAuthority('activity:transition') and hasAuthority('activity:edit')")
    @PostMapping("/changes")
    public Result<Void> change(@PathVariable Long id,@RequestBody ActivityChangeService.Change req) {
        changes.change(id,req);
        return Result.ok();
    }

    @PreAuthorize("hasAuthority('activity:transition') and hasAuthority('activity:view')")
    @PutMapping("/closure-items/{itemId}")
    public Result<Void> decide(@PathVariable Long id,@PathVariable Long itemId,@RequestBody ActivityClosureService.Decision req) {
        closure.decide(id,itemId,req);
        return Result.ok();
    }
}

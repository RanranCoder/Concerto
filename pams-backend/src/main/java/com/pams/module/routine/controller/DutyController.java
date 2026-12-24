package com.pams.module.routine.controller;

import com.pams.common.Result;
import com.pams.module.routine.service.DutyService;
import com.pams.module.routine.service.DutyService.Command;
import com.pams.security.LoginUser;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class DutyController {
    private final DutyService service;

    private boolean has(Authentication auth,String code) {
        return auth.getAuthorities().stream().anyMatch(p->code.equals(p.getAuthority()));
    }

    @GetMapping("/schedule-change-requests")
    @PreAuthorize("hasAnyAuthority('schedule:self:view','schedule:publish')")
    public Result<List<Map<String,Object>>> changes(@AuthenticationPrincipal LoginUser user,Authentication auth) {
        return Result.ok(service.changes(user.getId(),has(auth,"schedule:publish")));
    }

    @PostMapping("/schedules/{id}/change-requests")
    @PreAuthorize("hasAuthority('schedule:self:view')")
    public Result<Long> request(@PathVariable long id,@RequestBody Command command,@AuthenticationPrincipal LoginUser user) {
        return Result.ok(service.request(id,command,user));
    }

    @PostMapping("/schedule-change-requests/{id}/decisions")
    @PreAuthorize("hasAnyAuthority('schedule:self:view','schedule:publish')")
    public Result<Long> decide(@PathVariable long id,@RequestBody Command command,@AuthenticationPrincipal LoginUser user,
                               Authentication auth) {
        return Result.ok(service.decide(id,command,user,has(auth,"schedule:publish")));
    }

    @GetMapping("/attendance-appeals")
    @PreAuthorize("hasAnyAuthority('attendance:self:view','attendance:manage')")
    public Result<List<Map<String,Object>>> appeals(@AuthenticationPrincipal LoginUser user,Authentication auth) {
        return Result.ok(service.appeals(user.getId(),has(auth,"attendance:manage")));
    }

    @PostMapping("/attendances/{id}/appeals")
    @PreAuthorize("hasAuthority('attendance:self:view')")
    public Result<Long> appeal(@PathVariable long id,@RequestBody Command command,@AuthenticationPrincipal LoginUser user) {
        return Result.ok(service.appeal(id,command,user));
    }

    @PostMapping("/attendance-appeals/{id}/resolve")
    @PreAuthorize("hasAuthority('attendance:manage')")
    public Result<Long> resolve(@PathVariable long id,@RequestBody Command command,@AuthenticationPrincipal LoginUser user) {
        return Result.ok(service.resolve(id,command,user));
    }
}

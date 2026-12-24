package com.pams.module.activity.controller;

import com.pams.common.BizException;
import com.pams.common.Result;
import com.pams.module.activity.dto.AgendaRequest;
import com.pams.module.activity.entity.ActivityAgenda;
import com.pams.module.activity.repository.ActivityAgendaRepository;
import com.pams.module.activity.service.ActivityService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/agendas")
public class AgendaController {
    private final ActivityAgendaRepository repository;
    private final ActivityService activities;

    public AgendaController(ActivityAgendaRepository repository, ActivityService activities) {
        this.repository = repository;
        this.activities = activities;
    }

    @GetMapping
    public Result<List<ActivityAgenda>> list(@RequestParam Long activityId) {
        return Result.ok(repository.findByActivityIdOrderByStepNoAsc(activityId));
    }

    /** 议程的增删改限干部（activity:edit），登录即可查询 */
    @PreAuthorize("hasAuthority('agenda:manage')")
    @PostMapping
    @Transactional
    public Result<ActivityAgenda> create(@Valid @RequestBody AgendaRequest req) {
        var activity = activities.lockForChildWrite(req.getActivityId());
        ActivityAgenda a = new ActivityAgenda();
        a.setActivityId(activity.getId());
        a.setOrgId(activity.getOrgId());
        a.setStepNo(req.getStepNo());
        a.setTitle(req.getTitle());
        a.setRemark(req.getRemark());
        a.setCreatedAt(LocalDateTime.now());
        return Result.ok(repository.save(a));
    }

    @PreAuthorize("hasAuthority('agenda:manage')")
    @Transactional
    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody AgendaRequest req) {
        ActivityAgenda a = repository.findById(id)
                .orElseThrow(() -> new BizException(2101, "议程不存在"));
        activities.lockForChildWrite(a.getActivityId());
        a.setStepNo(req.getStepNo());
        a.setTitle(req.getTitle());
        a.setRemark(req.getRemark());
        repository.save(a);
        return Result.ok();
    }

    @PreAuthorize("hasAuthority('agenda:manage')")
    @Transactional
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        var agenda=repository.findById(id).orElseThrow(() -> new BizException(2101, "议程不存在"));
        activities.lockForChildWrite(agenda.getActivityId());
        repository.deleteById(id);
        return Result.ok();
    }
}

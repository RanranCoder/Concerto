package com.pams.module.archive.controller;

import com.pams.common.BizException;
import com.pams.common.PageResult;
import com.pams.common.Result;
import com.pams.module.archive.dto.CreditRequest;
import com.pams.module.archive.entity.CreditRecord;
import com.pams.module.archive.service.CreditService;
import com.pams.security.LoginUser;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/credits")
public class CreditController {
    private final CreditService service;
    public CreditController(CreditService service) { this.service = service; }

    @GetMapping
    public Result<PageResult<Map<String, Object>>> page(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) Long activityId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        var ctx=com.pams.module.agent.core.ToolContext.current(null,null);
        if (!ctx.hasPermission("quality:view")) {
            userId=ctx.getUserId();
            if (userId==null) throw new BizException(403,"请先登录");
        }
        return Result.ok(service.page(keyword, userId, activityId, page, size));
    }

    @PreAuthorize("hasAuthority('quality:view')")
    @GetMapping("/summary")
    public Result<Map<String,Object>> summary(@RequestParam(required=false) String keyword) {
        return Result.ok(service.summary(keyword));
    }

    @PreAuthorize("hasAuthority('quality:add') or hasAuthority('quality:activity_add')")
    @GetMapping("/sources")
    public Result<List<Map<String,Object>>> sources() {
        return Result.ok(service.sources());
    }

    /** 手动加分，需 quality:add 权限码；查询接口保持登录可见 */
    @PreAuthorize("hasAuthority('quality:add')")
    @PostMapping
    public Result<CreditRecord> create(@Valid @RequestBody CreditRequest req,
                                       @AuthenticationPrincipal LoginUser current) {
        return Result.ok(service.create(current == null ? null : current.getId(), req));
    }

    @PreAuthorize("hasAuthority('quality:reverse')")
    @RequestMapping(value={"/{id}","/batch/{id}"},method={RequestMethod.PUT,RequestMethod.DELETE})
    public Result<Void> legacy(@PathVariable String id) {
        throw new BizException(409,"已入账明细请通过批次冲正并填写原因");
    }

    @PreAuthorize("hasAuthority('quality:activity_add')")
    @PostMapping("/activity-batch/preview")
    public Result<CreditService.Preview> preview(@RequestBody CreditService.Batch request) {
        return Result.ok(service.preview(request));
    }

    @PreAuthorize("hasAuthority('quality:activity_add')")
    @PostMapping("/activity-batch")
    public Result<CreditService.Receipt> confirm(@RequestBody CreditService.Batch request,@AuthenticationPrincipal LoginUser actor) {
        return Result.ok(service.confirm(request,actor.getId()));
    }

    @PreAuthorize("hasAuthority('quality:view')")
    @GetMapping("/batches/{id}")
    public Result<List<Map<String,Object>>> details(@PathVariable String id) {
        return Result.ok(service.details(id));
    }

    @PreAuthorize("hasAuthority('quality:reverse')")
    @PostMapping("/batches/{id}/reversals")
    public Result<Integer> reverse(@PathVariable String id,@RequestBody CreditService.Reversal request,@AuthenticationPrincipal LoginUser actor) {
        return Result.ok(service.reverse(id,request,actor.getId()));
    }
}

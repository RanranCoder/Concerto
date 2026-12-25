package com.pams.module.activity.controller;

import com.pams.common.Result;
import com.pams.module.activity.service.HandoverService;
import com.pams.module.agent.core.ToolContext;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/handovers")
public class HandoverController {
    private final HandoverService service;
    public HandoverController(HandoverService service){this.service=service;}
    private ToolContext actor(){return ToolContext.current(null,null);}

    @GetMapping public Result<?> list(){return Result.ok(service.list(actor().getUserId()));}
    @PostMapping("/preview") public Result<?> preview(@Valid @RequestBody HandoverService.Request input){
        return Result.ok(service.preview(input,actor().getUserId()));
    }
    @PostMapping public Result<?> create(@Valid @RequestBody HandoverService.Request input){
        return Result.ok(service.create(input,actor().getUserId()));
    }
    @PostMapping("/{id}/items/{itemId}/decisions")
    public Result<Void> decide(@PathVariable long id,@PathVariable long itemId,@Valid @RequestBody HandoverService.Decision input){
        service.decide(id,itemId,input,actor());
        return Result.ok();
    }
}

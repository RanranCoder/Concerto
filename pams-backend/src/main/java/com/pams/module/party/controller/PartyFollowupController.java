package com.pams.module.party.controller;

import com.pams.common.*;
import com.pams.module.party.service.PartyRecordService;
import com.pams.security.LoginUser;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/party/followups/{type}/{id}")
@PreAuthorize("isAuthenticated()")
public class PartyFollowupController {
    private final PartyRecordService records;
    public PartyFollowupController(PartyRecordService records) { this.records=records; }

    @GetMapping
    public Result<List<Map<String,Object>>> detail(@PathVariable String type,@PathVariable long id,
                                                   @AuthenticationPrincipal LoginUser user) {
        return Result.ok(records.progress(type,id,user));
    }

    @PostMapping
    public Result<Void> act(@PathVariable String type,@PathVariable long id,@RequestBody PartyRecordService.FollowupAction action,
                            @AuthenticationPrincipal LoginUser user) {
        records.act(type,id,action,user);
        return Result.ok();
    }
}

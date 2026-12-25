package com.pams.module.archive.controller;

import com.pams.common.*;
import com.pams.security.LoginUser;
import jakarta.validation.Valid;
import com.pams.module.archive.service.ExternalReceiptService;
import com.pams.module.archive.service.ExternalReceiptService.Import;
import com.pams.module.archive.service.ExternalReceiptService.Summary;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/external-receipts")
@PreAuthorize("hasAuthority('quality:view') and hasAuthority('quality:activity_add')")
public class ExternalReceiptController {
    private final ExternalReceiptService service;
    public ExternalReceiptController(ExternalReceiptService service) { this.service=service; }

    @PostMapping("/preview")
    @Transactional(readOnly=true)
    public Result<Summary> preview(@Valid @RequestBody Import input,@AuthenticationPrincipal LoginUser user) {
        return Result.ok(service.process(input,user,false));
    }

    @PostMapping("/confirm")
    @Transactional
    public Result<Summary> confirm(@Valid @RequestBody Import input,@AuthenticationPrincipal LoginUser user) {
        return Result.ok(service.process(input,user,true));
    }
}

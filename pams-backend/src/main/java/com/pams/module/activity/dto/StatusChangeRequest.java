package com.pams.module.activity.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class StatusChangeRequest {
    @NotBlank(message = "目标状态不能为空")
    private String status;
    private Long expectedRevision;
    @jakarta.validation.constraints.Size(max=64)
    private String operationId;
}

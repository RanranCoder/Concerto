package com.pams.module.schedule.dto;

import lombok.Data;

@Data
public class NoClassScheduleCellVO {
    private String name;
    private Long accountId;
    private String matchStatus;
    private String freeWeeks;
}

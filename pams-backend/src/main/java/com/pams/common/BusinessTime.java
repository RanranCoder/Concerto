package com.pams.common;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** Wall-clock dates and times shared by attendance, deadlines and notifications. */
public final class BusinessTime {
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private BusinessTime() {}

    public static LocalDateTime now() {
        return LocalDateTime.now(ZONE);
    }

    public static LocalDate today() {
        return LocalDate.now(ZONE);
    }
}

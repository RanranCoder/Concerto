package com.pams.common;

import com.pams.module.routine.entity.Schedule;
import com.pams.module.routine.service.AttendanceWindow;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessTimeTest {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Test
    void deadlinesUseTheShanghaiCalendarInTheRunningJvm() {
        Instant before = Instant.now();
        var now = BusinessTime.now();
        var today = BusinessTime.today();
        Instant after = Instant.now();
        assertThat(now).isBetween(LocalDateTime.ofInstant(before, SHANGHAI), LocalDateTime.ofInstant(after, SHANGHAI));
        assertThat(today).isBetween(LocalDate.ofInstant(before, SHANGHAI), LocalDate.ofInstant(after, SHANGHAI));
        assertThat(AttendanceWindow.now()).isBetween(LocalDateTime.ofInstant(before, SHANGHAI).withNano(0),
                LocalDateTime.ofInstant(Instant.now(), SHANGHAI).withNano(0));
    }

    @Test
    void midnightCheckInUsesShanghaiWallTime() {
        var shift = new Schedule();
        shift.setStatus(Schedule.STATUS_PUBLISHED);
        shift.setScheduleDate(LocalDate.of(2026, 12, 8));
        shift.setStartTime(LocalTime.MIDNIGHT);
        shift.setEndTime(LocalTime.of(1, 0));
        var start=shift.getScheduleDate().atStartOfDay();
        assertThat(AttendanceWindow.status(shift,start.minusMinutes(30))).isEqualTo("NORMAL");
        assertThat(AttendanceWindow.status(shift,start)).isEqualTo("NORMAL");
        assertThat(AttendanceWindow.status(shift,start.plusSeconds(1))).isEqualTo("LATE");
        assertThat(AttendanceWindow.isOpen(shift, LocalDateTime.ofInstant(Instant.parse("2026-12-07T15:29:59Z"), SHANGHAI))).isFalse();
        assertThat(AttendanceWindow.isOpen(shift, LocalDateTime.ofInstant(Instant.parse("2026-12-07T15:30:00Z"), SHANGHAI))).isTrue();
        assertThat(AttendanceWindow.isOpen(shift, LocalDateTime.ofInstant(Instant.parse("2026-12-07T17:00:00Z"), SHANGHAI))).isFalse();
    }
}

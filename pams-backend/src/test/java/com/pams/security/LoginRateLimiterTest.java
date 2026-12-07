package com.pams.security;

import com.pams.common.BizException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginRateLimiterTest {
    @Test
    void onlyThePairIsBlockedAndTheWindowExpires() {
        var clock = new TestClock();
        var limiter = new LoginRateLimiter(clock);
        for (int i = 0; i < 5; i++) {
            failsWith(1001, () -> limiter.authenticate("192.0.2.10", "id:42", Optional::empty));
        }
        failsWith(1003, () -> limiter.authenticate("192.0.2.10", "id:42",
                () -> { throw new AssertionError("Blocked pair must skip password verification"); }));
        assertThat(limiter.authenticate("192.0.2.11", "id:42", () -> Optional.of("same account"))).isEqualTo("same account");
        assertThat(limiter.authenticate("192.0.2.10", "id:43", () -> Optional.of("same network"))).isEqualTo("same network");

        clock.now = clock.now.plus(Duration.ofMinutes(5));
        assertThat(limiter.authenticate("192.0.2.10", "id:42", () -> Optional.of("recovered"))).isEqualTo("recovered");
    }

    @Test
    void aggregateAdmissionLimitsManyAccountsWithoutBlockingAnotherSource() {
        var clock = new TestClock();
        var limiter = new LoginRateLimiter(clock);
        for (int i = 0; i < 120; i++) {
            String account = "id:" + i;
            limiter.admit("192.0.2.10");
            assertThat(limiter.authenticate("192.0.2.10", account, () -> Optional.of("ok"))).isEqualTo("ok");
        }
        failsWith(429, () -> limiter.admit("192.0.2.10"));
        limiter.admit("192.0.2.11");
        clock.now = clock.now.plus(Duration.ofMinutes(1));
        limiter.admit("192.0.2.10");
    }

    private static void failsWith(int code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                error -> assertThat(error.getCode()).isEqualTo(code));
    }

    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}

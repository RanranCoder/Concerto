package com.pams.security;

import com.pams.common.BizException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SigninRateLimiterTest {
    @Test
    void ordinaryVisitorsCanShareAnExitAndSpoofedHeadersCannotResetItsQuota() {
        var limiter = new SigninRateLimiter();
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("192.0.2.10");
        for (int i = 0; i < 120; i++) {
            request.removeHeader("X-Forwarded-For");
            request.addHeader("X-Forwarded-For", "192.0.2." + (i + 20));
            limiter.source(request);
            limiter.identity(10L, "guest:" + i);
        }
        assertRateLimited(() -> limiter.source(request));
        request.setRemoteAddr("192.0.2.11");
        limiter.source(request);
    }

    @Test
    void identityAndCodeHaveIndependentCounters() {
        var limiter = new SigninRateLimiter();
        for (int i = 0; i < 12; i++) limiter.identity(1, "account:3");
        assertRateLimited(() -> limiter.identity(1, "account:3"));
        limiter.identity(2, "account:3");
        limiter.identity(1, "account:4");
        for (int i = 0; i < 600; i++) limiter.code("fixture");
        assertRateLimited(() -> limiter.code("fixture"));
        limiter.code("other-fixture");
    }

    private static void assertRateLimited(Runnable task) {
        assertThatThrownBy(task::run).isInstanceOfSatisfying(BizException.class,
                error -> assertThat(error.getCode()).isEqualTo(429));
    }
}

package com.pams.module.org.service;

import com.pams.common.BizException;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.pams.security.RateWindow;
import com.pams.security.RedisRateLimits;
import com.pams.security.RedisRateLimits.Admission;
import com.pams.security.RedisRateLimits.RegistrationAction;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 按来源限制成功创建的组织数，同时限制短时请求次数。
 * 校验失败和事务回滚不占用小时额度，被拒绝的请求也不延长等待窗口。
 */
@Component
public class OrgRegisterRateLimiter {

    private static final int MAX_PER_WINDOW = 5;
    private static final long WINDOW_MILLIS = 60 * 60 * 1000L; // 1 小时
    private static final int MAX_ATTEMPTS_PER_MINUTE = 20;
    private static final long ATTEMPT_WINDOW_MILLIS = 60 * 1000L;

    private final Cache<String, Window> windows = Caffeine.newBuilder()
            .maximumSize(10_000).expireAfterAccess(Duration.ofMillis(WINDOW_MILLIS)).build();
    private final Object[] locks = new Object[256];
    private final Clock clock;
    @Autowired(required = false)
    private RedisRateLimits redis;

    public OrgRegisterRateLimiter() {
        this(Clock.systemUTC());
    }

    OrgRegisterRateLimiter(Clock clock) {
        this.clock = clock;
        Arrays.setAll(locks, ignored -> new Object());
    }

    /** 同来源的检查和创建串行执行，避免并发请求穿透成功次数上限。 */
    public <T> T register(String key, Supplier<T> createOrganization) {
        String k = (key == null || key.isBlank()) ? "unknown" : key;
        synchronized (locks[Math.floorMod(k.hashCode(), locks.length)]) {
            Window w = windows.get(k, ignored -> new Window());
            long now = clock.millis();
            String reservation = redis == null ? "" : UUID.randomUUID().toString();
            var result = redis(k, RegistrationAction.RESERVE, reservation, w, now);
            if (result == null) {
                checkLocal(w, now);
                w.attempts = w.attempts.add(now, ATTEMPT_WINDOW_MILLIS);
            } else {
                w.successes = result.successes();
                w.attempts = result.attempts();
                ensureAllowed(result.admission(), w, now);
            }
            boolean committed = false;
            try {
                // The transaction proxy commits before returning the created organization.
                T created = createOrganization.get();
                committed = true;
                w.successes = w.successes.add(clock.millis(), WINDOW_MILLIS);
                return created;
            } finally {
                if (result != null) {
                    finish(k, reservation, w, committed);
                }
            }
        }
    }

    private void checkLocal(Window window, long now) {
        if (window.successes.live(now).count() >= MAX_PER_WINDOW) {
            ensureAllowed(Admission.HOURLY_LIMIT, window, now);
        }
        if (window.attempts.live(now).count() >= MAX_ATTEMPTS_PER_MINUTE) {
            ensureAllowed(Admission.MINUTE_LIMIT, window, now);
        }
    }

    private void ensureAllowed(Admission admission, Window window, long now) {
        switch (admission) {
            case ALLOWED -> { }
            case HOURLY_LIMIT -> {
                long minutes = Math.max(1, (window.successes.remaining(now) + 59_999) / 60_000);
                throw new BizException(2015, "当前来源创建组织次数已达上限，请 " + minutes + " 分钟后重试");
            }
            case MINUTE_LIMIT -> {
                long seconds = Math.max(1, (window.attempts.remaining(now) + 999) / 1000);
                throw new BizException(2015, "注册请求过于频繁，请 " + seconds + " 秒后重试");
            }
            case IN_FLIGHT -> throw new BizException(2015, "当前来源有组织正在创建，请稍后重试");
        }
    }

    private void finish(String key, String reservation, Window window, boolean committed) {
        long now = clock.millis();
        var result = redis(key, committed ? RegistrationAction.COMMIT : RegistrationAction.CANCEL,
                reservation, window, now);
        if (result != null) {
            window.successes = keepLocalWindow(window.successes.live(now), result.successes(), MAX_PER_WINDOW);
            window.attempts = keepLocalWindow(window.attempts.live(now), result.attempts(), MAX_ATTEMPTS_PER_MINUTE);
        }
    }

    private RateWindow keepLocalWindow(RateWindow local, RateWindow shared, int limit) {
        if (local.count() > shared.count() || (local.count() >= limit && local.expiresAt() > shared.expiresAt())) {
            return local;
        }
        return shared;
    }

    private RedisRateLimits.RegistrationResult redis(String key, RegistrationAction action,
            String reservation, Window window, long now) {
        if (redis == null) return null;
        return redis.registration(key, action, reservation, window.successes.live(now), window.attempts.live(now),
                now, MAX_PER_WINDOW, WINDOW_MILLIS, MAX_ATTEMPTS_PER_MINUTE, ATTEMPT_WINDOW_MILLIS);
    }

    private static class Window {
        private RateWindow successes = RateWindow.EMPTY;
        private RateWindow attempts = RateWindow.EMPTY;
    }
}

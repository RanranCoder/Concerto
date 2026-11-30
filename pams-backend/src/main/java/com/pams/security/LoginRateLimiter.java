package com.pams.security;

import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.pams.common.BizException;

import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 登录失败限流：同一用户名连续失败 N 次后锁定 T 分钟，防止无限速暴力破解。
 * Redis 共享失败窗口，Caffeine 保留最近观察到的窗口与离线计数。
 */
@Component
public class LoginRateLimiter {
    private static final int MAX_FAILURES = 5;
    private static final long LOCK_MILLIS = 5 * 60 * 1000L; // 5 分钟

    private final Cache<String, FailureState> failures = Caffeine.newBuilder()
            .maximumSize(10_000).expireAfterWrite(Duration.ofMillis(LOCK_MILLIS)).build();
    private final Object[] locks = new Object[256];
    @Autowired(required = false)
    private RedisRateLimits redis;

    public LoginRateLimiter() {
        Arrays.setAll(locks, ignored -> new Object());
    }

    public <T> T authenticate(String username, Supplier<Optional<T>> verify) {
        String key = username.toLowerCase(Locale.ROOT);
        synchronized (locks[Math.floorMod(key.hashCode(), locks.length)]) {
            long now = System.currentTimeMillis();
            FailureState local = failures.getIfPresent(key);
            if (local == null || local.window().remaining(now) == 0) local = FailureState.EMPTY;
            var checked = redis(key, RedisRateLimits.LoginAction.CHECK, local, now);
            if (local.window().count() >= MAX_FAILURES) throw locked();
            if (checked != null) {
                local = new FailureState(checked.failures(), false);
                if (local.window().count() > 0) failures.put(key, local);
                else failures.invalidate(key);
                if (checked.locked()) throw locked();
            }

            Optional<T> verified = verify.get();
            now = System.currentTimeMillis();
            var outcome = redis(key, verified.isPresent() ? RedisRateLimits.LoginAction.SUCCESS
                    : RedisRateLimits.LoginAction.FAILURE, local, now);
            if (outcome != null && outcome.locked()) {
                failures.put(key, new FailureState(outcome.failures(), false));
                throw locked();
            }
            if (verified.isPresent()) {
                failures.invalidate(key);
                return verified.get();
            }
            failures.put(key, outcome == null ? new FailureState(local.window().add(now, LOCK_MILLIS), true)
                    : new FailureState(outcome.failures(), false));
            throw new BizException(1001, "用户名或密码错误");
        }
    }

    private RedisRateLimits.LoginResult redis(String key, RedisRateLimits.LoginAction action,
            FailureState local, long now) {
        if (redis == null) return null;
        return redis.login(key, action, local.window().live(now), local.unsynced(), now, MAX_FAILURES, LOCK_MILLIS);
    }

    private BizException locked() {
        return new BizException(1003, "账号已被临时锁定，请 " + (LOCK_MILLIS / 60_000) + " 分钟后重试");
    }

    private record FailureState(RateWindow window, boolean unsynced) {
        private static final FailureState EMPTY = new FailureState(RateWindow.EMPTY, false);
    }
}

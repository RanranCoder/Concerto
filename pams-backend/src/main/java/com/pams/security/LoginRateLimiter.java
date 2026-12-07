package com.pams.security;

import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.pams.common.BizException;

import java.time.Duration;
import java.time.Clock;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Separate budgets for one source and for failures by that source against one account.
 * Redis coordinates instances; Caffeine holds recent counts during brief outages.
 */
@Component
public class LoginRateLimiter {
    private static final int MAX_FAILURES = 5;
    private static final long LOCK_MILLIS = 5 * 60 * 1000L; // 5 分钟
    private static final int MAX_SOURCE_ATTEMPTS = 120;
    private static final Duration SOURCE_WINDOW = Duration.ofMinutes(1);

    private final Cache<String, FailureState> failures = Caffeine.newBuilder()
            .maximumSize(10_000).expireAfterWrite(Duration.ofMillis(LOCK_MILLIS)).build();
    private final Cache<String, FailureState> sources = Caffeine.newBuilder()
            .maximumSize(10_000).expireAfterWrite(SOURCE_WINDOW).build();
    private final Object[] locks = new Object[256];
    private final Clock clock;
    @Autowired(required = false)
    private RedisRateLimits redis;

    public LoginRateLimiter() {
        this(Clock.systemUTC());
    }

    LoginRateLimiter(Clock clock) {
        this.clock = clock;
        Arrays.setAll(locks, ignored -> new Object());
    }

    /** Charge before looking up the account or doing any password hashing. */
    public void admit(String source) {
        synchronized (lock(source)) {
            long now = clock.millis();
            FailureState previous = sources.getIfPresent(source);
            FailureState local = previous == null ? FailureState.EMPTY : previous;
            RateWindow current = local.window().live(now);
            if (current.count() >= MAX_SOURCE_ATTEMPTS && !local.unsynced()) throw sourceLimited();
            var shared = redis == null ? null : redis.loginAttempt(source, current, local.unsynced(),
                    now, MAX_SOURCE_ATTEMPTS, SOURCE_WINDOW.toMillis());
            if (shared != null) {
                sources.put(source, new FailureState(shared.failures(), false));
                if (shared.locked()) throw sourceLimited();
                return;
            }
            if (current.count() >= MAX_SOURCE_ATTEMPTS) throw sourceLimited();
            sources.put(source, new FailureState(current.add(now, SOURCE_WINDOW.toMillis()), redis != null));
        }
    }

    public <T> T authenticate(String source, String account, Supplier<Optional<T>> verify) {
        String key = source + "\n" + account.toLowerCase(Locale.ROOT);
        synchronized (lock(key)) {
            long now = clock.millis();
            FailureState local = failures.getIfPresent(key);
            if (local == null || local.window().remaining(now) == 0) local = FailureState.EMPTY;
            var checked = redis(key, RedisRateLimits.LoginAction.CHECK, local, now);
            if (checked != null) {
                local = new FailureState(checked.failures(), false);
                if (local.window().count() > 0) failures.put(key, local);
                else failures.invalidate(key);
                if (checked.locked()) throw locked();
            } else if (local.window().count() >= MAX_FAILURES) throw locked();

            Optional<T> verified = verify.get();
            now = clock.millis();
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

    private Object lock(String key) {
        return locks[Math.floorMod(key.hashCode(), locks.length)];
    }

    private RedisRateLimits.LoginResult redis(String key, RedisRateLimits.LoginAction action,
            FailureState local, long now) {
        if (redis == null) return null;
        return redis.login(key, action, local.window().live(now), local.unsynced(), now, MAX_FAILURES, LOCK_MILLIS);
    }

    private BizException locked() {
        return new BizException(1003, "此网络对该账号的登录尝试过多，请稍后重试");
    }

    private BizException sourceLimited() {
        return new BizException(429, "此网络登录请求过多，请稍后重试");
    }

    private record FailureState(RateWindow window, boolean unsynced) {
        private static final FailureState EMPTY = new FailureState(RateWindow.EMPTY, false);
    }
}

package com.pams.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.pams.common.BizException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;

@Component
public class SigninRateLimiter {
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private final Cache<String, Count> attempts = Caffeine.newBuilder()
            .maximumSize(30_000).expireAfterWrite(WINDOW).build();
    @Autowired(required = false)
    private RedisRateLimits redis;
    @Value("${PAMS_TRUST_PROXY_HEADERS:false}")
    private boolean trustProxyHeaders;

    public void source(HttpServletRequest request) {
        String address = request.getRemoteAddr();
        if (trustProxyHeaders) {
            // Only use the header when the deployment entry point replaces the incoming forwarding chain.
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null) {
                String first = forwarded.split(",", 2)[0].strip();
                if (first.matches("[0-9a-fA-F:.]{1,45}")) address = first.toLowerCase(Locale.ROOT);
            }
        }
        consume("source:" + address, 120);
    }

    public void code(String token) {
        consume("code:" + token, 600);
    }

    public void identity(long activityId, String identity) {
        consume("identity:" + activityId + ":" + identity, 12);
    }

    private void consume(String key, int limit) {
        attempts.asMap().compute(key, (ignored, current) -> {
            long now = System.currentTimeMillis();
            RateWindow local = current == null ? RateWindow.EMPTY : current.window.live(now);
            if (local.count() >= limit) throw tooManyAttempts();
            var shared = redis == null ? null
                    : redis.signinAttempt(key, local, current != null && current.unsynced, now, limit, WINDOW.toMillis());
            if (shared != null) {
                if (shared.locked()) throw tooManyAttempts();
                return new Count(shared.failures(), false);
            }
            return new Count(local.add(now, WINDOW.toMillis()), true);
        });
    }

    private BizException tooManyAttempts() {
        return new BizException(429, "签到请求过多，请稍后重试");
    }

    private record Count(RateWindow window, boolean unsynced) {}
}

package com.pams.security;

import com.pams.config.RedisAccess;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
@Profile("!postgresql-candidate")
@ConditionalOnProperty(name = "pams.redis.enabled", havingValue = "true")
public class RedisRateLimits {
    private static final RedisScript<List> LOGIN =
            RedisScript.of(new ClassPathResource("redis/login-limit.lua"), List.class);
    private static final RedisScript<List> REGISTER =
            RedisScript.of(new ClassPathResource("redis/org-registration-limit.lua"), List.class);

    public enum LoginAction { CHECK, FAILURE, SUCCESS }
    public enum RegistrationAction { RESERVE, COMMIT, CANCEL }
    public enum Admission { ALLOWED, HOURLY_LIMIT, MINUTE_LIMIT, IN_FLIGHT }
    public record LoginResult(boolean locked, RateWindow failures) {}
    public record RegistrationResult(Admission admission, RateWindow successes, RateWindow attempts) {}

    private final StringRedisTemplate redis;
    private final RedisAccess access;

    public RedisRateLimits(StringRedisTemplate redis, RedisAccess access) {
        this.redis = redis;
        this.access = access;
    }

    public LoginResult login(String sourceAccount, LoginAction action, RateWindow local, boolean unsynced,
            long now, int max, long window) {
        return updateWindow("login-pair", sourceAccount, action, local, unsynced, now, max, window);
    }

    public LoginResult loginAttempt(String source, RateWindow local, boolean unsynced,
            long now, int max, long window) {
        return updateWindow("login-source", source, LoginAction.FAILURE, local, unsynced, now, max, window);
    }

    public LoginResult signinAttempt(String bucket, RateWindow local, boolean unsynced,
            long now, int max, long window) {
        return updateWindow("signin", bucket, LoginAction.FAILURE, local, unsynced, now, max, window);
    }

    private LoginResult updateWindow(String scope, String input, LoginAction action, RateWindow local,
            boolean unsynced, long now, int max, long window) {
        var key = access.key("rate:" + scope + ":" + hash(input));
        var result = access.limit(() -> redis.execute(LOGIN, List.of(key), action.name(),
                String.valueOf(max), String.valueOf(window), String.valueOf(local.count()),
                String.valueOf(local.remaining(now)), unsynced ? "1" : "0"), false);
        if (result == null) return null;
        return new LoginResult(number(result, 0) == 1, window(result, 1, now));
    }

    public RegistrationResult registration(String source, RegistrationAction action, String reservation,
            RateWindow localSuccesses, RateWindow localAttempts, long now,
            int maxSuccesses, long successWindow, int maxAttempts, long attemptWindow) {
        var key = access.key("rate:register:{" + hash(source) + "}:");
        var result = access.limit(() -> redis.execute(REGISTER, List.of(key + "attempts", key + "successes", key + "pending"),
                action.name(), reservation, String.valueOf(maxSuccesses), String.valueOf(successWindow),
                String.valueOf(maxAttempts), String.valueOf(attemptWindow),
                String.valueOf(localSuccesses.count()), String.valueOf(localSuccesses.remaining(now)),
                String.valueOf(localAttempts.count()), String.valueOf(localAttempts.remaining(now))),
                action != RegistrationAction.RESERVE);
        if (result == null) return null;
        return new RegistrationResult(Admission.values()[Math.toIntExact(number(result, 0))],
                window(result, 1, now), window(result, 3, now));
    }

    private static RateWindow window(List<?> values, int index, long now) {
        return RateWindow.fromRedis(number(values, index), number(values, index + 1), now);
    }

    private static long number(List<?> values, int index) {
        return ((Number) values.get(index)).longValue();
    }

    private static String hash(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}

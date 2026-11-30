package com.pams.config;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

@Component
@Profile("!postgresql-candidate")
@ConditionalOnProperty(name = "pams.redis.enabled", havingValue = "true")
public class RedisAccess {
    private static final Logger log = LoggerFactory.getLogger(RedisAccess.class);
    private static final long RETRY_MILLIS = Duration.ofSeconds(3).toMillis();
    private final String prefix;
    private final AtomicLong limiterRetryAt = new AtomicLong();
    private final AtomicLong cacheRetryAt = new AtomicLong();

    public RedisAccess(@Value("${pams.redis.namespace}") String namespace) {
        if (!namespace.matches("[a-z0-9][a-z0-9_-]{0,31}")) {
            throw new IllegalArgumentException("Invalid Redis namespace");
        }
        prefix = "concerto:" + namespace + ":";
    }

    public String key(String suffix) {
        return prefix + suffix;
    }

    public <T> T limit(Supplier<T> command, boolean completion) {
        return call(limiterRetryAt, "rate-limit", command, completion);
    }

    public <T> T cache(Supplier<T> command) {
        return call(cacheRetryAt, "org-display", command, false);
    }

    private <T> T call(AtomicLong retryAt, String area, Supplier<T> command, boolean completion) {
        long previous = retryAt.get();
        if (!completion && previous > System.currentTimeMillis()) return null;
        try {
            T result = command.get();
            if (previous != 0 && retryAt.compareAndSet(previous, 0)) {
                log.info("Redis recovered area={} namespace={}", area, prefix);
            }
            return result;
        } catch (DataAccessException ex) {
            long now = System.currentTimeMillis();
            long deadline = retryAt.getAndUpdate(current -> current > now ? current : now + RETRY_MILLIS);
            if (deadline <= now) {
                log.warn("Redis degraded area={} namespace={} error={}", area, prefix, ex.getClass().getSimpleName());
            }
            return null;
        }
    }
}

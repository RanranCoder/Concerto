package com.pams.module.org.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.pams.common.BizException;
import com.pams.config.RedisAccess;
import com.pams.module.org.dto.OrgDisplay;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = "pams.redis.enabled", havingValue = "true")
public class OrgDisplayCache {
    private static final Logger log = LoggerFactory.getLogger(OrgDisplayCache.class);
    private static final Duration REDIS_TTL = Duration.ofSeconds(120);
    private final Cache<String, OrgDisplay> local = Caffeine.newBuilder()
            .maximumSize(1000).expireAfterWrite(Duration.ofSeconds(60)).recordStats().build();
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final RedisAccess access;
    private final Semaphore databaseReads;
    private final ObjectMapper json = new ObjectMapper();

    public OrgDisplayCache(JdbcTemplate db, StringRedisTemplate redis, RedisAccess access,
            @Value("${pams.redis.org-read-concurrency:8}") int readConcurrency) {
        if (readConcurrency < 1) throw new IllegalArgumentException("Organization read concurrency must be positive");
        this.db = db;
        this.redis = redis;
        this.access = access;
        databaseReads = new Semaphore(readConcurrency);
    }

    public OrgDisplay get(long orgId, Supplier<OrgDisplay> loadDisplay) {
        // A committed row change gives PostgreSQL a new xmin. Pack and permission changes also bump authz_version.
        // Reading the committed version from PostgreSQL prevents stale Redis keys from resurfacing after downtime.
        String version = readDatabase(() -> db.query("""
                SELECT xmin::text, authz_version FROM organization WHERE id=? AND deleted=0 AND status=1
                """, (row, index) -> row.getString(1) + ":" + row.getLong(2), orgId)
                .stream().findFirst().orElseThrow(() -> new BizException(2006, "组织不存在")));
        String key = access.key("org:display:v1:" + orgId + ":" + version);
        return local.get(key, ignored -> load(key, orgId, loadDisplay));
    }

    private OrgDisplay load(String key, long orgId, Supplier<OrgDisplay> loadDisplay) {
        String cached = access.cache(() -> redis.opsForValue().get(key));
        if (cached != null) {
            try {
                OrgDisplay display = json.readValue(cached, OrgDisplay.class);
                if (display != null && display.id() == orgId) return display;
            } catch (JsonProcessingException ex) {
                log.warn("Invalid organization display cache entry");
            }
        }
        OrgDisplay display = readDatabase(loadDisplay);
        try {
            String value = json.writeValueAsString(display);
            access.cache(() -> {
                redis.opsForValue().set(key, value, REDIS_TTL);
                return true;
            });
        } catch (JsonProcessingException ex) {
            log.warn("Could not serialize organization display cache entry");
        }
        return display;
    }

    private <T> T readDatabase(Supplier<T> load) {
        if (!databaseReads.tryAcquire()) throw new BizException(503, "组织信息读取繁忙，请稍后重试");
        try {
            return load.get();
        } finally {
            databaseReads.release();
        }
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    void reportCacheStats() {
        var statistics = local.stats();
        if (statistics.requestCount() > 0) {
            log.debug("Organization display cache size={} hits={} misses={}",
                    local.estimatedSize(), statistics.hitCount(), statistics.missCount());
        }
    }
}

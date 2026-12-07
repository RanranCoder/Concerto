package com.pams.config;

import com.pams.common.BizException;
import com.pams.module.org.dto.OrgDisplay;
import com.pams.module.org.service.OrgDisplayCache;
import com.pams.module.org.service.OrgRegisterRateLimiter;
import com.pams.security.LoginRateLimiter;
import com.pams.security.RedisRateLimits;
import com.pams.security.SigninRateLimiter;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(35)
@EnabledIfEnvironmentVariable(named = "PAMS_REDIS_ACCEPTANCE", matches = "1")
class RedisBatchAcceptanceTest {
    private static LettuceConnectionFactory connection;
    private static StringRedisTemplate redis;
    private static JdbcTemplate db;
    private static TransactionTemplate transactions;
    private final String namespace = "acceptance-" + UUID.randomUUID().toString().substring(0, 12);

    @BeforeAll
    static void connect() {
        String pgUrl = System.getenv("PAMS_PG_ACCEPTANCE_URL");
        if (pgUrl == null || !pgUrl.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/pams_acceptance_[a-zA-Z0-9_]+")) {
            throw new IllegalStateException("Use an isolated loopback PostgreSQL acceptance database");
        }
        var source = new DriverManagerDataSource(pgUrl + "?currentSchema=pams",
                System.getenv("PAMS_PG_ACCEPTANCE_USER"), System.getenv("PAMS_PG_ACCEPTANCE_PASSWORD"));
        db = new JdbcTemplate(source);
        transactions = new TransactionTemplate(new JdbcTransactionManager(source));
        int port = Integer.parseInt(System.getenv("PAMS_REDIS_ACCEPTANCE_PORT"));
        var server = new RedisStandaloneConfiguration("127.0.0.1", port);
        var client = LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(350)).build();
        connection = new LettuceConnectionFactory(server, client);
        connection.afterPropertiesSet();
        redis = new StringRedisTemplate(connection);
        try (var clientConnection = connection.getConnection()) {
            assertThat(clientConnection.ping()).isEqualTo("PONG");
        }
    }

    @AfterAll
    static void disconnect() {
        if (connection != null) connection.destroy();
    }

    @Test
    void loginCountsAreSharedAndSuccessClearsOtherNodesFailureMirrors() throws Exception {
        var nodes = IntStream.range(0, 4).mapToObj(i -> login()).toList();
        var results = concurrent(24, i -> code(() -> nodes.get(i % 4).authenticate("192.0.2.10", "Shared", Optional::empty)));
        assertThat(results).filteredOn(code -> code == 1001).hasSize(5);
        assertThat(results).filteredOn(code -> code == 1003).hasSize(19);
        assertThat(redis.opsForValue().get(onlyKey("rate:login-pair:*"))).isEqualTo("5");
        assertThat(redis.getExpire(onlyKey("rate:login-pair:*"), TimeUnit.MILLISECONDS)).isBetween(280000L, 300000L);
        assertThat(nodes.getLast().authenticate("192.0.2.11", "Shared", () -> Optional.of("ok")))
                .isEqualTo("ok");

        var first = nodes.getFirst();
        var second = nodes.getLast();
        for (int i = 0; i < 3; i++) {
            assertThat(code(() -> first.authenticate("192.0.2.10", "Reset", Optional::empty))).isEqualTo(1001);
        }
        assertThat(second.authenticate("192.0.2.10", "reset", () -> Optional.of("ok"))).isEqualTo("ok");
        for (int i = 0; i < 5; i++) {
            assertThat(code(() -> first.authenticate("192.0.2.10", "reset", Optional::empty))).isEqualTo(1001);
        }
        assertThat(code(() -> second.authenticate("192.0.2.10", "RESET", Optional::empty))).isEqualTo(1003);
    }

    @Test
    void loginSourceBudgetIsSharedAcrossInstances() {
        var first = login();
        var second = login();
        for (int i = 0; i < 60; i++) {
            first.admit("192.0.2.20");
            second.admit("192.0.2.20");
        }
        assertThat(code(() -> first.admit("192.0.2.20"))).isEqualTo(429);
        assertThat(redis.opsForValue().get(onlyKey("rate:login-source:*"))).isEqualTo("120");
        second.admit("192.0.2.21");
    }

    @Test
    void publicSigninSharesIdentityBudgetAcrossWorkersWithoutBlockingOtherIdentities() {
        var first = new SigninRateLimiter();
        var second = new SigninRateLimiter();
        var limits = new RedisRateLimits(redis, new RedisAccess(namespace));
        ReflectionTestUtils.setField(first, "redis", limits);
        ReflectionTestUtils.setField(second, "redis", limits);
        for (int i = 0; i < 6; i++) {
            first.identity(5, "account:1");
            second.identity(5, "account:1");
        }
        assertThatThrownBy(() -> first.identity(5, "account:1"))
                .isInstanceOfSatisfying(BizException.class, error -> assertThat(error.getCode()).isEqualTo(429));
        second.identity(5, "account:2");
        second.identity(6, "account:1");
    }

    @Test
    void registrationsReserveSlotsAcrossNodesAndRollbackOnlyConsumesAttemptQuota() throws Exception {
        var nodes = IntStream.range(0, 4).mapToObj(i -> registration()).toList();
        var created = new AtomicInteger();
        var results = concurrent(16, i -> code(() -> nodes.get(i % 4).register("shared", created::incrementAndGet)));
        assertThat(created).hasValue(5);
        assertThat(results).filteredOn(code -> code == 2015).hasSize(11);
        assertThat(redis.opsForValue().get(onlyKey("rate:register:*:successes"))).isEqualTo("5");
        assertThat(redis.getExpire(onlyKey("rate:register:*:successes"), TimeUnit.MILLISECONDS))
                .isBetween(3580000L, 3600000L);
        assertThat(redis.keys(prefix("rate:register:*:pending"))).isEmpty();
        for (int i = 0; i < 20; i++) {
            var node = nodes.get(i % 4);
            assertThat(code(() -> node.register("rollback", () -> { throw new BizException(422, "rollback"); })))
                    .isEqualTo(422);
        }
        assertThat(code(() -> nodes.getFirst().register("rollback", () -> "blocked"))).isEqualTo(2015);
        assertThat(redis.keys(prefix("rate:register:*:successes"))).hasSize(1);
        assertThat(redis.keys(prefix("rate:register:*:attempts"))).allSatisfy(
                key -> assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(45000L, 60000L));
    }

    @Test
    void redisFullKeepsLocalLoginAndRegistrationWindowsAfterRecovery() throws Exception {
        var localLogin = login();
        var localRegistration = registration();
        for (int i = 0; i < 4; i++) {
            assertThat(code(() -> localLogin.authenticate("192.0.2.10", "downtime", Optional::empty))).isEqualTo(1001);
            assertThat(localRegistration.register("downtime", () -> true)).isTrue();
        }
        try (var admin = connection.getConnection()) {
            String previous = admin.serverCommands().getConfig("maxmemory").getProperty("maxmemory");
            admin.serverCommands().setConfig("maxmemory", "1");
            try {
                assertThat(code(() -> localLogin.authenticate("192.0.2.10", "downtime", Optional::empty))).isEqualTo(1001);
                assertThat(code(() -> localLogin.authenticate("192.0.2.10", "downtime", () -> Optional.of("ok")))).isEqualTo(1003);
                for (int i = 0; i < 120; i++) localLogin.admit("192.0.2.10");
                assertThat(code(() -> localLogin.admit("192.0.2.10"))).isEqualTo(429);
                assertThat(localRegistration.register("downtime", () -> true)).isTrue();
                assertThat(code(() -> localRegistration.register("downtime", () -> false))).isEqualTo(2015);
            } finally {
                admin.serverCommands().setConfig("maxmemory", previous);
            }
        }
        Thread.sleep(Duration.ofMillis(3200));
        assertThat(code(() -> localLogin.authenticate("192.0.2.10", "downtime", () -> Optional.of("ok")))).isEqualTo(1003);
        assertThat(code(() -> localLogin.admit("192.0.2.10"))).isEqualTo(429);
        assertThat(code(() -> login().admit("192.0.2.10"))).isEqualTo(429);
        assertThat(code(() -> localRegistration.register("downtime", () -> false))).isEqualTo(2015);
        assertThat(code(() -> login().authenticate("192.0.2.10", "downtime", () -> Optional.of("ok")))).isEqualTo(1003);
        assertThat(code(() -> registration().register("downtime", () -> false))).isEqualTo(2015);
        String successKey = onlyKey("rate:register:*:successes");
        redis.expire(successKey, Duration.ofSeconds(1));
        assertThat(code(() -> localRegistration.register("downtime", () -> false))).isEqualTo(2015);
        assertThat(redis.getExpire(successKey, TimeUnit.SECONDS)).isGreaterThan(3500);
    }

    @Test
    void coldOrganizationCacheSeparatesTenantsAndInvalidatesOnlyOnCommit() {
        long org = createOrg("org");
        long other = createOrg("other");
        var local = cache(8);
        var newReplica = cache(8);
        assertThat(local.get(org, () -> load(org)).name()).isEqualTo(org + "-org");
        assertThat(newReplica.get(org, () -> { throw new AssertionError("Expected a shared-cache hit"); }).id())
                .isEqualTo(org);
        assertThat(newReplica.get(other, () -> load(other)).name()).isEqualTo(other + "-other");
        transactions.executeWithoutResult(tx -> {
            db.update("UPDATE organization SET name=? WHERE id=?", org + "-rolled-back", org);
            tx.setRollbackOnly();
        });
        assertThat(newReplica.get(org, () -> { throw new AssertionError("Expected the old committed hit"); }).name())
                .isEqualTo(org + "-org");
        db.update("UPDATE organization SET name=? WHERE id=?", org + "-updated", org);
        assertThat(newReplica.get(org, () -> load(org)).name()).isEqualTo(org + "-updated");
        db.update("UPDATE organization SET authz_version=authz_version+1 WHERE id=?", org);
        assertThat(local.get(org, () -> load(org)).name()).isEqualTo(org + "-updated");
        assertThat(redis.keys(prefix("org:display:v1:" + org + ":*"))).hasSize(3);
        db.update("UPDATE organization SET status=0 WHERE id=?", org);
        assertThatThrownBy(() -> newReplica.get(org, () -> load(org))).isInstanceOf(BizException.class);
    }

    @Test
    void redisTimeoutBoundsColdCacheReadsAndRecoverableSnapshotsContinueServing() throws Exception {
        long org = createOrg("cold");
        long other = createOrg("busy");
        var display = cache(1);
        var loading = new CountDownLatch(1);
        var complete = new CountDownLatch(1);
        try (var connection = RedisBatchAcceptanceTest.connection.getConnection()) {
            connection.execute("CLIENT", ascii("PAUSE"), ascii("4500"), ascii("ALL"));
        }
        try (var pool = Executors.newSingleThreadExecutor()) {
            var cold = pool.submit(() -> display.get(org, () -> {
                loading.countDown();
                await(complete);
                return load(org);
            }));
            try {
                assertThat(loading.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(code(() -> display.get(other, () -> load(other)))).isEqualTo(503);
            } finally {
                complete.countDown();
            }
            assertThat(cold.get(5, TimeUnit.SECONDS).name()).isEqualTo(org + "-cold");
        }
        assertThat(display.get(org, () -> { throw new AssertionError("Expected a local cache hit"); }).id())
                .isEqualTo(org);
        Thread.sleep(Duration.ofMillis(4600));
        db.update("UPDATE organization SET name=? WHERE id=?", org + "-updated", org);
        assertThat(display.get(org, () -> load(org)).name()).isEqualTo(org + "-updated");
        assertThat(cache(8).get(org, () -> { throw new AssertionError("Expected a recovered Redis hit"); }).id())
                .isEqualTo(org);
    }

    private LoginRateLimiter login() {
        var limiter = new LoginRateLimiter();
        ReflectionTestUtils.setField(limiter, "redis", new RedisRateLimits(redis, new RedisAccess(namespace)));
        return limiter;
    }

    private OrgRegisterRateLimiter registration() {
        var limiter = new OrgRegisterRateLimiter();
        ReflectionTestUtils.setField(limiter, "redis", new RedisRateLimits(redis, new RedisAccess(namespace)));
        return limiter;
    }

    private OrgDisplayCache cache(int concurrency) {
        return new OrgDisplayCache(db, redis, new RedisAccess(namespace), concurrency);
    }

    private long createOrg(String name) {
        long id = db.queryForObject("""
                INSERT INTO organization(name,type,status,created_at,updated_at)
                VALUES (?,'OTHER',1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) RETURNING id
                """, Long.class, name + "-" + UUID.randomUUID());
        db.update("UPDATE organization SET name=? WHERE id=?", id + "-" + name, id);
        return id;
    }

    private OrgDisplay load(long id) {
        String name = db.queryForObject("SELECT name FROM organization WHERE id=?", String.class, id);
        return new OrgDisplay(id, name, "OTHER", null, null, null, "[]", null);
    }

    private String onlyKey(String pattern) {
        var keys = redis.keys(prefix(pattern));
        assertThat(keys).hasSize(1);
        return keys.iterator().next();
    }

    private String prefix(String suffix) {
        return new RedisAccess(namespace).key(suffix);
    }

    private static int code(Runnable operation) {
        try {
            operation.run();
            return 0;
        } catch (BizException ex) {
            return ex.getCode();
        }
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("Timed out");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        }
    }

    private static List<Integer> concurrent(int count, java.util.function.IntFunction<Integer> task) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var futures = IntStream.range(0, count).mapToObj(i -> pool.submit(() -> {
                await(start);
                return task.apply(i);
            })).toList();
            start.countDown();
            var result = new java.util.ArrayList<Integer>();
            for (var future : futures) result.add(future.get(15, TimeUnit.SECONDS));
            return result;
        }
    }
}

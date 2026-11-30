package com.pams.module.agent.stream;

import com.pams.common.BizException;
import com.pams.common.JdbcDateTimes;
import com.pams.module.agent.service.AgentRequestService;
import com.pams.security.JwtUtil;
import com.pams.security.LoginUser;
import io.jsonwebtoken.JwtException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class AgentSseStreams {
    private static final long HEARTBEAT_NANOS = TimeUnit.SECONDS.toNanos(15);
    private static final long AUTHORIZATION_CHECK_MS = 2000;
    private static final int MAX_CONNECTIONS = 256;
    private static final int MAX_PER_USER = 8;

    private record Access(long user, long org, long authorizationVersion, long issuedAt, Instant expires) {}

    private final AgentEventPublisher publisher;
    private final AgentRequestService requests;
    private final JwtUtil jwt;
    private final JdbcTemplate db;
    private final Map<SseEmitter, Long> connections = new HashMap<>();
    private final java.util.concurrent.ExecutorService writers = Executors.newVirtualThreadPerTaskExecutor();

    public AgentSseStreams(AgentEventPublisher publisher, AgentRequestService requests, JwtUtil jwt, JdbcTemplate db) {
        this.publisher = publisher;
        this.requests = requests;
        this.jwt = jwt;
        this.db = db;
    }

    public SseEmitter open(String stream, int cursor, LoginUser user, String header) {
        var request = requests.byStream(stream)
                .filter(r -> Objects.equals(r.getUserId(), user.getId()) && Objects.equals(r.getOrgId(), user.getOrgId()))
                .orElseThrow(() -> new BizException(404, "请求不存在"));
        Access access = verifyToken(user, header, request.getAuthzVersion());
        if (!valid(access)) throw new BizException(403, "请求权限已变化");
        publisher.prune();
        var buffer = publisher.streamBuffer(stream);
        var emitter = new SseEmitter(TimeUnit.MINUTES.toMillis(15));
        var task = new FutureTask<Void>(() -> {
            send(emitter, buffer, cursor, access);
            return null;
        });
        Runnable disconnect = () -> {
            task.cancel(true);
            remove(emitter);
        };
        emitter.onCompletion(disconnect);
        emitter.onError(error -> disconnect.run());
        emitter.onTimeout(() -> {
            disconnect.run();
            emitter.complete();
        });
        register(emitter, user.getId());
        try {
            writers.execute(task);
        } catch (java.util.concurrent.RejectedExecutionException stopped) {
            disconnect.run();
            throw new BizException(503, "订阅服务正在停止");
        }
        return emitter;
    }

    private Access verifyToken(LoginUser user, String header, long version) {
        if (header == null || !header.startsWith("Bearer ")) throw new BizException(401, "请重新登录");
        try {
            var claims = jwt.parse(header.substring(7));
            if (Objects.equals(user.getId(), claims.get("uid", Long.class))
                    && claims.getIssuedAt() != null && claims.getExpiration() != null) {
                return new Access(user.getId(), user.getOrgId(), version,
                        JwtUtil.epochSecond(claims.getIssuedAt()), claims.getExpiration().toInstant());
            }
        } catch (JwtException | IllegalArgumentException ignored) {
            // The token may expire between the authentication filter and subscription.
        }
        throw new BizException(401, "请重新登录");
    }

    private boolean valid(Access access) {
        if (!access.expires().isAfter(Instant.now())) return false;
        var rows = db.queryForList("""
                SELECT u.token_invalid_before FROM sys_user u
                JOIN organization o ON o.id = u.org_id
                WHERE u.id = ? AND u.org_id = ? AND u.role_id IS NOT NULL
                  AND u.status = 1 AND u.deleted = 0 AND o.status = 1 AND o.deleted = 0
                  AND o.authz_version = ?
                """, access.user(), access.org(), access.authorizationVersion());
        if (rows.isEmpty()) return false;
        Object watermark = rows.getFirst().get("token_invalid_before");
        return access.expires().isAfter(Instant.now())
                && (watermark == null || access.issuedAt() >= JwtUtil.epochSecond(JdbcDateTimes.local(watermark)));
    }

    private void send(SseEmitter emitter, AgentStreamBuffer buffer, int cursor, Access access) {
        try {
            long heartbeat = System.nanoTime();
            while (!Thread.currentThread().isInterrupted()) {
                if (!valid(access)) {
                    control(emitter, "authorization_ended");
                    break;
                }
                var page = buffer == null ? null : buffer.read(cursor);
                if (page == null || page.requiresSnapshot()) {
                    control(emitter, "snapshot_required");
                    break;
                }
                for (var event : page.events()) {
                    if (Thread.currentThread().isInterrupted()) return;
                    if (!valid(access)) {
                        control(emitter, "authorization_ended");
                        emitter.complete();
                        return;
                    }
                    emitter.send(SseEmitter.event().id(Integer.toString(event.seq()))
                            .name(event.type()).data(event, MediaType.APPLICATION_JSON));
                    cursor = event.seq();
                }
                if (page.finished()) {
                    control(emitter, "stream_closed");
                    break;
                }
                if (System.nanoTime() >= heartbeat) {
                    emitter.send(SseEmitter.event().comment("heartbeat"));
                    heartbeat = System.nanoTime() + HEARTBEAT_NANOS;
                }
                buffer.awaitChange(cursor, AUTHORIZATION_CHECK_MS);
            }
            emitter.complete();
        } catch (IOException disconnected) {
            // The servlet container completes a failed response write.
        } catch (IllegalStateException closed) {
            // Timeout or completion raced with the writer.
            emitter.complete();
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            emitter.complete();
        } catch (RuntimeException failure) {
            log.warn("Agent SSE writer terminated", failure);
            emitter.complete();
        } finally {
            remove(emitter);
        }
    }

    private static void control(SseEmitter emitter, String event) throws IOException {
        emitter.send(SseEmitter.event().name(event).data("{}", MediaType.APPLICATION_JSON));
    }

    private synchronized void register(SseEmitter emitter, long user) {
        if (connections.size() >= MAX_CONNECTIONS || connections.values().stream().filter(id -> id == user).count() >= MAX_PER_USER)
            throw new BizException(429, "订阅连接较多，请稍后重试");
        connections.put(emitter, user);
    }

    private synchronized void remove(SseEmitter emitter) {
        connections.remove(emitter);
    }

    @PreDestroy
    @EventListener(ContextClosedEvent.class)
    void shutdown() {
        writers.shutdownNow();
    }
}

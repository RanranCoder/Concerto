package com.pams.module.agent.stream;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.common.OrgContext;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.agent.service.AgentRequestService;
import com.pams.security.JwtUtil;
import com.pams.security.LoginUser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"pams.agent.stream-buffer-size=32", "pams.agent.provider=stub"})
@ActiveProfiles("test")
class AgentSseHttpTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @LocalServerPort int port;
    @Value("${pams.jwt.secret}") String secret;
    @Autowired JdbcTemplate db;
    @Autowired JwtUtil jwt;
    @Autowired AgentEventPublisher publisher;
    @Autowired AgentRequestService requests;

    @Test
    void stubChatReplaysWithBearerAndRejectsOtherUsersAndInvalidCursors() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var token = teacherToken();
            var submit = http("/api/agent/chat", token).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""
                            {"message":"查一下我的待办","background":true,"collab":false}
                            """)).build();
            var accepted = client.send(submit, HttpResponse.BodyHandlers.ofString());
            assertThat(accepted.statusCode()).isEqualTo(200);
            var data = JSON.readTree(accepted.body()).path("data");
            assertThat(data.path("accepted").asBoolean()).isTrue();
            assertThat(data.path("streamId").asText()).isNotBlank();
            String stream = data.path("streamId").asText();
            assertThat(status(client, stream, null, "0")).isEqualTo(401);
            assertThat(status(client, stream, jwt.generate(user("admin"), "admin", "ADMIN"), "0")).isEqualTo(404);
            assertThat(status(client, stream, token, "-1")).isEqualTo(400);
            assertThat(status(client, "unknown", token, "0")).isEqualTo(404);

            var response = subscribe(client, stream, token, "0");
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("content-type")).hasValueSatisfying(value -> assertThat(value).startsWith("text/event-stream"));
            try (var reader = reader(response)) {
                var frames = throughClose(reader);
                assertThat(frames).anySatisfy(frame -> assertThat(frame).contains("id:1", "event:THINKING"));
                assertThat(frames).anySatisfy(frame -> assertThat(frame).contains("event:MESSAGE_DONE", "\"provider\":\"stub\""));
                int last = frames.stream().mapToInt(AgentSseHttpTest::seq).max().orElseThrow();
                try (var replay = reader(subscribe(client, stream, token, Integer.toString(last - 1)))) {
                    assertThat(throughClose(replay).stream().mapToInt(AgentSseHttpTest::seq).filter(seq -> seq > 0).toArray())
                            .containsExactly(last);
                }
                try (var replay = reader(subscribe(client, stream, token, Integer.toString(last + 1)))) {
                    assertThat(frame(replay)).contains("event:snapshot_required");
                    assertThat(replay.readLine()).isNull();
                }
            }
        }
    }

    @Test
    void reconnectReadsConcurrentOutputAndClosesAfterHumanWait() throws Exception {
        String stream = bindStream();
        try (var client = HttpClient.newHttpClient(); var workers = Executors.newFixedThreadPool(4)) {
            publisher.publish("teacher", AgentStreamEvent.thinking(stream, 0, "first"));
            try (var reader = reader(subscribe(client, stream, teacherToken(), "0"))) {
                assertThat(frame(reader)).contains("id:1", "event:THINKING");
            }
            var response = subscribe(client, stream, teacherToken(), "1");
            try (var reader = reader(response)) {
                assertThat(frame(reader)).isEqualTo(":heartbeat");
                var tasks = IntStream.range(0, 20)
                        .<java.util.concurrent.Callable<Integer>>mapToObj(i -> () ->
                                publisher.publish("teacher", AgentStreamEvent.messageDelta(stream, 0, 1, "part-" + i))).toList();
                for (var task : workers.invokeAll(tasks)) assertThat(task.get()).isPositive();
                publisher.publish("teacher", AgentStreamEvent.inputNeeded(stream, 0, Map.of("taskId", 1)));
                publisher.publish("teacher", AgentStreamEvent.messageDone(stream, 0, "waiting", Map.of("executionState", "WAITING_INPUT")));
                var frames = throughClose(reader);
                assertThat(frames.stream().mapToInt(AgentSseHttpTest::seq).filter(seq -> seq > 0).toArray())
                        .containsExactly(IntStream.rangeClosed(2, 23).toArray());
                assertThat(frames).anySatisfy(frame -> assertThat(frame).contains("event:MESSAGE_DONE", "WAITING_INPUT"));
            }
        } finally {
            finish(stream);
        }
    }

    @Test
    void expiredTokenAndRevokedAuthorizationCloseIdleConnections() throws Exception {
        String stream = bindStream();
        var shortToken = Jwts.builder().subject("teacher").claim("uid", user("teacher"))
                .issuedAt(new Date()).expiration(Date.from(Instant.now().plusSeconds(5)))
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8))).compact();
        try (var client = HttpClient.newHttpClient(); var readers = Executors.newVirtualThreadPerTaskExecutor();
             var expired = reader(subscribe(client, stream, shortToken, "0"));
             var revoked = reader(subscribe(client, stream, teacherToken(), "0"))) {
            assertThat(frame(expired)).isEqualTo(":heartbeat");
            assertThat(frame(revoked)).isEqualTo(":heartbeat");
            assertThat(readers.submit(() -> frame(expired)).get(8, TimeUnit.SECONDS)).contains("event:authorization_ended");
            assertThat(expired.readLine()).isNull();
            db.update("UPDATE organization SET authz_version = authz_version + 1 WHERE id = 1");
            try {
                assertThat(readers.submit(() -> frame(revoked)).get(5, TimeUnit.SECONDS)).contains("event:authorization_ended");
                assertThat(revoked.readLine()).isNull();
                assertThat(status(client, stream, teacherToken(), "0")).isEqualTo(403);
            } finally {
                db.update("UPDATE organization SET authz_version = authz_version - 1 WHERE id = 1");
            }
        } finally {
            finish(stream);
        }
    }

    @Test
    void truncatedOrEvictedStreamsRequireSnapshotAndTerminalsCloseTheStream() throws Exception {
        String stream = bindStream();
        try (var client = HttpClient.newHttpClient()) {
            for (int i = 0; i < 34; i++) publisher.publish("teacher", AgentStreamEvent.thinking(stream, 0, "note"));
            try (var reader = reader(subscribe(client, stream, teacherToken(), "0"))) {
                assertThat(frame(reader)).contains("event:snapshot_required");
                assertThat(reader.readLine()).isNull();
            }
            publisher.publish("teacher", AgentStreamEvent.error(stream, 0, "failed"));
            try (var reader = reader(subscribe(client, stream, teacherToken(), "34"))) {
                assertThat(throughClose(reader)).anySatisfy(frame -> assertThat(frame).contains("id:35", "event:ERROR"));
            }
            finish(stream);
            // Simulate a new instance with an empty output cache while preserving the request row.
            String missing = "st_" + java.util.UUID.randomUUID();
            db.update("UPDATE agent_request SET stream_id = ? WHERE stream_id = ?", missing, stream);
            try (var reader = reader(subscribe(client, missing, teacherToken(), "35"))) {
                assertThat(frame(reader)).contains("event:snapshot_required");
                assertThat(reader.readLine()).isNull();
            }
            String cancelled = bindStream();
            try {
                var abort = http("/api/agent/chat/" + cancelled + "/abort", teacherToken())
                        .POST(HttpRequest.BodyPublishers.noBody()).build();
                var aborted = client.send(abort, HttpResponse.BodyHandlers.ofString());
                assertThat(aborted.statusCode()).isEqualTo(200);
                assertThat(JSON.readTree(aborted.body()).path("data").path("aborted").asBoolean()).isTrue();
                assertThat(publisher.isAborted(cancelled)).isTrue();
                publisher.publish("teacher", AgentStreamEvent.aborted(cancelled, 0));
                try (var reader = reader(subscribe(client, cancelled, teacherToken(), "0"))) {
                    assertThat(throughClose(reader)).anySatisfy(frame -> assertThat(frame).contains("id:1", "event:ABORTED"));
                }
            } finally {
                finish(cancelled);
            }
        } finally {
            publisher.clear(stream);
        }
    }

    private String bindStream() {
        long user = user("teacher");
        String stream = publisher.newStream("st", user, true);
        OrgContext.set(1L);
        try {
            var identity = new LoginUser(user, "teacher", "Teacher", "TEACHER", 2, null, null, 1L);
            publisher.bind(stream, new ToolContext(identity, List.of(), null, stream));
            return stream;
        } finally {
            OrgContext.clear();
        }
    }

    private void finish(String stream) {
        requests.finish(stream, "SUCCESS");
        publisher.clear(stream);
    }

    private long user(String name) {
        return db.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, name);
    }

    private String teacherToken() {
        return jwt.generate(user("teacher"), "teacher", "TEACHER");
    }

    private HttpRequest.Builder http(String path, String token) {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
        if (token != null) builder.header("Authorization", "Bearer " + token);
        return builder;
    }

    private HttpRequest subscription(String stream, String token, String cursor) {
        return http("/api/agent/streams/" + stream + "/events", token)
                .header("Accept", "text/event-stream").header("Last-Event-ID", cursor).GET().build();
    }

    private int status(HttpClient client, String stream, String token, String cursor) throws Exception {
        return client.send(subscription(stream, token, cursor), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private HttpResponse<InputStream> subscribe(HttpClient client, String stream, String token, String cursor) throws Exception {
        return client.send(subscription(stream, token, cursor), HttpResponse.BodyHandlers.ofInputStream());
    }

    private static BufferedReader reader(HttpResponse<InputStream> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        return new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
    }

    private static List<String> throughClose(BufferedReader reader) throws Exception {
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            return worker.submit(() -> {
                var result = new ArrayList<String>();
                String frame;
                while ((frame = frame(reader)) != null) result.add(frame);
                assertThat(result).last().asString().contains("event:stream_closed");
                return result;
            }).get(8, TimeUnit.SECONDS);
        }
    }

    private static String frame(BufferedReader reader) throws IOException {
        var lines = new ArrayList<String>();
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty() && !lines.isEmpty()) return String.join("\n", lines);
            if (!line.isEmpty()) lines.add(line);
        }
        return lines.isEmpty() ? null : String.join("\n", lines);
    }

    private static int seq(String frame) {
        return frame.lines().filter(line -> line.startsWith("id:")).map(line -> line.substring(3).trim())
                .mapToInt(Integer::parseInt).findFirst().orElse(0);
    }
}

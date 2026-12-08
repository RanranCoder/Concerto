package com.pams.module.archive;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.support.PostgresqlAcceptanceDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MaterialCreateReplayTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresqlAcceptanceDatabase.registerIfRequested(registry);
    }

    @Test
    void concurrentAndDelayedRetriesReturnOneMaterial() throws Exception {
        String token = login();
        long file = upload(token);
        String request = body(file, UUID.randomUUID(), "活动材料");
        long original;
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { start.await(); return create(token, request); });
            var second = pool.submit(() -> { start.await(); return create(token, request); });
            start.countDown();
            original = first.get(15, TimeUnit.SECONDS);
            assertThat(second.get(15, TimeUnit.SECONDS)).isEqualTo(original);
        }
        assertThat(create(token, request)).isEqualTo(original);
        assertThat(count(file)).isEqualTo(1L);
        assertThat(create(token, body(file, UUID.randomUUID(), "活动材料"))).isNotEqualTo(original);
    }

    @Test
    void reusedKeyRejectsChangedRequestAndCannotRecreateDeletedMaterial() throws Exception {
        String token = login();
        long file = upload(token);
        UUID key = UUID.randomUUID();
        String original = body(file, key, "原说明");
        long id = create(token, original);
        submit(token, body(file, key, "不同说明")).andExpect(status().isConflict());
        mvc.perform(delete("/api/materials/{id}", id).header("Authorization", token))
                .andExpect(status().isOk());
        submit(token, original).andExpect(status().isConflict());
        assertThat(count(file)).isEqualTo(1L);
    }

    private long count(long file) {
        return db.queryForObject("SELECT count(*) FROM material WHERE create_file_id = ?", Long.class, file);
    }

    private ResultActions submit(String token, String payload) throws Exception {
        return mvc.perform(post("/api/materials").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(payload));
    }

    private long create(String token, String payload) throws Exception {
        return JSON.readTree(submit(token, payload).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").isNumber()).andReturn()
                .getResponse().getContentAsString()).path("data").path("id").asLong();
    }

    private String body(long file, UUID key, String description) {
        return """
                {"name":"材料.txt","bizType":"OTHER","fileId":%d,"createRequestId":"%s","description":"%s"}
                """.formatted(file, key, description);
    }

    private String login() throws Exception {
        return "Bearer " + JSON.readTree(mvc.perform(post("/api/auth/login")
                .with(request -> { request.setRemoteAddr("198.51.100.24"); return request; })
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"username":"admin","password":"123456"}
                        """)).andExpect(jsonPath("$.data.token").isString()).andReturn()
                .getResponse().getContentAsString()).path("data").path("token").asText();
    }

    private long upload(String token) throws Exception {
        return JSON.readTree(mvc.perform(multipart("/api/files/upload")
                .file(new MockMultipartFile("file", "材料.txt", "text/plain", "待关联".getBytes(StandardCharsets.UTF_8)))
                .header("Authorization", token)).andExpect(jsonPath("$.data.id").isNumber()).andReturn()
                .getResponse().getContentAsString()).path("data").path("id").asLong();
    }
}

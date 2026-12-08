package com.pams.module.archive;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.support.PostgresqlAcceptanceDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FileUploadReplayTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir static Path uploads;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresqlAcceptanceDatabase.registerIfRequested(registry);
        registry.add("pams.upload-dir", () -> uploads.toString());
    }

    @Test
    void concurrentAndDelayedRetriesKeepOneDatabaseRowAndOnePhysicalFile() throws Exception {
        String token = login("admin");
        UUID key = UUID.randomUUID();
        String filename = key + ".txt";
        long id;
        var staged = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> id(upload(token, key, synchronizedFile(filename, staged), "OTHER")));
            var second = pool.submit(() -> id(upload(token, key, synchronizedFile(filename, staged), "OTHER")));
            id = first.get(15, TimeUnit.SECONDS);
            assertThat(second.get(15, TimeUnit.SECONDS)).isEqualTo(id);
        }
        assertThat(id(upload(token, key, filename, "原件", "OTHER"))).isEqualTo(id);
        assertThat(db.queryForObject("SELECT count(*) FROM file_record WHERE upload_request_id = ?",
                Long.class, key.toString())).isEqualTo(1L);
        try (var stored = Files.walk(uploads)) {
            assertThat(stored.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith("-" + filename)).toList()).hasSize(1);
        }
        mvc.perform(get("/api/files/{id}/download", id).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(content().bytes("原件".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void changedPayloadConflictsAndAnotherUploaderHasAnIndependentReceipt() throws Exception {
        String token = login("admin");
        UUID key = UUID.randomUUID();
        String filename = key + ".txt";
        long id = id(upload(token, key, filename, "原件", "OTHER"));
        upload(token, key, filename, "替换", "OTHER").andExpect(status().isConflict());
        upload(token, key, filename, "原件", "ARTICLE").andExpect(status().isConflict());
        upload(token, key, "另一文件.txt", "原件", "OTHER").andExpect(status().isConflict());
        assertThat(id(upload(login("staff"), key, filename, "他的文件", "OTHER"))).isNotEqualTo(id);
    }

    private ResultActions upload(String token, UUID key, String filename, String content, String bizType)
            throws Exception {
        return upload(token, key, new MockMultipartFile(
                "file", filename, "text/plain", content.getBytes(StandardCharsets.UTF_8)), bizType);
    }

    private ResultActions upload(String token, UUID key, MockMultipartFile file, String bizType) throws Exception {
        return mvc.perform(multipart("/api/files/upload")
                .file(file)
                .param("uploadRequestId", key.toString()).param("bizType", bizType)
                .header("Authorization", token));
    }

    private MockMultipartFile synchronizedFile(String filename, CyclicBarrier staged) {
        return new MockMultipartFile("file", filename, "text/plain", "原件".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void transferTo(Path dest) throws IOException {
                super.transferTo(dest);
                // Force both contenders past the lookup and onto disk before either tries to insert its receipt.
                try {
                    staged.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IOException(error);
                } catch (BrokenBarrierException | TimeoutException error) {
                    throw new IOException(error);
                }
            }
        };
    }

    private long id(ResultActions upload) throws Exception {
        return JSON.readTree(upload.andExpect(status().isOk()).andExpect(jsonPath("$.data.id").isNumber())
                .andExpect(jsonPath("$.data.uploadRequestId").doesNotExist())
                .andExpect(jsonPath("$.data.uploadRequestHash").doesNotExist())
                .andReturn().getResponse().getContentAsByteArray()).path("data").path("id").asLong();
    }

    private String login(String username) throws Exception {
        return "Bearer " + JSON.readTree(mvc.perform(post("/api/auth/login")
                .with(request -> { request.setRemoteAddr("198.51.100.23"); return request; })
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"username":"%s","password":"123456"}
                        """.formatted(username))).andExpect(jsonPath("$.data.token").isString())
                .andReturn().getResponse().getContentAsByteArray()).path("data").path("token").asText();
    }
}

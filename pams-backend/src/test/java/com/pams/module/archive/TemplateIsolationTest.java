package com.pams.module.archive;

import com.pams.common.BizException;
import com.pams.common.OrgContext;
import com.pams.module.archive.dto.TemplateRequest;
import com.pams.module.archive.entity.FileRecord;
import com.pams.module.archive.repository.FileRecordRepository;
import com.pams.module.archive.repository.TemplateAssetRepository;
import com.pams.module.archive.service.TemplateService;
import com.pams.security.LoginUser;
import com.pams.support.PostgresqlAcceptanceDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Each call gets its own transaction so switching OrgContext opens a new tenant session.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TemplateIsolationTest {
    @Autowired TemplateService service;
    @Autowired TemplateAssetRepository templates;
    @Autowired FileRecordRepository files;
    @Autowired MockMvc mvc;
    private final List<Map.Entry<Long, Long>> templateIds = new ArrayList<>();
    private final List<Map.Entry<Long, Long>> fileIds = new ArrayList<>();

    @DynamicPropertySource
    static void optionalPostgres(DynamicPropertyRegistry registry) {
        PostgresqlAcceptanceDatabase.registerIfRequested(registry);
    }

    @AfterEach
    void cleanup() {
        for (var item : templateIds) {
            OrgContext.set(item.getKey());
            templates.deleteById(item.getValue());
        }
        for (var item : fileIds) {
            OrgContext.set(item.getKey());
            files.deleteById(item.getValue());
        }
        OrgContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void asOrg(long org, String... permissions) {
        OrgContext.set(org);
        var user = new LoginUser(90001L, "template-test", "Test", "DIRECTOR", 4, null, null, org);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                user, null, java.util.Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toList()));
    }

    private TemplateRequest request(Long fileId) {
        var req = new TemplateRequest();
        req.setName("Isolation fixture");
        req.setCategory("OTHER");
        req.setFileId(fileId);
        return req;
    }

    private long create(Long fileId) {
        var template = service.create(90001L, request(fileId));
        templateIds.add(Map.entry(OrgContext.get(), template.getId()));
        assertThat(template.getOrgId()).isEqualTo(OrgContext.get());
        return template.getId();
    }

    private long file(String type) {
        var file = new FileRecord();
        file.setFilename("template-test.txt");
        file.setStoredName("template-test.txt");
        file.setPath("/template-test-" + java.util.UUID.randomUUID());
        file.setUploaderId(90001L);
        file.setBizType(type);
        long id = files.save(file).getId();
        fileIds.add(Map.entry(OrgContext.get(), id));
        return id;
    }

    @Test
    void crossOrgCannotListReadUpdateOrDelete() {
        asOrg(2);
        long id = create(null);
        asOrg(1);
        assertThat(templates.findById(id)).isEmpty();
        assertThat(service.list(null)).noneMatch(row -> row.get("id").equals(id));
        assertThat(service.list("OTHER")).noneMatch(row -> row.get("id").equals(id));
        assertThatThrownBy(() -> service.getEntity(id)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.update(id, request(null))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(BizException.class);
        asOrg(2);
        assertThat(service.getEntity(id).getName()).isEqualTo("Isolation fixture");
    }

    @Test
    void readableAttachmentAndOwnOrgCrudStillWork() {
        asOrg(1, "file:view");
        long file = file("OTHER");
        long id = create(file);
        assertThat(service.list("OTHER")).anySatisfy(row -> {
            assertThat(row.get("id")).isEqualTo(id);
            assertThat(row.get("originFilename")).isEqualTo("template-test.txt");
        });
        var update = request(null);
        update.setName("Updated");
        service.update(id, update);
        assertThat(service.getEntity(id).getName()).isEqualTo("Updated");
        assertThat(service.getEntity(id).getFileId()).isNull();
        service.delete(id);
        assertThatThrownBy(() -> service.getEntity(id)).isInstanceOf(BizException.class);
    }

    @Test
    void foreignAndMissingFilesCannotBeReferencedOnCreateOrUpdate() {
        asOrg(2, "file:view");
        long foreign = file("OTHER");
        asOrg(1, "file:view", "file:org:read", "file:sensitive:read");
        long id = create(null);
        for (long file : new long[]{foreign, Long.MAX_VALUE}) {
            assertThatThrownBy(() -> service.create(90001L, request(file))).isInstanceOf(BizException.class);
            assertThatThrownBy(() -> service.update(id, request(file))).isInstanceOf(BizException.class);
        }
        assertThat(service.getEntity(id).getFileId()).isNull();
    }

    @Test
    void ownSensitiveFileRequiresReadPermission() {
        asOrg(1, "file:view");
        long file = file("ROSTER");
        assertThatThrownBy(() -> service.create(90001L, request(file))).isInstanceOf(BizException.class);
        asOrg(1, "file:view", "file:sensitive:read");
        create(file);
    }

    @Test
    void httpEndpointsRejectCrossOrgChangesAndReferences() throws Exception {
        asOrg(2, "file:view");
        long id = create(null);
        long foreignFile = file("OTHER");
        OrgContext.clear();
        SecurityContextHolder.clearContext();
        String login = mvc.perform(post("/api/auth/login").contentType("application/json")
                        .content("{\"username\":\"admin\",\"password\":\"123456\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.token").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String bearer = "Bearer " + login.split("\"token\":\"")[1].split("\"")[0];
        mvc.perform(get("/api/templates").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id == " + id + ")]").isEmpty());
        mvc.perform(put("/api/templates/" + id).header("Authorization", bearer)
                        .contentType("application/json").content("{\"name\":\"X\",\"category\":\"OTHER\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(2402));
        mvc.perform(delete("/api/templates/" + id).header("Authorization", bearer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(2402));
        mvc.perform(post("/api/templates").header("Authorization", bearer)
                        .contentType("application/json").content("{\"name\":\"X\",\"category\":\"OTHER\",\"fileId\":" + foreignFile + "}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(4001));
    }

    @Test
    void missingOrgContextIsRejectedEvenWithoutAttachment() {
        asOrg(1);
        long id = create(null);
        OrgContext.clear();
        assertThatThrownBy(() -> service.list(null)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.getEntity(id)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.create(90001L, request(null))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.update(id, request(null))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(BizException.class);
    }
}

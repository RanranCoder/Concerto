package com.pams.module.activity;

import com.pams.common.OrgContext;
import com.pams.security.LoginUser;
import com.pams.support.PostgresqlAcceptanceDatabase;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PlanHandoffTest {
    @Autowired JdbcTemplate db;
    @Autowired EntityManager entities;
    @Autowired MockMvc mvc;
    private long manager, author, recipient, activity, historical, current;

    @DynamicPropertySource
    static void optionalPostgres(DynamicPropertyRegistry registry) {
        PostgresqlAcceptanceDatabase.registerIfRequested(registry);
    }

    @BeforeEach
    void createChain() {
        OrgContext.set(1L);
        manager = id("zhuren");
        author = id("orgleader");
        recipient = id("secleader");
        db.update("UPDATE organization SET owner_user_id=? WHERE id=1", manager);
        String name = "交接验收-" + UUID.randomUUID();
        db.update("INSERT INTO activity(name,type,status,org_id,deleted,created_by) VALUES (?,'OTHER','ASSIGNED',1,0,?)", name, author);
        activity = db.queryForObject("SELECT id FROM activity WHERE name=?", Long.class, name);
        db.update("INSERT INTO activity_plan(activity_id,version,status,org_id,owner_id,submitter_id,revision) VALUES (?,1,'APPROVED',1,?,?,0)",
                activity, author, author);
        db.update("INSERT INTO activity_plan(activity_id,version,status,org_id,revision) VALUES (?,2,'DRAFT',1,0)", activity);
        historical = db.queryForObject("SELECT id FROM activity_plan WHERE activity_id=? AND version=1", Long.class, activity);
        current = db.queryForObject("SELECT id FROM activity_plan WHERE activity_id=? AND version=2", Long.class, activity);
        db.update("INSERT INTO activity_plan_review(plan_id,reviewer_id,name,approved) VALUES (?,?,?,TRUE)",
                historical, id("teacher"), "历史审核人");
    }

    @AfterEach
    void clearOrganization() {
        OrgContext.clear();
    }

    @Test
    void managerTransfersWholeChainAfterAuthorIsDisabled() throws Exception {
        db.update("UPDATE sys_user SET status=0 WHERE id=?", author);
        inOrg(get("/api/plans/ownership").param("activityId", Long.toString(activity))
                        .with(authentication(actor(manager, "org:manage"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recipients[?(@.id == " + recipient + ")]").isNotEmpty())
                .andExpect(jsonPath("$.data.recipients[?(@.id == " + author + ")]").isEmpty());

        inOrg(handoff(recipient).with(authentication(actor(manager, "org:manage"))))
                .andExpect(status().isOk());
        entities.flush();
        entities.clear();
        assertThat(db.queryForList("SELECT managing_owner_id FROM activity_plan WHERE activity_id=? ORDER BY version", Long.class, activity))
                .containsExactly(recipient, recipient);
        assertThat(db.queryForList("SELECT owner_id FROM activity_plan WHERE activity_id=? ORDER BY version", Long.class, activity))
                .containsExactly(author, author);
        assertThat(db.queryForObject("SELECT submitter_id FROM activity_plan WHERE id=?", Long.class, historical)).isEqualTo(author);
        assertThat(db.queryForObject("SELECT approved FROM activity_plan_review WHERE plan_id=?", Boolean.class, historical)).isTrue();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM org_audit_log WHERE org_id=1 AND action='PLAN_HANDOFF' AND actor_id=? AND target_id=?",
                Integer.class, manager, activity)).isEqualTo(1);

        inOrg(handoff(recipient).with(authentication(actor(manager, "org:manage"))))
                .andExpect(status().isConflict());
        inOrg(get("/api/plans/{id}", current).with(authentication(actor(author, "activity:view", "plan:view"))))
                .andExpect(status().isForbidden());
        inOrg(put("/api/plans/{id}", current).with(authentication(actor(recipient, "activity:view", "plan:view", "plan:edit")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"activityId\":" + activity + ",\"content\":\"接收后编辑\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void refusesAStaleManagerCapabilityAndAForeignOrPendingReviewerRecipient() throws Exception {
        inOrg(handoff(recipient).with(authentication(actor(author, "org:manage"))))
                .andExpect(status().isForbidden());
        db.update("UPDATE activity_plan SET status='PENDING' WHERE id=?", current);
        db.update("INSERT INTO activity_plan_review(plan_id,reviewer_id,name) VALUES (?,?,?)",
                current, recipient, "当前审核人");
        inOrg(handoff(recipient).with(authentication(actor(manager, "org:manage"))))
                .andExpect(status().isForbidden());
        db.update("DELETE FROM activity_plan_review WHERE plan_id=?", current);
        db.update("UPDATE sys_user SET org_id=2 WHERE id=?", recipient);
        entities.clear();
        inOrg(handoff(recipient).with(authentication(actor(manager, "org:manage"))))
                .andExpect(status().isForbidden());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM activity_plan WHERE activity_id=? AND managing_owner_id IS NOT NULL",
                Integer.class, activity)).isZero();
    }

    private long id(String username) {
        return db.queryForObject("SELECT id FROM sys_user WHERE username=?", Long.class, username);
    }

    private org.springframework.test.web.servlet.ResultActions inOrg(
            org.springframework.test.web.servlet.RequestBuilder request) throws Exception {
        OrgContext.set(1L);
        return mvc.perform(request);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder handoff(long user) {
        return put("/api/plans/ownership").param("activityId", Long.toString(activity))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedPlanId\":" + current + ",\"expectedRevision\":0,\"recipientId\":" + user + "}");
    }

    private static UsernamePasswordAuthenticationToken actor(long user, String... permissions) {
        var principal = new LoginUser(user, "fixture", "验收成员", "DIRECTOR", 4, null, null, 1L);
        return new UsernamePasswordAuthenticationToken(principal, null,
                Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toList());
    }
}

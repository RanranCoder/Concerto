package com.pams.module.agent.orchestration;

import com.pams.common.BizException;
import com.pams.common.OrgContext;
import com.pams.module.agent.entity.AgentBenchmark;
import com.pams.module.agent.repository.AgentBenchmarkRepository;
import com.pams.security.LoginUser;
import com.pams.support.PostgresqlAcceptanceDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BenchmarkIsolationTest {
    @Autowired AgentBenchmarkRepository repository;
    @Autowired MockMvc mvc;
    private final List<Map.Entry<Long, Long>> created = new ArrayList<>();

    @DynamicPropertySource
    static void optionalPostgres(DynamicPropertyRegistry registry) {
        PostgresqlAcceptanceDatabase.registerIfRequested(registry);
    }

    @AfterEach
    void cleanup() {
        for (var row : created) {
            OrgContext.set(row.getKey());
            repository.deleteById(row.getValue());
        }
        OrgContext.clear();
    }

    private long row(long org, String batch) {
        OrgContext.set(org);
        var row = new AgentBenchmark();
        row.setBatchId(batch);
        row.setTaskCode("ISOLATION");
        row.setTaskText("Tenant regression fixture");
        row.setArm("SINGLE");
        row.setMode("SINGLE");
        row.setStatus("SUCCESS");
        var saved = repository.save(row);
        created.add(Map.entry(org, saved.getId()));
        assertThat(saved.getOrgId()).isEqualTo(org);
        return saved.getId();
    }

    @Test
    void recentBatchAndIdQueriesAreIsolatedIncludingSharedBatchNames() {
        String batch = UUID.randomUUID().toString();
        long a = row(1, batch);
        long b = row(2, batch);
        for (long org : new long[]{1, 2}) {
            OrgContext.set(org);
            long own = org == 1 ? a : b;
            long other = org == 1 ? b : a;
            assertThat(repository.findTop200ByOrderByIdDesc()).extracting(AgentBenchmark::getId)
                    .contains(own).doesNotContain(other);
            assertThat(repository.findByBatchIdOrderByIdAsc(batch)).extracting(AgentBenchmark::getId)
                    .containsExactly(own);
            assertThat(repository.findById(other)).isEmpty();
        }
    }

    @Test
    void missingOrgCannotReadBusinessResults() {
        OrgContext.clear();
        assertThatThrownBy(repository::findTop200ByOrderByIdDesc).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> repository.findByBatchIdOrderByIdAsc("missing"))
                .isInstanceOf(BizException.class);
    }

    @Test
    void resultsEndpointDoesNotExposeOtherOrganizations() throws Exception {
        String batch = UUID.randomUUID().toString();
        long a = row(1, batch);
        long b = row(2, batch);
        // Governance permission is independent of the business ADMIN role.
        OrgContext.set(1L);
        var user = new LoginUser(90001L, "audit-fixture", "Test", "DIRECTOR", 4, null, null, 1L);
        var auth = new UsernamePasswordAuthenticationToken(user, null,
                List.of(new SimpleGrantedAuthority("org:audit:view")));
        mvc.perform(get("/api/agent/bench/results").with(authentication(auth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id == " + a + ")]").isNotEmpty())
                .andExpect(jsonPath("$.data[?(@.id == " + b + ")]").isEmpty());
        OrgContext.set(1L);
        var unauthorized = new UsernamePasswordAuthenticationToken(user, null, List.of());
        mvc.perform(get("/api/agent/bench/results").with(authentication(unauthorized)))
                .andExpect(status().isForbidden());
    }
}

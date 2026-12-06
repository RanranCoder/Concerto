package com.pams.module.knowledge.snapshot;

import com.pams.common.OrgContext;
import com.pams.module.activity.entity.Activity;
import com.pams.module.activity.entity.ActivityStatus;
import com.pams.module.activity.repository.ActivityRepository;
import com.pams.module.knowledge.repository.KbChunkRepository;
import com.pams.module.knowledge.repository.KbSnapshotRepository;
import com.pams.module.knowledge.source.SnapshotSource;
import com.pams.module.org.entity.Organization;
import com.pams.module.org.repository.OrganizationRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest
@ActiveProfiles("test")
class SnapshotTenantIntegrationTest {
    @MockitoBean SnapshotSpecRegistry registry;
    @Autowired SnapshotGenerator generator;
    @Autowired ActivityRepository activities;
    @Autowired KbSnapshotRepository snapshots;
    @Autowired KbChunkRepository chunks;
    @Autowired JdbcTemplate db;
    private final List<Map.Entry<Long, Long>> activityIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        // Native SQL deliberately includes the narrowly scoped fixture selector; no tenant fallback.
        db.update("delete from kb_chunk where source_type=? and source_id in "
                + "(select id from kb_snapshot where spec_code in ('isolation_first','isolation_second'))",
                SnapshotSource.SOURCE_TYPE);
        db.update("delete from kb_snapshot where spec_code in ('isolation_first','isolation_second')");
        for (var entry : activityIds) {
            OrgContext.set(entry.getKey());
            activities.deleteById(entry.getValue());
        }
        OrgContext.clear();
    }

    private void activity(long org) {
        OrgContext.set(org);
        var row = new Activity();
        row.setName("snapshot-isolation-org-" + org);
        row.setType("OTHER");
        row.setStatus(ActivityStatus.ASSIGNED);
        row.setStartDate(LocalDate.now());
        row.setDeleted(0);
        activityIds.add(Map.entry(org, activities.save(row).getId()));
    }

    private SnapshotSpec spec(String code, boolean failFirstOrg) {
        return new SnapshotSpec(code, "Tenant regression fixture", "GLOBAL", "%s isolation", "ALL",
                null, "/activities", "test", () -> List.of(SnapshotSpec.ScopeRef.global()), id -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    if (failFirstOrg && Long.valueOf(1).equals(OrgContext.get())) {
                        throw new IllegalStateException("injected organization failure");
                    }
                    var names = activities.findAll().stream().map(Activity::getName)
                            .filter(name -> name.startsWith("snapshot-isolation-org-")).toList();
                    return "Organization " + OrgContext.get() + ": " + String.join(",", names);
                });
    }

    private SnapshotGenerationTask task() {
        var organizations = mock(OrganizationRepository.class);
        var a = new Organization(); a.setId(1L);
        var b = new Organization(); b.setId(2L);
        when(organizations.findByStatusOrderByIdAsc(1)).thenReturn(List.of(a, b));
        assertThat(AopUtils.isAopProxy(generator)).isTrue();
        return new SnapshotGenerationTask(organizations, generator);
    }

    @Test
    void bothOrganizationsGetOwnSnapshotsAndChunksAndCallerContextIsRestored() {
        activity(1); activity(2);
        when(registry.enabledForCurrentOrg()).thenReturn(List.of(spec("isolation_first", false)));
        OrgContext.set(77L);
        task().dailyGenerate();
        assertThat(OrgContext.get()).isEqualTo(77L);
        for (long org : new long[]{1, 2}) {
            OrgContext.set(org);
            var own = snapshots.findAll().stream().filter(s -> "isolation_first".equals(s.getSpecCode())).toList();
            assertThat(own).hasSize(1);
            var snapshot = own.getFirst();
            assertThatThrownBy(() -> db.update("insert into kb_snapshot "
                    + "(org_id,spec_code,title,content,as_of,scope_type,scope_id) "
                    + "select org_id,spec_code,title,content,as_of,scope_type,scope_id from kb_snapshot where id=?",
                    snapshot.getId())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(snapshot.getOrgId()).isEqualTo(org);
            assertThat(snapshot.getContent()).contains("snapshot-isolation-org-" + org)
                    .doesNotContain("snapshot-isolation-org-" + (org == 1 ? 2 : 1));
            var indexed = chunks.findBySourceTypeAndSourceIdOrderBySeqAsc(SnapshotSource.SOURCE_TYPE, snapshot.getId());
            assertThat(indexed).isNotEmpty().allSatisfy(chunk -> assertThat(chunk.getOrgId()).isEqualTo(org));
        }
        assertThat(db.queryForObject("select count(*) from kb_chunk c join kb_snapshot s on c.source_id=s.id "
                + "where c.source_type=? and s.spec_code='isolation_first' and c.org_id<>s.org_id",
                Long.class, SnapshotSource.SOURCE_TYPE)).isZero();
    }

    @Test
    void failedOrganizationRollsBackWithoutPoisoningNextTenantOrLeavingContext() {
        activity(1); activity(2);
        when(registry.enabledForCurrentOrg()).thenReturn(List.of(
                spec("isolation_first", false), spec("isolation_second", true)));
        OrgContext.clear();
        task().dailyGenerate();
        assertThat(OrgContext.get()).isNull();
        assertThat(db.queryForObject("select count(*) from kb_snapshot where org_id=1 "
                + "and spec_code in ('isolation_first','isolation_second')", Long.class)).isZero();
        assertThat(db.queryForObject("select count(*) from kb_snapshot where org_id=2 "
                + "and spec_code in ('isolation_first','isolation_second')", Long.class)).isEqualTo(2);
        assertThat(db.queryForObject("select count(*) from kb_chunk where org_id=1 and source_type=? "
                + "and content like '%snapshot-isolation-org-%'", Long.class, SnapshotSource.SOURCE_TYPE)).isZero();
    }
}

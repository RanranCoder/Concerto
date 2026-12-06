package com.pams.module.knowledge.snapshot;

import com.pams.common.OrgContext;
import com.pams.module.org.repository.OrganizationRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Enumerate tenants outside the generator transaction so each organization gets its own session. */
@Slf4j
@Component
public class SnapshotGenerationTask {
    private final OrganizationRepository organizations;
    private final SnapshotGenerator generator;

    public SnapshotGenerationTask(OrganizationRepository organizations, SnapshotGenerator generator) {
        this.organizations = organizations;
        this.generator = generator;
    }

    /** Daily at 03:10, before the 03:40 index rebuild; the cron configuration stays compatible. */
    @Scheduled(cron = "${pams.agent.kb.snapshot-cron:0 10 3 * * ?}")
    public void dailyGenerate() {
        Long previous = OrgContext.get();
        try {
            for (var organization : organizations.findByStatusOrderByIdAsc(1)) {
                OrgContext.set(organization.getId());
                try {
                    // Cross-bean call enters Spring's transaction proxy after selecting the tenant.
                    var report = generator.generateAll();
                    log.info("知识库事实快照每日生成完成 org={} report={}", organization.getId(), report);
                } catch (Exception e) {
                    log.error("知识库事实快照每日生成失败 org={}", organization.getId(), e);
                } finally {
                    OrgContext.clear();
                }
            }
        } finally {
            if (previous == null) OrgContext.clear();
            else OrgContext.set(previous);
        }
    }
}

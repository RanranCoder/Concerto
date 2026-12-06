package com.pams.module.agent.repository;

import com.pams.module.agent.entity.AgentBenchmark;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AgentBenchmarkRepository extends JpaRepository<AgentBenchmark, Long> {

    default List<AgentBenchmark> findByBatchIdOrderByIdAsc(String batchId) {
        return findByOrgIdAndBatchIdOrderByIdAsc(requireOrg(), batchId);
    }

    default List<AgentBenchmark> findTop200ByOrderByIdDesc() {
        return findTop200ByOrgIdOrderByIdDesc(requireOrg());
    }

    List<AgentBenchmark> findByOrgIdAndBatchIdOrderByIdAsc(Long orgId, String batchId);

    List<AgentBenchmark> findTop200ByOrgIdOrderByIdDesc(Long orgId);

    private static Long requireOrg() {
        Long orgId = com.pams.common.OrgContext.get();
        if (orgId == null) throw new com.pams.common.BizException(403, "缺少组织上下文");
        return orgId;
    }
}

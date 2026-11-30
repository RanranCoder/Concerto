package com.pams.module.agent.provider;

import com.pams.common.OrgContext;
import com.pams.config.PythonCollaborationGrpc;
import com.pams.module.agent.llm.LlmProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Snapshot once per server-generated stream; all specialists and compactions share it. */
@Component
public class TaskProviderRegistry {
    private final AgentProviderService configs;
    private final LlmProvider deployment;
    private record Snapshot(long org, LlmProvider provider) {}
    private final ConcurrentHashMap<String,Snapshot> active = new ConcurrentHashMap<>();
    private List<Long> collaborationOrganizations = List.of();
    private PythonCollaborationGrpc collaborationInference;
    public TaskProviderRegistry(AgentProviderService configs, LlmProvider primaryProvider) { this.configs = configs; this.deployment = primaryProvider; }

    @Autowired
    void collaborationRouting(@Value("${pams.agent.python.collab-org-ids:}") List<Long> organizations,
                              @Value("${pams.agent.python.export-credentials:false}") boolean exportCredentials,
                              Optional<PythonCollaborationGrpc> inference) {
        if (!organizations.isEmpty() && (!exportCredentials || inference.isEmpty()))
            throw new IllegalStateException("Python collaboration requires its gRPC service and credential export");
        collaborationOrganizations = List.copyOf(organizations);
        collaborationInference = inference.orElse(null);
    }
    public LlmProvider begin(String stream, long org) {
        if (stream == null) return configs.resolve(org, deployment);
        var snapshot = active.computeIfAbsent(stream, k -> new Snapshot(org, configs.resolve(org, deployment, stream)));
        if (snapshot.org != org) throw new com.pams.common.BizException(403, "任务组织不一致");
        return snapshot.provider;
    }
    public LlmProvider get(String stream) {
        var snapshot = stream == null ? null : active.get(stream);
        if (snapshot != null) return snapshot.provider;
        Long org = OrgContext.get();
        if (org == null) throw new IllegalStateException("模型调用缺少任务组织上下文");
        return begin(stream, org);
    }

    public LlmProvider collaboration(String stream) {
        Long org = OrgContext.get();
        if (stream == null || org == null || !collaborationOrganizations.contains(org)) return null;
        var binding = configs.taskBinding(stream, org);
        if (binding == null) {
            begin(stream, org);
            binding = configs.taskBinding(stream, org);
        }
        return binding == null || binding.provider() == null ? null
                : configs.collaborationProvider(org, binding.provider(), collaborationInference);
    }
    public void release(String stream) { if (stream != null) active.remove(stream); }
}

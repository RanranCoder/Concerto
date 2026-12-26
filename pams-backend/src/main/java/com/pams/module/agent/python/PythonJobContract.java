package com.pams.module.agent.python;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.pams.module.agent.provider.AgentProviderService.WorkerModelConnection;
import com.pams.module.agent.llm.LlmProvider.ChatMessage;

public final class PythonJobContract {
    private PythonJobContract() {}

    public static final String STUB_TYPE = "agent.chat.stub";
    public static final String MODEL_TYPE = "agent.chat.model";

    public record Delivery(UUID event_id, UUID job_id, long dispatch_version, long org_id,
                           String type, int schema_version, UUID trace_id) {
        public boolean supported() {
            return event_id != null && job_id != null && trace_id != null && dispatch_version > 0
                    && org_id > 0 && ((schema_version == 1 && STUB_TYPE.equals(type))
                    || (schema_version == 2 && MODEL_TYPE.equals(type)));
        }
    }

    public record LeaseProof(UUID event_id, long dispatch_version, long org_id, int attempt, UUID lease_token) {
        @Override public String toString() { return "LeaseProof[attempt=" + attempt + "]"; }
    }
    public record Lease(int attempt, UUID lease_token, int input_version, String prompt, int renew_after_seconds) {
        @Override public String toString() { return "Lease[attempt=" + attempt + "]"; }
    }
    public record Completion(LeaseProof lease, String status, String reply) {
        @Override public String toString() { return "Completion[status=" + status + "]"; }
    }

    public record ModelInput(LeaseProof lease, String summary) {
        @Override public String toString() { return "ModelInput[redacted]"; }
    }
    public record ContextMessage(String role, String content) {
        @Override public String toString() { return "ContextMessage[role=" + role + "]"; }
    }
    public record ToolSpec(String name, String description, Map<String, Object> parameters) {}
    public record ModelTurn(WorkerModelConnection connection, List<ContextMessage> history, String summary,
                            List<ToolSpec> tools,
                            @com.fasterxml.jackson.annotation.JsonIgnore int contextBytes,
                            @com.fasterxml.jackson.annotation.JsonIgnore boolean allowAnswerProgress) {
        @Override public String toString() { return "ModelTurn[redacted]"; }
    }
    public record KnowledgeTurn(WorkerModelConnection connection, List<ChatMessage> messages) {
        @Override public String toString() { return "KnowledgeTurn[redacted]"; }
    }
    public record ToolCall(LeaseProof lease, String name, Map<String, Object> arguments) {
        @Override public String toString() { return "ToolCall[name=" + name + "]"; }
    }
    public record ToolOutput(String content, boolean waiting) {
        public ToolOutput(String content) { this(content, false); }
        @Override public String toString() { return "ToolOutput[redacted]"; }
    }
    public record RpcToolOutput(String content, String state, Long actionId,
                                com.pams.module.agent.service.AgentMaterialReadService.Source material) {
        public RpcToolOutput(String content) { this(content, "RETURNED", null, null); }
        @Override public String toString() { return "RpcToolOutput[state=" + state + "]"; }
    }
    public record Continuation(String requestId, String streamId, long conversationId) {}
}

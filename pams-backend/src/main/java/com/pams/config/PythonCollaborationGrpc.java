package com.pams.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.ByteString;
import com.pams.contracts.agent.v1.CollaborationInferenceServiceGrpc;
import com.pams.contracts.agent.v1.InferRequest;
import com.pams.contracts.agent.v1.CollabGoal;
import com.pams.contracts.agent.v1.CollabPlan;
import com.pams.contracts.agent.v1.CollabSnapshot;
import com.pams.contracts.agent.v1.CollabDecision;
import com.pams.contracts.agent.v1.ModelConnection;
import com.pams.contracts.agent.v1.ModelProtocol;
import com.pams.module.agent.llm.LlmCancellation;
import com.pams.module.agent.provider.AgentProviderService.WorkerModelConnection;
import io.grpc.Context;
import io.grpc.Grpc;
import io.grpc.ManagedChannel;
import io.grpc.StatusRuntimeException;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "pams.agent.python.collab-grpc-enabled", havingValue = "true")
public class PythonCollaborationGrpc {
    private static final int BODY_LIMIT = 2 * 1024 * 1024;
    private final ManagedChannel channel;
    private final CollaborationInferenceServiceGrpc.CollaborationInferenceServiceBlockingStub stub;
    private final ObjectMapper json = new ObjectMapper();
    private final int deadlineMs;

    public PythonCollaborationGrpc(@Value("${pams.agent.python.collab-grpc-url}") URI endpoint,
                                   @Value("${pams.agent.python.collab-grpc-token}") String token,
                                   @Value("${pams.agent.python.collab-grpc-ca}") String ca,
                                   @Value("${pams.agent.timeout-ms:30000}") int deadlineMs) throws IOException {
        channel = Grpc.newChannelBuilderForAddress(endpoint.getHost(), endpoint.getPort(),
                        PythonComputeGrpc.tls(endpoint, token, ca))
                .disableServiceConfigLookUp().disableRetry().maxInboundMessageSize(BODY_LIMIT + 1024).build();
        stub = CollaborationInferenceServiceGrpc.newBlockingStub(channel)
                .withCallCredentials(PythonComputeGrpc.bearer(token));
        this.deadlineMs = Math.max(1, deadlineMs);
    }

    public CollabPlan plan(CollabGoal goal) {
        return stub.withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS).plan(goal);
    }

    public CollabDecision advance(CollabSnapshot snapshot) {
        return stub.withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS).advance(snapshot);
    }

    public JsonNode infer(WorkerModelConnection model, ObjectNode body) {
        var credential = model.credential();
        var protocol = switch (credential.protocol()) {
            case "openai_responses" -> ModelProtocol.MODEL_PROTOCOL_RESPONSES;
            case "openai_chat_completions" -> ModelProtocol.MODEL_PROTOCOL_CHAT_COMPLETIONS;
            default -> throw new IllegalArgumentException("不支持的专家模型协议");
        };
        ByteString input = ByteString.copyFromUtf8(body.toString());
        if (input.size() > BODY_LIMIT) throw new IllegalArgumentException("专家模型输入超出大小限制");
        var request = InferRequest.newBuilder().setConnection(ModelConnection.newBuilder().setProtocol(protocol)
                .setBaseUrl(credential.base_url()).setModel(credential.model()).setApiKey(credential.api_key())
                .addAllAddresses(model.addresses().stream().limit(4).toList())).setRequestJson(input).build();
        try (var call = Context.current().withCancellation()) {
            LlmCancellation.onCancel(call::close);
            var previous = call.attach();
            try {
                var response = stub.withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS).infer(request);
                var result = json.readTree(response.getResponseJson().newInput());
                if (result == null || !result.isObject()) throw new IllegalStateException("专家模型响应无效");
                return result;
            } finally {
                call.detach(previous);
            }
        } catch (StatusRuntimeException e) {
            LlmCancellation.check();
            throw new IllegalStateException("专家模型 gRPC 调用失败（" + e.getStatus().getCode() + "）");
        } catch (IOException e) {
            throw new IllegalStateException("专家模型响应无效");
        }
    }

    @PreDestroy
    public void close() {
        channel.shutdownNow();
    }
}

package com.pams.module.agent.python;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.ByteString;
import com.google.protobuf.MessageLite;
import com.pams.common.BizException;
import com.pams.common.OrgContext;
import com.pams.contracts.agent.v1.*;
import com.pams.module.agent.python.PythonJobContract.Completion;
import com.pams.module.agent.python.PythonJobContract.Delivery;
import com.pams.module.agent.python.PythonJobContract.LeaseProof;
import com.pams.module.agent.python.PythonJobContract.ModelInput;
import com.pams.module.agent.python.PythonJobContract.ToolCall;
import com.pams.module.agent.provider.AgentProviderService.WorkerModelConnection;
import io.grpc.stub.StreamObserver;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;

import static com.pams.config.PythonWorkerGrpc.reply;
import static com.pams.config.PythonWorkerGrpc.uuid;

@Component
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = {"pams.worker.grpc.enabled", "pams.agent.python.enabled"}, havingValue = "true")
class AgentWorkerGrpc extends AgentWorkerServiceGrpc.AgentWorkerServiceImplBase {
    private final PythonAgentJobs jobs;
    private final ObjectMapper json = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    AgentWorkerGrpc(PythonAgentJobs jobs) {
        this.jobs = jobs;
        jobs.requireWorkerRpcSchema();
    }

    @Override
    public void claimJob(ClaimJobRequest request, StreamObserver<ClaimJobResponse> observer) {
        reply(observer, () -> {
            var id = uuid(request.getJobId());
            var event = uuid(request.getEventId());
            String type = switch (request.getKind()) {
                case JOB_KIND_RULE -> PythonJobContract.STUB_TYPE;
                case JOB_KIND_MODEL -> PythonJobContract.MODEL_TYPE;
                default -> throw new IllegalArgumentException("Invalid job kind");
            };
            var lease = jobs.claim(id, new Delivery(event, id, request.getDispatchVersion(), request.getOrgId(),
                    type, request.getDispatchSchemaVersion(), uuid(request.getTraceId())), request.getKnowledgeAnswer());
            if (lease == null) return ClaimJobResponse.getDefaultInstance();
            return ClaimJobResponse.newBuilder()
                    .setLease(AgentLease.newBuilder().setJobId(id.toString()).setEventId(event.toString())
                            .setDispatchVersion(request.getDispatchVersion()).setAttempt(lease.attempt())
                            .setLeaseToken(lease.lease_token().toString()))
                    .setInputVersion(lease.input_version()).setPrompt(lease.prompt())
                    .setRenewAfterSeconds(lease.renew_after_seconds()).build();
        });
    }

    @Override
    public void renewLease(RenewLeaseRequest request, StreamObserver<RenewLeaseResponse> observer) {
        withLease(request.getLease(), observer, (id, proof) -> {
            if (!jobs.renew(id, proof)) throw fenced();
            return RenewLeaseResponse.getDefaultInstance();
        });
    }

    @Override
    public void reportProgress(ReportProgressRequest request, StreamObserver<ReportProgressResponse> observer) {
        withLease(request.getLease(), observer, (id, proof) -> {
            boolean accepted = request.hasTurnId()
                    ? jobs.answerProgress(id, proof, uuid(request.getTurnId()), request.getAnswerPrefix())
                    : jobs.progress(id, proof);
            if (!accepted) throw fenced();
            return ReportProgressResponse.getDefaultInstance();
        });
    }

    @Override
    public void getModelConnection(GetModelConnectionRequest request, StreamObserver<GetModelConnectionResponse> observer) {
        withLease(request.getLease(), observer, (id, proof) -> {
            var connection = jobs.modelConnection(id, proof);
            if (connection == null) throw fenced();
            return GetModelConnectionResponse.newBuilder().setConnection(wireConnection(connection)).build();
        });
    }

    private static ModelConnection wireConnection(WorkerModelConnection connection) {
        var credential = connection.credential();
        var protocol = switch (credential.protocol()) {
            case "openai_responses" -> ModelProtocol.MODEL_PROTOCOL_RESPONSES;
            case "openai_chat_completions" -> ModelProtocol.MODEL_PROTOCOL_CHAT_COMPLETIONS;
            default -> throw new IllegalStateException("Unsupported model protocol");
        };
        return ModelConnection.newBuilder().setProtocol(protocol).setBaseUrl(credential.base_url())
                .setModel(credential.model()).setApiKey(credential.api_key())
                .addAllAddresses(connection.addresses()).build();
    }

    @Override
    public void listTools(ListToolsRequest request, StreamObserver<ListToolsResponse> observer) {
        withLease(request.getLease(), observer, (id, proof) -> {
            var tools = jobs.workerTools(id, proof);
            if (tools == null) throw fenced();
            var response = ListToolsResponse.newBuilder();
            for (var spec : tools) {
                try {
                    response.addTools(ToolSpec.newBuilder()
                            .setTool(ToolRef.newBuilder().setToolId(spec.name()).setSchemaVersion(jobs.toolVersion(spec.name())))
                            .setDescription(spec.description())
                            .setParametersSchemaJson(ByteString.copyFrom(json.writeValueAsBytes(spec.parameters()))));
                } catch (JsonProcessingException ex) {
                    throw new IllegalStateException("Cannot encode tool schema", ex);
                }
            }
            return response.build();
        });
    }

    @Override
    public void prepareModelTurn(PrepareModelTurnRequest request, StreamObserver<PrepareModelTurnResponse> observer) {
        withLease(request.getLease(), observer, (id, proof) -> {
            var turn = jobs.modelTurn(id, new ModelInput(proof, request.hasSummary() ? request.getSummary() : null),
                    uuid(request.getTurnId()), hash(request));
            if (turn == null) throw fenced();
            var response = PrepareModelTurnResponse.newBuilder()
                    .setContextBytes(turn.contextBytes()).setAllowAnswerProgress(turn.allowAnswerProgress());
            if (turn.summary() != null) response.setSummary(turn.summary());
            for (var message : turn.history()) {
                response.addHistory(ContextMessage.newBuilder().setContent(message.content())
                        .setRole("USER".equals(message.role()) ? ContextRole.CONTEXT_ROLE_USER
                                : ContextRole.CONTEXT_ROLE_ASSISTANT));
            }
            return response.build();
        });
    }

    @Override
    public void prepareKnowledgeAnswer(PrepareKnowledgeAnswerRequest request,
                                       StreamObserver<PrepareKnowledgeAnswerResponse> observer) {
        withLease(request.getLease(), observer, (id, proof) -> {
            var turn = jobs.prepareKnowledgeAnswer(id, proof, uuid(request.getTurnId()), hash(request));
            if (turn == null) throw fenced();
            if (turn.connection() == null) return PrepareKnowledgeAnswerResponse.getDefaultInstance();
            return PrepareKnowledgeAnswerResponse.newBuilder().setModelInput(KnowledgeModelInput.newBuilder()
                    .setConnection(wireConnection(turn.connection()))
                    .setSystemPrompt(turn.messages().getFirst().content())
                    .addAllUserMessages(turn.messages().subList(1, turn.messages().size()).stream()
                            .map(com.pams.module.agent.llm.LlmProvider.ChatMessage::content).toList())).build();
        });
    }

    @Override
    public void invokeTool(InvokeToolRequest request, StreamObserver<InvokeToolResponse> observer) {
        withLease(request.getLease(), observer, (id, proof) -> {
            var tool = request.getTool();
            var result = jobs.invokeTool(id, new ToolCall(proof, tool.getToolId(), arguments(request.getArgumentsJson())),
                    tool.getSchemaVersion(), uuid(request.getCallId()), hash(request));
            if (result == null) throw fenced();
            var outcome = switch (result.state()) {
                case "WAITING_INPUT" -> ToolOutcome.TOOL_OUTCOME_WAITING_FOR_INPUT;
                case "WAITING_CONFIRM" -> ToolOutcome.TOOL_OUTCOME_WAITING_FOR_CONFIRMATION;
                case "COMPLETED" -> ToolOutcome.TOOL_OUTCOME_JOB_COMPLETED;
                default -> ToolOutcome.TOOL_OUTCOME_RETURNED;
            };
            var response = InvokeToolResponse.newBuilder().setOutcome(outcome).setContent(result.content());
            if (result.actionId() != null) response.setActionId(result.actionId().toString());
            return response.build();
        });
    }

    @Override
    public void completeJob(CompleteJobRequest request, StreamObserver<CompleteJobResponse> observer) {
        withLease(request.getLease(), observer, (id, proof) -> {
            String status = switch (request.getStatus()) {
                case COMPLETION_STATUS_SUCCESS -> "SUCCESS";
                case COMPLETION_STATUS_RETRY -> "RETRY";
                case COMPLETION_STATUS_FAILED -> "FAILED";
                default -> throw new IllegalArgumentException("Invalid completion status");
            };
            var replan = jobs.complete(id, new Completion(proof, status, request.hasReply() ? request.getReply() : null),
                    uuid(request.getOperationId()), hash(request),
                    request.hasKnowledgeTurnId() ? uuid(request.getKnowledgeTurnId()) : null);
            if (replan == null) throw fenced();
            return CompleteJobResponse.newBuilder().setKnowledgeReplan(replan).build();
        });
    }

    private <T> void withLease(AgentLease lease, StreamObserver<T> observer, BiFunction<UUID, LeaseProof, T> operation) {
        reply(observer, () -> {
            var id = uuid(lease.getJobId());
            var event = uuid(lease.getEventId());
            var token = uuid(lease.getLeaseToken());
            if (lease.getDispatchVersion() < 1 || lease.getAttempt() < 1) {
                throw new IllegalArgumentException("Invalid lease");
            }
            long org = jobs.workerOrganization(id);
            OrgContext.set(org);
            try {
                return operation.apply(id, new LeaseProof(event, lease.getDispatchVersion(), org, lease.getAttempt(), token));
            } finally {
                OrgContext.clear();
            }
        });
    }

    private Map<String, Object> arguments(ByteString data) {
        if (data.size() > 65536 || !data.isValidUtf8()) throw new IllegalArgumentException("Invalid tool arguments");
        try {
            var value = json.readValue(data.toStringUtf8(), new TypeReference<Map<String, Object>>() {});
            if (value != null) return value;
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Invalid tool arguments");
        }
        throw new IllegalArgumentException("Invalid tool arguments");
    }

    private static String hash(MessageLite request) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(request.toByteArray()));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static BizException fenced() {
        return new BizException(409, "执行租约已失效");
    }
}

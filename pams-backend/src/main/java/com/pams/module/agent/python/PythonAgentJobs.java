package com.pams.module.agent.python;

import com.pams.common.BizException;
import com.pams.module.agent.config.AgentProperties;
import com.pams.module.agent.service.ContextBudget;
import com.pams.common.OrgContext;
import com.pams.module.agent.core.ChatRefsResolver;
import com.pams.module.agent.core.PolicyGuard;
import com.pams.module.agent.core.AgentTool;
import com.pams.module.agent.core.Sensitivity;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.agent.core.ToolContractPolicy;
import com.pams.module.agent.core.PersistedInteractionTool;
import com.pams.module.agent.core.ToolRegistry;
import com.pams.module.agent.core.ToolResult;
import com.pams.module.agent.entity.AgentMessage;
import com.pams.module.agent.entity.AgentRequest;
import com.pams.module.agent.provider.AgentProviderService;
import com.pams.module.agent.provider.AgentProviderService.WorkerModelConnection;
import com.pams.module.agent.orchestration.ControlledBindings;
import com.pams.module.agent.orchestration.CollaborationRouter;
import com.pams.module.agent.service.AgentRequestService;
import com.pams.module.agent.service.ConversationStore;
import com.pams.module.agent.service.KbPipeline;
import com.pams.module.agent.service.LongTermMemory;
import com.pams.module.agent.service.SteeringInput;
import com.pams.module.agent.service.TaskGate;
import com.pams.module.agent.stream.AgentEventPublisher;
import com.pams.module.agent.stream.AgentStreamEvent;
import com.pams.module.permission.service.TenantAuthorizationService;
import com.pams.security.LoginUser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.module.agent.python.PythonJobContract.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@lombok.extern.slf4j.Slf4j
@Service
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = "pams.agent.python.enabled", havingValue = "true")
public class PythonAgentJobs {
    private static final Set<String> ACTIVE = Set.of("QUEUED", "RUNNING");
    private static final Set<String> WAITING = Set.of("WAITING_INPUT", "WAITING_CONFIRM");
    private static final int[] RETRY_SECONDS = {30, 120, 600};
    private final JdbcTemplate db;
    private final AgentEventPublisher events;
    private final AgentRequestService requests;
    private final ConversationStore conversations;
    private final PolicyGuard policy;
    private final AgentProviderService providers;
    private final List<Long> organizations;
    private final List<Long> modelOrganizations;
    private final List<Long> writeOrganizations;
    private final List<Long> knowledgeOrganizations;
    private final ToolRegistry registry;
    private final TaskGate taskGate;
    private final TenantAuthorizationService authorization;
    private final ChatRefsResolver refsResolver;
    private final CollaborationRouter collaboration;
    private final KbPipeline knowledge;
    private final AgentProperties properties;
    private final LongTermMemory memory;
    private final com.pams.module.agent.service.AgentMaterialReadService materials;
    private final ObjectMapper json = new ObjectMapper();
    private final tools.jackson.databind.json.JsonMapper knowledgeJson = new tools.jackson.databind.json.JsonMapper();
    private final boolean exportCredentials;
    private final boolean grpcEnabled;
    private final boolean knowledgeWorkerEnabled;
    private final int leaseSeconds;

    record Job(UUID id, String request, long org, long user, long authzVersion, long conversation,
               String stream, String mode, String status, long dispatch, int attempt, UUID leaseToken,
               boolean leaseLive, boolean deadlineLive, String prompt, Long provider, Long providerVersion,
               int inputVersion, boolean model, String history, int modelCalls, int toolCalls) {}
    record Authority(String username, boolean authorized, boolean cancelled) {}
    record KnowledgeWork(UUID turnId, int cursor, KbPipeline.PreparedAnswer answer) {}

    public PythonAgentJobs(JdbcTemplate db, AgentEventPublisher events, AgentRequestService requests,
                           ConversationStore conversations, PolicyGuard policy, AgentProviderService providers,
                           ToolRegistry registry, TaskGate taskGate, TenantAuthorizationService authorization,
                           ChatRefsResolver refsResolver, CollaborationRouter collaboration, KbPipeline knowledge,
                           AgentProperties properties, @org.springframework.context.annotation.Lazy LongTermMemory memory,
                           com.pams.module.agent.service.AgentMaterialReadService materials,
                           @Value("${pams.agent.python.org-ids:}") List<Long> organizations,
                           @Value("${pams.agent.python.model-org-ids:}") List<Long> modelOrganizations,
                           @Value("${pams.agent.python.write-org-ids:}") List<Long> writeOrganizations,
                           @Value("${pams.agent.python.kb-org-ids:}") List<Long> knowledgeOrganizations,
                           @Value("${pams.agent.python.export-credentials:false}") boolean exportCredentials,
                           @Value("${pams.worker.grpc.enabled:false}") boolean grpcEnabled,
                           @Value("${pams.agent.python.kb-worker-enabled:false}") boolean knowledgeWorkerEnabled,
                           @Value("${pams.agent.python.lease-seconds:30}") int leaseSeconds) {
        this.db = db;
        this.events = events;
        this.requests = requests;
        this.conversations = conversations;
        this.policy = policy;
        this.providers = providers;
        this.registry = registry;
        this.taskGate = taskGate;
        this.authorization = authorization;
        this.refsResolver = refsResolver;
        this.collaboration = collaboration;
        this.knowledge = knowledge;
        this.properties = properties;
        this.memory = memory;
        this.materials = materials;
        this.organizations = List.copyOf(organizations);
        this.modelOrganizations = List.copyOf(modelOrganizations);
        this.writeOrganizations = List.copyOf(writeOrganizations);
        this.knowledgeOrganizations = List.copyOf(knowledgeOrganizations);
        this.exportCredentials = exportCredentials;
        this.grpcEnabled = grpcEnabled;
        this.knowledgeWorkerEnabled = knowledgeWorkerEnabled;
        if (!this.modelOrganizations.isEmpty() && !exportCredentials)
            throw new IllegalStateException("Python model routing requires task credential export");
        if (!this.modelOrganizations.containsAll(this.writeOrganizations))
            throw new IllegalStateException("Python write pilot requires the organization's model routing");
        if ((knowledgeWorkerEnabled && !grpcEnabled)
                || (!this.knowledgeOrganizations.isEmpty()
                    && (!knowledgeWorkerEnabled || !this.modelOrganizations.containsAll(this.knowledgeOrganizations))))
            throw new IllegalStateException("Python knowledge routing requires its gRPC worker and the organization's model routing");
        if (leaseSeconds < 6 || leaseSeconds > 120) throw new IllegalArgumentException("Invalid Python job lease duration");
        this.leaseSeconds = leaseSeconds;
        if (!Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = 'pams'
                  AND table_name = 'agent_python_job' AND column_name = 'engine')
                """, Boolean.class)))
            throw new IllegalStateException("Python agent requires PostgreSQL schema V79");
    }

    public record Route(boolean worker, String reason) {}

    public Route route(String message, ToolContext ctx, List<Map<String, Object>> refs, boolean collab) {
        long org = ctx.getLoginUser().getOrgId();
        if (LongTermMemory.isCommand(message)) return new Route(false, "memory");
        if (ctx.isKb()) {
            if (!knowledgeOrganizations.contains(org) || !refs.isEmpty()) return new Route(false, "kb_scope");
            return modelRoute(org, "knowledge");
        }
        if (!refs.isEmpty() && (!grpcEnabled || !modelOrganizations.contains(org)))
            return new Route(false, "attachment_scope");
        if (ctx.isReadonly()) {
            if (modelOrganizations.contains(org) && providers.workerProvider(org) != null)
                return new Route(true, "readonly_model");
            if (!refs.isEmpty()) return new Route(false, "model_unavailable");
            if (organizations.contains(org) || modelOrganizations.contains(org)) return new Route(true, "readonly_rule");
            return new Route(false, "readonly_scope");
        }
        if (!writeOrganizations.contains(org)) return new Route(false, "write_scope");
        if (collaboration.route(message, ctx.getMode(), collab).upgrade()) return new Route(false, "collaboration");
        return modelRoute(org, "standard");
    }

    private Route modelRoute(long org, String reason) {
        return providers.workerProvider(org) == null ? new Route(false, "model_unavailable") : new Route(true, reason);
    }

    @Transactional
    public Map<String, Object> submit(String message, ToolContext ctx, List<Map<String, Object>> refs) {
        long org = ctx.getLoginUser().getOrgId();
        long user = ctx.getUserId();
        var conversation = ctx.getConversationId() == null ? conversations.create(user, policy.mask(message))
                : conversations.require(ctx.getConversationId(), user);
        String stream = newStream(user);
        var bound = events.bind(stream, ctx.derive(conversation.getId(), stream));
        var request = requests.owned(bound.getRequestId(), user);
        var accepted = Map.<String, Object>of("accepted", true, "requestId", request.getId(), "streamId", stream);
        if (request.isCancelled()) {
            afterCommit(() -> {
                try {
                    events.publish(ctx.getLoginUser().getUsername(), AgentStreamEvent.aborted(stream, 0));
                } finally {
                    events.clear(stream);
                }
            });
            return accepted;
        }
        // Persist only the approved model input. Retries use the same bounded conversation snapshot.
        String prompt = policy.egressText(Sensitivity.SENSITIVE, message);
        var provider = modelOrganizations.contains(org) ? providers.workerProvider(org) : null;
        boolean model = provider != null;
        if ((!ctx.isReadonly() || !refs.isEmpty()) && !model)
            throw new BizException(409, "模型配置已变化，请重新发起");
        var attached = refsResolver.resolve(refs, bound);
        queue(request, ctx.getMode(), prompt, model, provider, null);
        if (model) requests.openSteering(stream);
        conversations.save(conversation.getId(), AgentMessage.ROLE_USER, message, Sensitivity.NORMAL, null,
                null, attached.references(), stream, null, null, ctx.getMode(), null);
        conversations.touch(conversation.getId());
        return accepted;
    }

    // Each poll reads committed request state and rechecks access before returning the persisted message.
    @Transactional(readOnly = true, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Map<String, Object> syncResult(ToolContext ctx, long elapsed) {
        var request = requests.owned(ctx.getRequestId(), ctx.getUserId());
        if (!requests.live(request)) throw new BizException(403, "请求权限已变化");
        if (request.isCancelled()) {
            var cancelled = new java.util.LinkedHashMap<String, Object>();
            cancelled.put("streamId", request.getStreamId());
            cancelled.put("requestId", request.getId());
            cancelled.put("conversationId", request.getConversationId());
            cancelled.put("messageId", null);
            cancelled.put("executionState", "CANCELLED");
            cancelled.put("reply", "本次生成已停止。已提交的业务动作请查看执行结果。");
            return cancelled;
        }
        String status = request.getStatus();
        if ("RUNNING".equals(status)) return null;
        if (!WAITING.contains(status) && !"SUCCESS".equals(status)) throw new BizException(502, "助手执行失败");
        var conversation = request.getConversationId();
        var stream = request.getStreamId();
        var message = conversations.requestMessage(conversation, ctx.getUserId(), stream, ctx.derive(conversation, stream));
        if (message == null) throw new BizException(409, "请求结果不可用");
        var out = new java.util.LinkedHashMap<String, Object>();
        for (String field : List.of("toolCalls", "plan", "form", "references", "citations", "thinking",
                "thinkingNotes", "mode", "provider")) out.put(field, message.get(field));
        out.put("requestId", request.getId());
        out.put("streamId", stream);
        out.put("conversationId", conversation);
        out.put("messageId", message.get("id"));
        out.put("reply", message.get("content"));
        out.put("executionState", status);
        out.put("degraded", "stub".equals(message.get("provider")));
        out.put("durationMs", elapsed);
        out.put("pendingTaskCount", taskGate.countPending(ctx.getUserId()));
        return out;
    }

    private String newStream(long user) {
        String stream = events.newStream("st", user, true);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) events.clear(stream);
            }
        });
        return stream;
    }

    private void queue(AgentRequest request, String mode, String prompt, boolean model,
                       AgentProviderService.WorkerProvider provider, UUID parent) {
        UUID id = UUID.randomUUID();
        db.update("""
                INSERT INTO agent_python_job
                  (id, request_id, org_id, user_id, authz_version, conversation_id, stream_id, mode,
                   prompt, provider_id, provider_version, engine, input_version, context_history, parent_job_id, status, deadline)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'QUEUED', clock_timestamp() + interval '30 minutes')
                """, id, request.getId(), request.getOrgId(), request.getUserId(), request.getAuthzVersion(),
                request.getConversationId(), request.getStreamId(), mode, prompt,
                provider == null ? null : provider.id(), provider == null ? null : provider.version(),
                model ? "MODEL" : "STUB", model ? 2 : 1,
                model && !ToolContext.MODE_KB.equals(mode) ? snapshotHistory(request.getConversationId()) : null, parent);
        dispatch(id, 1, "work", 0);
        afterCommit(() -> log.info(
                "agent.dispatch request={} mode={} engine={} org={} continuation={}", request.getId(), mode,
                model ? "python_model" : "python_rule", request.getOrgId(), parent != null));
    }

    public boolean exists(String request) {
        return Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM agent_python_job WHERE request_id = ?)", Boolean.class, request));
    }

    @Transactional
    public Lease claim(UUID id, Delivery delivery) {
        return claim(id, delivery, false);
    }

    @Transactional
    public Lease claim(UUID id, Delivery delivery, boolean knowledgeAnswer) {
        if (delivery == null || !delivery.supported() || !id.equals(delivery.job_id()) || !id.equals(delivery.trace_id()))
            throw new BizException(400, "任务契约无效");
        Job job = lock(id);
        if (job == null || job.org() != delivery.org_id() || job.dispatch() != delivery.dispatch_version()
                || job.inputVersion() != delivery.schema_version() || !"QUEUED".equals(job.status())
                || !matchesEvent(job, delivery.event_id())) return null;
        if (knowledgeAnswer != ToolContext.MODE_KB.equals(job.mode()) || knowledgeAnswer && !knowledgeWorkerEnabled)
            throw new BizException(400, "任务队列类型无效");
        var authority = authority(job);
        if (!ready(job, authority)) return null;
        UUID token = UUID.randomUUID();
        int claimed = db.update("""
                UPDATE agent_python_job SET status = 'RUNNING', attempt = attempt + 1, lease_token = ?,
                  lease_until = LEAST(deadline, clock_timestamp() + make_interval(secs => ?))
                WHERE id = ? AND deadline > clock_timestamp()
                """, token, leaseSeconds, id);
        if (claimed == 0) return null;
        return new Lease(job.attempt() + 1, token, job.inputVersion(), knowledgeAnswer ? "" : job.prompt(), leaseSeconds / 3);
    }

    @Transactional
    public boolean renew(UUID id, LeaseProof proof) {
        Job job = leased(id, proof);
        if (job == null || !ready(job, authority(job)) || !leaseLive(id)) return false;
        db.update("""
                UPDATE agent_python_job SET lease_until = LEAST(deadline, clock_timestamp() + make_interval(secs => ?))
                WHERE id = ?
                """, leaseSeconds, id);
        return true;
    }

    @Transactional
    public boolean progress(UUID id, LeaseProof proof) {
        Job job = leased(id, proof);
        if (job == null) return false;
        var authority = authority(job);
        if (!ready(job, authority) || !leaseLive(id)) return false;
        int first = db.update("UPDATE agent_python_job SET progress_sent = true WHERE id = ? AND NOT progress_sent", id);
        if (first == 1) afterCommit(() -> events.publish(authority.username(),
                AgentStreamEvent.thinking(job.stream(), 0, job.model()
                        ? "Python Worker 正在处理本轮请求。"
                        : "正在由 Python 执行本轮请求…")));
        return true;
    }

    // Store only a digest and UTF-16 offset in the existing turn receipt, never draft text.
    record Published(int round, int length, String digest) {
        static Published of(int round, String text) {
            try {
                var hash = java.security.MessageDigest.getInstance("SHA-256");
                return new Published(round, text.length(), java.util.HexFormat.of().formatHex(
                        hash.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
            } catch (java.security.NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }

        boolean matches(String answer) {
            return length == 0 || (answer.length() >= length && equals(of(round, answer.substring(0, length))));
        }
    }

    private Published published(Job job, UUID turn) {
        if (!grpcEnabled || !job.model() || ToolContext.MODE_KB.equals(job.mode())) return null;
        return db.query("""
                SELECT response::text FROM agent_worker_rpc_receipt
                WHERE job_id=? AND attempt=? AND operation='turn' AND response->>'round'=?
                  AND (?::uuid IS NULL OR operation_id=?)
                """, (rs, row) -> decodeReceipt(rs.getString(1), Published.class),
                job.id(), job.attempt(), Integer.toString(job.modelCalls()), turn, turn)
                .stream().findFirst().orElse(null);
    }

    @Transactional
    public boolean answerProgress(UUID id, LeaseProof proof, UUID turn, String prefix) {
        if (prefix.length() > 2000) throw new BizException(400, "模型输出过长");
        var job = leased(id, proof);
        if (job == null) return false;
        var identity = authority(job);
        if (!ready(job, identity) || !leaseLive(id)) return false;
        var previous = published(job, turn);
        if (previous == null || job.toolCalls() != 0) return true;
        // A phone, ID or student number may span several provider frames.
        String safe = policy.egressText(Sensitivity.SENSITIVE, prefix.replaceFirst("[0-9]+$", ""));
        if (safe.length() <= previous.length()) return true;
        if (!previous.matches(safe)) throw new BizException(409, "模型增量与已发布内容不一致");
        var next = Published.of(previous.round(), safe);
        db.update("""
                UPDATE agent_worker_rpc_receipt SET response=jsonb_build_object(
                    'round', ?::integer, 'length', ?::integer, 'digest', ?::text)
                WHERE job_id=? AND attempt=? AND operation='turn' AND operation_id=?
                """, next.round(), next.length(), next.digest(), id, job.attempt(), turn);
        afterCommit(() -> events.publish(identity.username(), AgentStreamEvent.messageDelta(
                job.stream(), 0, next.round(), safe.substring(previous.length()))));
        return true;
    }

    @Transactional
    public void checkRuleLease(UUID id, LeaseProof proof) {
        Job job = leased(id, proof);
        if (job == null || job.model()) throw new BizException(409, "执行租约已失效");
        var authority = authority(job);
        if (!authority.authorized() || authority.cancelled() || !leaseLive(id))
            throw new BizException(409, "执行租约已失效");
    }

    long workerOrganization(UUID id) {
        return db.query("SELECT org_id FROM agent_python_job WHERE id = ?",
                (rs, row) -> rs.getLong(1), id).stream().findFirst()
                .orElseThrow(() -> new BizException(409, "执行租约已失效"));
    }

    void requireWorkerRpcSchema() {
        if (!Boolean.TRUE.equals(db.queryForObject(
                "SELECT to_regclass('pams.agent_worker_rpc_receipt') IS NOT NULL", Boolean.class)))
            throw new IllegalStateException("Agent Worker gRPC requires PostgreSQL schema V81");
    }

    @Transactional
    public WorkerModelConnection modelConnection(UUID id, LeaseProof proof) {
        Job job = leased(id, proof);
        if (job == null || !job.model() || !exportCredentials || ToolContext.MODE_KB.equals(job.mode())) return null;
        var identity = authority(job);
        if (!ready(job, identity) || !leaseLive(id)) return null;
        return issueModelConnection(job, identity);
    }

    private WorkerModelConnection issueModelConnection(Job job, Authority identity) {
        try {
            var connection = providers.workerModelConnection(job.org(), job.provider(), job.providerVersion());
            // Endpoint resolution may outlast the lease even while the job row is locked.
            return leaseLive(job.id()) ? connection : null;
        } catch (BizException unavailable) {
            terminal(job, "FAILED", identity.username(), false);
            return null;
        }
    }

    @Transactional
    public List<ToolSpec> workerTools(UUID id, LeaseProof proof) {
        Job job = leased(id, proof);
        if (job == null || !job.model()) return null;
        var identity = authority(job);
        if (!ready(job, identity) || !leaseLive(id)) return null;
        return ToolContext.MODE_KB.equals(job.mode()) ? List.of() : modelTools(job, true);
    }

    String toolVersion(String name) {
        return registry.find(name).orElseThrow().descriptor().schemaVersion();
    }

    @Transactional
    public ModelTurn modelTurn(UUID id, ModelInput input) {
        return modelTurn(id, input, null, null);
    }

    @Transactional
    public ModelTurn modelTurn(UUID id, ModelInput input, UUID operation, String hash) {
        if (input.summary() != null && input.summary().length() > 1000)
            throw new BizException(400, "模型摘要过长");
        Job job = leased(id, input.lease());
        if (job == null || !job.model() || ToolContext.MODE_KB.equals(job.mode())) return null;
        var identity = authority(job);
        if (!ready(job, identity) || !leaseLive(id)) return null;
        if (operation != null && !materialSourcesReadable(job)) {
            terminal(job, "FAILED", identity.username(), false);
            return null;
        }
        boolean replay = operation != null && receipt(job, input.lease(), "turn", operation, hash) != null;
        if (!exportCredentials || (!replay && db.update(
                "UPDATE agent_python_job SET model_calls = model_calls + 1 WHERE id = ? AND model_calls < 12", id) == 0)) {
            terminal(job, "FAILED", identity.username(), false);
            return null;
        }
        WorkerModelConnection connection = null;
        if (operation == null) {
            connection = issueModelConnection(job, identity);
            if (connection == null) return null;
        }
        var history = new java.util.ArrayList<>(readHistory(job.history()));
        String summary = policy.egressText(Sensitivity.SENSITIVE, input.summary());
        String attachment = attachmentContext(job);
        // Only plain expert turns can publish before the final source checks.
        boolean live = summary != null && attachment == null && job.toolCalls() == 0;
        if (operation != null && !replay) {
            saveReceipt(id, input.lease(), "turn", operation, hash,
                    live ? new Published(job.modelCalls() + 1, 0, "") : null);
        }
        String preferences = policy.egressText(Sensitivity.SENSITIVE, memory.context(toolContext(job), job.prompt()));
        if (!preferences.isBlank()) {
            if (summary == null) history.add(new ContextMessage(AgentMessage.ROLE_USER, preferences));
            else summary += "\n\n" + preferences;
        }
        if (attachment != null) {
            if (summary == null) {
                history.add(new ContextMessage(AgentMessage.ROLE_USER, attachment));
            } else {
                summary += "\n\n" + attachment;
            }
        }
        // Only the expert turn can act on corrections. Keep the original prompt immutable for draft authorization.
        if (summary != null) {
            var inputs = requests.steeringAfter(job.stream(), 0, false);
            if (!inputs.isEmpty()) {
                summary += policy.egressText(Sensitivity.SENSITIVE, SteeringInput.appendTo("", inputs));
                requests.markSteeringConsumed(job.stream(), inputs.size());
            }
        }
        int budget = Math.max(0, properties.getContextWindowTokens() - properties.getContextSafetyTokens());
        return new ModelTurn(connection, history, summary, operation == null ? modelTools(job, false) : List.of(),
                budget, live);
    }

    private List<ToolSpec> modelTools(Job job, boolean grpc) {
        var ctx = toolContext(job);
        return registry.visibleTools(ctx).stream()
                .filter(tool -> ToolContractPolicy.canOfferToWorker(tool, grpc))
                .map(tool -> new ToolSpec(tool.name(), tool.description(), tool.parametersSchema())).toList();
    }

    @Transactional
    public KnowledgeTurn prepareKnowledgeAnswer(UUID id, LeaseProof proof, UUID operation, String hash) {
        var job = leased(id, proof);
        if (job == null || !job.model() || !ToolContext.MODE_KB.equals(job.mode())) return null;
        var identity = authority(job);
        if (!ready(job, identity) || !leaseLive(id)) return null;
        boolean replay = receipt(job, proof, "turn", operation, hash) != null;
        var instructions = requests.steeringAfter(job.stream(), 0, false);
        var ctx = toolContext(job);
        var previous = knowledgeWork(job);
        if (replay && (previous == null || !previous.turnId().equals(operation))) {
            // A newer turn may already own this lease. Replaying an old operation cannot start another model call.
            throw new BizException(409, "知识问答轮次已变化");
        }
        int cursor = replay ? previous.cursor() : instructions.size();
        var question = SteeringInput.appendTo(job.prompt(), instructions.subList(0, cursor));
        var reviewed = previous != null && previous.cursor() == cursor
                ? knowledge.review(previous.answer(), ctx) : knowledge.prepareWorker(question, ctx);
        var work = new KnowledgeWork(operation, cursor, reviewed);
        if (!work.equals(previous)) {
            try {
                db.update("UPDATE agent_python_job SET context_history = ? WHERE id = ?",
                        knowledgeJson.writeValueAsString(work), id);
            } catch (tools.jackson.core.JacksonException ex) {
                throw new IllegalStateException("Cannot save the approved knowledge input", ex);
            }
        }
        if (!leaseLive(id)) return null;
        var connection = reviewed.fragments().isEmpty() ? null : workerKnowledgeConnection(job, identity, replay);
        if (connection == null && !reviewed.fragments().isEmpty()) return null;
        if (!replay) saveReceipt(id, proof, "turn", operation, hash, null);
        return new KnowledgeTurn(connection, connection == null ? List.of() : knowledge.modelMessages(question, reviewed, ctx));
    }

    private WorkerModelConnection workerKnowledgeConnection(Job job, Authority identity, boolean replay) {
        if (!exportCredentials || (!replay && db.update("UPDATE agent_python_job SET model_calls = model_calls + 1 "
                + "WHERE id = ? AND model_calls < 12", job.id()) == 0)) {
            terminal(job, "FAILED", identity.username(), false);
            return null;
        }
        return issueModelConnection(job, identity);
    }

    private KnowledgeWork knowledgeWork(Job job) {
        try {
            if (job.history() == null) return null;
            var work = knowledgeJson.readValue(job.history(), KnowledgeWork.class);
            // A pre-upgrade snapshot has no source baseline and cannot authorize a new answer.
            var answer = work.answer();
            if (!answer.fragments().isEmpty() && answer.sourceDigest() == null)
                return new KnowledgeWork(work.turnId(), work.cursor(), new KbPipeline.PreparedAnswer(
                        answer.retrieval(), answer.fragments(), answer.startedAt(), false, ""));
            return work;
        } catch (tools.jackson.core.JacksonException ex) {
            throw new IllegalStateException("Cannot read the approved knowledge input", ex);
        }
    }

    @Transactional
    public RpcToolOutput invokeTool(UUID id, ToolCall call, String schemaVersion, UUID operation, String hash) {
        var job = lock(id);
        var replay = receipt(job, call.lease(), "tool", operation, hash);
        if (replay != null) {
            var previous = decodeReceipt(replay, RpcToolOutput.class);
            if (previous.actionId() == null && !"COMPLETED".equals(previous.state())
                    && (!job.leaseLive() || job.attempt() != call.lease().attempt()
                    || !call.lease().lease_token().equals(job.leaseToken())))
                throw new BizException(409, "执行租约已失效");
            if (previous.material() != null && !materials.stillReadable(toolContext(job), previous.material()))
                throw new BizException(409, "附件已变化或不可访问");
            return previous;
        }
        var descriptor = registry.find(call.name()).map(AgentTool::descriptor).orElse(null);
        if (descriptor == null || !descriptor.schemaVersion().equals(schemaVersion))
            throw new BizException(400, "工具契约版本无效");
        var result = modelTool(id, call, true);
        if (result == null) return null;
        saveReceipt(id, call.lease(), "tool", operation, hash, result);
        return result;
    }

    @Transactional
    public ToolOutput modelTool(UUID id, ToolCall call) {
        var output = modelTool(id, call, false);
        return output == null ? null : new ToolOutput(output.content(), WAITING.contains(output.state()));
    }

    private RpcToolOutput modelTool(UUID id, ToolCall call, boolean grpc) {
        if (call.name() == null || call.arguments() == null || (!grpc && (call.arguments().size() > 10
                || call.arguments().values().stream().anyMatch(value -> !(value instanceof Number)
                        && !(value instanceof String text && text.length() <= 200)))))
            throw new BizException(400, "工具参数无效");
        Job job = leased(id, call.lease());
        if (job == null || !job.model() || ToolContext.MODE_KB.equals(job.mode())) return null;
        var identity = authority(job);
        if (!ready(job, identity) || !leaseLive(id)) return null;
        if (rescheduleIfCorrected(job)) return null;
        var ctx = toolContext(job);
        var tool = registry.find(call.name())
                .filter(candidate -> ToolContractPolicy.canOfferToWorker(candidate, grpc) && registry.visibleTo(candidate, ctx)).orElse(null);
        if (tool == null) return new RpcToolOutput("工具不可用或结果受限。");
        if (grpc && "draftArticleFromActivity".equals(tool.name()) && call.arguments().containsKey("authorId")
                && !String.valueOf(job.user()).equals(String.valueOf(call.arguments().get("authorId"))))
            return new RpcToolOutput("仅可为本人准备草稿，委派其他作者请在稿件管理中办理。");
        if (grpc && "createMember".equals(tool.name()) && java.util.stream.Stream.of("studentNo", "phone")
                .anyMatch(key -> String.valueOf(call.arguments().get(key)).contains("*")))
            return new RpcToolOutput("请勿写入脱敏号码，请在成员管理中填写完整信息。");
        if (tool.writeOperation() && !materialSourcesReadable(job)) {
            terminal(job, "FAILED", identity.username(), false);
            return new RpcToolOutput("附件已变化或不可访问。", "COMPLETED", null, null);
        }
        if (db.update("UPDATE agent_python_job SET tool_calls = tool_calls + 1 WHERE id = ? AND tool_calls < 8", id) == 0)
            return new RpcToolOutput("工具调用达到上限。");
        ToolResult result;
        try {
            if (grpc) ControlledBindings.validate(
                    json.valueToTree(tool.parametersSchema()), json.valueToTree(call.arguments()), 0);
            result = registry.dispatch(tool.name(), ctx, call.arguments());
        } catch (BizException | java.time.DateTimeException | IllegalArgumentException
                 | org.springframework.security.access.AccessDeniedException invalid) {
            return new RpcToolOutput("工具参数或权限校验未通过。");
        }
        if (tool.writeOperation() && (result.needsInput() || result.plan() != null))
            return prepareAction(job, ctx, tool, result, call.arguments(), grpc);
        var sensitivity = Sensitivity.max(Sensitivity.SENSITIVE, tool.sensitivity());
        var rendered = tool.toLlmText(ctx, result);
        var text = grpc ? policy.egressWorkerToolText(sensitivity, rendered) : policy.egressText(sensitivity, rendered);
        int budget = grpc ? tool.descriptor().contractPolicy().modelResultCharacterBudget() : 2000;
        var source = grpc && "readMaterialDocument".equals(tool.name()) && result.isOk()
                ? new com.pams.module.agent.service.AgentMaterialReadService.Source(
                        ((Number) result.payload().get("materialId")).longValue(), (String) result.payload().get("baseline"))
                : null;
        return new RpcToolOutput(text == null ? "工具结果受限。" : bounded(text, budget), "RETURNED", null, source);
    }

    private RpcToolOutput prepareAction(Job job, ToolContext ctx, AgentTool tool, ToolResult result,
                                         Map<String, Object> arguments, boolean grpc) {
        var raw = result.plan();
        var plan = raw == null ? null : taskGate.createPlan(ctx, tool, raw.summary(), raw.total(), raw.items(),
                raw.skipped(), raw.detailLines(), raw.reversible(), raw.preview());
        if (grpc && plan != null && requests.steeringAfter(job.stream(), 0, false).isEmpty()
                && tool instanceof com.pams.module.agent.core.WriteAgentTool draft
                && draft.saveDraftInTurn(arguments)) {
            var receipt = taskGate.completeWorkerDraft(plan, ctx, arguments);
            if (receipt != null) {
                var identity = authority(job);
                if ("SUCCESS".equals(receipt.get("status"))) {
                    finishSuccess(job, identity, "已保存策划书 Word 草稿，可在活动详情的策划书中继续编辑。", "python",
                            false, List.of(), draftReferences(receipt));
                } else {
                    terminal(job, "FAILED", identity.username(), false);
                }
                return new RpcToolOutput("草稿操作已结算。", "COMPLETED", plan.planId(), null);
            }
        }
        var form = plan != null ? null : taskGate.createForm(ctx, tool, result.form(), arguments);
        String status = form == null ? "WAITING_CONFIRM" : "WAITING_INPUT";
        long action = plan != null ? plan.planId() : ((Number) form.get("taskId")).longValue();
        String reply = form == null ? "请核对清单并确认执行。" : "请填写表单中的必要信息。";
        var message = conversations.save(job.conversation(), AgentMessage.ROLE_ASSISTANT, reply,
                Sensitivity.NORMAL, null, null, List.of(), job.stream(), "python", null, job.mode(), null);
        conversations.saveExecutionState(message, status);
        conversations.touch(job.conversation());
        db.update("""
                UPDATE agent_python_job SET status = ?, action_id = ?, prompt = NULL, context_history = NULL,
                    lease_until = NULL, lease_token = NULL WHERE id = ?
                """, status, action, job.id());
        requests.finish(job.stream(), status);
        afterCommit(() -> {
            try {
                events.publish(ctx.getLoginUser().getUsername(), plan == null
                        ? AgentStreamEvent.inputNeeded(job.stream(), 0, form)
                        : AgentStreamEvent.planReady(job.stream(), 0, plan.toJson()));
                events.publish(ctx.getLoginUser().getUsername(), AgentStreamEvent.messageDone(job.stream(), 0, reply,
                        Map.of("messageId", message.getId(), "executionState", status)));
            } finally {
                events.clear(job.stream());
            }
        });
        return new RpcToolOutput("需要用户处理待办。", status, action, null);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> draftReferences(Map<String, Object> receipt) {
        if (receipt.get("result") instanceof Map<?, ?> result && result.get("references") instanceof List<?> refs)
            return (List<Map<String, Object>>) refs;
        return List.of();
    }

    public boolean ownsAction(long action, ToolContext ctx) {
        return interactionId(action, ctx) != null;
    }

    @Transactional
    public Map<String, Object> input(long action, Map<String, Object> values, ToolContext ctx) {
        var job = interaction(action, ctx);
        if (!"WAITING_INPUT".equals(job.status())) throw new BizException(409, "表单状态已变化");
        var result = taskGate.submitInput(action, values, ctx.derive(job.conversation(), job.stream()).withRequestId(job.request()));
        if ("PLAN".equals(result.get("status"))) {
            db.update("UPDATE agent_python_job SET status = 'WAITING_CONFIRM' WHERE id = ?", job.id());
            requests.finish(job.stream(), "WAITING_CONFIRM");
            updateInteractionMessage(job, "WAITING_CONFIRM");
        } else if ("CANCELLED".equals(result.get("status"))) {
            terminal(job, "CANCELLED", ctx.getLoginUser().getUsername(), false);
        }
        return result;
    }

    @Transactional
    public Map<String, Object> confirm(long action, String token, ToolContext ctx) {
        var job = interaction(action, ctx);
        var storedToken = db.query("""
                SELECT confirm_token FROM agent_task WHERE id=? AND org_id=? AND user_id=?
                """, (rs, row) -> java.util.Objects.toString(rs.getString(1), ""), action, job.org(), job.user())
                .stream().findFirst().orElse("");
        if (token == null || storedToken.isBlank() || !java.security.MessageDigest.isEqual(
                storedToken.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                token.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            throw new BizException(403, "确认令牌无效");
        }
        Continuation existing = continuation(job.request());
        if (existing != null) {
            var result = new java.util.LinkedHashMap<>(taskGate.detail(action, job.user()));
            result.put("continuation", existing);
            return result;
        }
        if (!"WAITING_CONFIRM".equals(job.status())) throw new BizException(409, "确认状态已变化");
        if (!materialSourcesReadable(job)) throw new BizException(409, "附件已变化或不可访问，请重新发起");
        var result = new java.util.LinkedHashMap<>(taskGate.confirm(action, token,
                ctx.derive(job.conversation(), job.stream()).withRequestId(job.request())));
        if (!"SUCCESS".equals(result.get("status"))) {
            if (Set.of("FAILED", "CANCELLED", "PARTIAL").contains(String.valueOf(result.get("status"))))
                terminal(job, "FAILED", ctx.getLoginUser().getUsername(), false);
            return result;
        }

        String stream = newStream(job.user());
        var followUp = ctx.withMode(ToolContext.MODE_READONLY).derive(job.conversation(), stream).withRequestId(null);
        var bound = events.bind(stream, followUp);
        var request = requests.owned(bound.getRequestId(), job.user());
        String confirmed = "已确认执行";
        String receipt = "。Java 回执已确认操作成功，请简要说明结果。";
        if ("createActivity".equals(result.get("toolName")) && result.get("result") instanceof Map<?, ?> taskResult
                && taskResult.get("detail") instanceof Map<?, ?> detail
                && detail.get("activityId") instanceof Number activityId && activityId.longValue() > 0) {
            receipt = "。Java 回执已确认创建活动成功，请简要说明结果。活动编号：" + activityId.longValue();
        }
        queue(request, followUp.getMode(), confirmed + receipt,
                true, new AgentProviderService.WorkerProvider(job.provider(), job.providerVersion()), job.id());
        conversations.save(job.conversation(), AgentMessage.ROLE_USER, confirmed, Sensitivity.NORMAL, null,
                null, List.of(), stream, null, null, followUp.getMode(), null);
        conversations.touch(job.conversation());
        terminal(job, "SUCCESS", ctx.getLoginUser().getUsername(), false);
        result.put("continuation", new Continuation(request.getId(), stream, job.conversation()));
        return result;
    }

    @Transactional
    public void cancel(long action, ToolContext ctx) {
        var job = interaction(action, ctx);
        if (!WAITING.contains(job.status())) throw new BizException(409, "业务动作状态已变化");
        taskGate.cancel(action, job.user());
        requests.cancel(job.request(), job.user());
        terminal(job, "CANCELLED", ctx.getLoginUser().getUsername(), false);
    }

    public Continuation continuation(String originalRequest) {
        return db.query("""
                SELECT child.request_id, child.stream_id, child.conversation_id
                FROM agent_python_job parent JOIN agent_python_job child ON child.parent_job_id = parent.id
                WHERE parent.request_id = ?
                """, (rs, row) -> new Continuation(rs.getString(1), rs.getString(2), rs.getLong(3)), originalRequest)
                .stream().findFirst().orElse(null);
    }

    private UUID interactionId(long action, ToolContext ctx) {
        return db.query("""
                SELECT id FROM agent_python_job WHERE action_id = ? AND org_id = ? AND user_id = ?
                """, (rs, row) -> rs.getObject(1, UUID.class), action, ctx.getLoginUser().getOrgId(), ctx.getUserId())
                .stream().findFirst().orElse(null);
    }

    private Job interaction(long action, ToolContext ctx) {
        UUID id = interactionId(action, ctx);
        Job job = id == null ? null : lock(id);
        if (job == null) throw new BizException(404, "任务不存在");
        var identity = authority(job);
        if (!identity.authorized()) throw new BizException(403, "请求权限已变化");
        if (identity.cancelled()) throw new BizException(409, "请求已取消");
        conversations.require(job.conversation(), job.user());
        return job;
    }

    private void updateInteractionMessage(Job job, String status) {
        db.update("""
                UPDATE agent_message SET execution_state = ?
                WHERE stream_id = ? AND org_id = ? AND role = 'ASSISTANT'
                """, status, job.stream(), job.org());
    }

    private ToolContext toolContext(Job job) {
        var principal = new LoginUser(job.user(), null, null, null, null, null, null, job.org());
        return authorization.refresh(new ToolContext(principal, List.of(), job.conversation(), job.stream(), job.mode())
                .withRequestId(job.request()).withAttempt(job.attempt()));
    }

    private static boolean memoryCommand(AgentMessage message) {
        return AgentMessage.ROLE_USER.equals(message.getRole()) && message.getContent() != null
                && LongTermMemory.isCommand(message.getContent());
    }

    private String snapshotHistory(long conversation) {
        var recent = conversations.context(conversation, properties.getContextRounds());
        var restrictedStreams = recent.stream().filter(message ->
                !Sensitivity.of(message.getSensitivity()).canEgress() || memoryCommand(message)
                        || message.getCitationsJson() != null || message.getRefsJson() != null)
                .map(AgentMessage::getStreamId).filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        var history = new java.util.ArrayList<ContextMessage>();
        if (!recent.isEmpty()) {
            var sources = conversations.memorySources(conversation, recent.getFirst().getId());
            int budget = properties.getContextSummaryTokens() / Math.max(1, sources.size());
            var streams = sources.stream().map(AgentMessage::getStreamId).filter(Objects::nonNull).toArray(String[]::new);
            var blocked = streams.length == 0 ? List.<String>of() : db.query("""
                    SELECT DISTINCT stream_id FROM agent_message WHERE org_id=? AND conversation_id=?
                      AND stream_id = ANY (?) AND (lower(sensitivity)='restricted'
                        OR citations_json IS NOT NULL OR refs_json IS NOT NULL)
                    """, (rs, row) -> rs.getString(1), recent.getFirst().getOrgId(), conversation, streams);
            for (var source : sources) {
                if (memoryCommand(source) || !Sensitivity.of(source.getSensitivity()).canEgress()
                        || ToolContext.MODE_KB.equals(source.getMode()) || source.getRefsJson() != null
                        || source.getContent() == null || source.getStreamId() == null) continue;
                if (blocked.contains(source.getStreamId())) continue;
                var excerpt = ContextBudget.excerpt(policy.egressText(Sensitivity.SENSITIVE, source.getContent()), budget);
                if (!excerpt.isBlank()) history.add(new ContextMessage(AgentMessage.ROLE_USER,
                        "早期用户要求节选 [messageId=" + source.getId() + "] " + excerpt));
            }
        }
        recent.stream()
                .filter(message -> !memoryCommand(message))
                .filter(message -> Sensitivity.of(message.getSensitivity()).canEgress() && message.getContent() != null)
                .filter(message -> !ToolContext.MODE_KB.equals(message.getMode()))
                .filter(message -> message.getStreamId() == null || !restrictedStreams.contains(message.getStreamId()))
                .map(message -> new ContextMessage(message.getRole(), ContextBudget.excerpt(
                        policy.egressText(Sensitivity.SENSITIVE, message.getContent()), 3000))).forEach(history::add);
        try {
            return json.writeValueAsString(history);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Cannot save approved model history", failure);
        }
    }

    private List<ContextMessage> readHistory(String history) {
        try {
            return history == null ? List.of() : json.readValue(history, new TypeReference<>() {});
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Cannot load approved model history", failure);
        }
    }

    private String attachmentContext(Job job) {
        var stored = db.query("""
                SELECT refs_json FROM agent_message WHERE org_id = ? AND conversation_id = ?
                  AND stream_id = ? AND role = 'USER' AND refs_json IS NOT NULL ORDER BY id DESC LIMIT 1
                """, (rs, row) -> rs.getString(1), job.org(), job.conversation(), job.stream());
        if (stored.isEmpty()) return null;
        try {
            List<Map<String, Object>> refs = json.readValue(stored.getFirst(), new TypeReference<>() {});
            return policy.egressText(Sensitivity.SENSITIVE, refsResolver.resolve(refs, toolContext(job)).note());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot load agent attachment references", ex);
        }
    }

    private static String bounded(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length);
    }

    @Transactional
    public boolean complete(UUID id, Completion completion) {
        validateCompletion(completion, false);
        Job job = leased(id, completion.lease());
        if (job == null || ToolContext.MODE_KB.equals(job.mode())) return false;
        var authority = authority(job);
        if (!ready(job, authority) || !leaseLive(id)) return false;

        if ("SUCCESS".equals(completion.status()) && job.model() && rescheduleIfCorrected(job)) return true;
        if ("SUCCESS".equals(completion.status()) && !materialSourcesReadable(job)) {
            terminal(job, "FAILED", authority.username(), false);
            return true;
        }
        switch (completion.status()) {
            case "RETRY" -> retry(job, authority.username());
            case "FAILED" -> terminal(job, "FAILED", authority.username(), true);
            case "SUCCESS" -> {
                String reply = policy.egressText(Sensitivity.SENSITIVE, completion.reply());
                String provider = job.model() ? "python" : "stub";
                finishSuccess(job, authority, reply, provider, !job.model(), List.of());
            }
            default -> throw new IllegalStateException();
        }
        return true;
    }

    @Transactional
    public Boolean complete(UUID id, Completion completion, UUID operation, String hash, UUID knowledgeTurn) {
        var job = lock(id);
        var replay = receipt(job, completion.lease(), "complete", operation, hash);
        if (replay != null) return "true".equals(replay);
        if (job == null) return null;
        boolean replan = false;
        if (ToolContext.MODE_KB.equals(job.mode())) {
            validateCompletion(completion, true);
            job = leased(id, completion.lease());
            if (job == null) return null;
            var identity = authority(job);
            if (!ready(job, identity) || !leaseLive(id)) return null;
            switch (completion.status()) {
                case "RETRY" -> retry(job, identity.username());
                case "FAILED" -> terminal(job, "FAILED", identity.username(), true);
                case "SUCCESS" -> replan = finishKnowledge(job, identity, completion.reply(), knowledgeTurn);
                default -> throw new IllegalStateException();
            }
        } else {
            if (knowledgeTurn != null) throw new BizException(400, "任务结果无效");
            if (!complete(id, completion)) return null;
        }
        saveReceipt(id, completion.lease(), "complete", operation, hash, replan);
        return replan;
    }

    private void validateCompletion(Completion completion, boolean knowledgeAnswer) {
        if (completion == null || !Set.of("SUCCESS", "RETRY", "FAILED").contains(
                Objects.toString(completion.status(), ""))) throw new BizException(400, "任务结果无效");
        String reply = completion.reply();
        if ("SUCCESS".equals(completion.status()) ? (reply == null ? !knowledgeAnswer
                : reply.isBlank() || reply.length() > 2000) : reply != null)
            throw new BizException(400, "任务结果无效");
    }

    private boolean finishKnowledge(Job job, Authority identity, String reply, UUID turnId) {
        var work = knowledgeWork(job);
        if (work == null || !work.turnId().equals(turnId)) throw new BizException(409, "知识问答轮次已变化");
        if (!requests.steeringAfter(job.stream(), work.cursor(), true).isEmpty()) return true;
        if ((reply == null) != work.answer().fragments().isEmpty()) throw new BizException(400, "知识问答结果无效");
        var ctx = toolContext(job);
        var question = SteeringInput.appendTo(job.prompt(), requests.steeringAfter(job.stream(), 0, false));
        var result = knowledge.finish(question, job.conversation(), ctx, work.answer(),
                policy.egressText(Sensitivity.SENSITIVE, reply), reply == null ? null : "python", false);
        requests.markSteeringConsumed(job.stream(), work.cursor());
        finishSuccess(job, identity, result.reply(), result.provider() == null ? "knowledge" : result.provider(),
                false, result.citations());
        return false;
    }

    private void finishSuccess(Job job, Authority identity, String reply, String provider, boolean degraded,
                               List<Map<String, Object>> citations) {
        finishSuccess(job, identity, reply, provider, degraded, citations, List.of());
    }

    private void finishSuccess(Job job, Authority identity, String reply, String provider, boolean degraded,
                               List<Map<String, Object>> citations, List<Map<String, Object>> references) {
        var message = conversations.save(job.conversation(), AgentMessage.ROLE_ASSISTANT, reply, Sensitivity.NORMAL,
                null, null, references, job.stream(), provider, null, job.mode(), citations);
        conversations.touch(job.conversation());
        terminal(job, "SUCCESS", identity.username(), false);
        var extra = new java.util.LinkedHashMap<String, Object>();
        extra.put("messageId", message.getId());
        extra.put("executionState", "SUCCESS");
        extra.put("degraded", degraded);
        extra.put("provider", provider);
        if (!citations.isEmpty()) extra.put("citations", citations);
        if (!references.isEmpty()) extra.put("references", references);
        var prefix = published(job, null);
        boolean continues = prefix != null && prefix.matches(reply);
        String tail = continues ? reply.substring(prefix.length()) : reply;
        int round = continues ? prefix.round() : job.modelCalls() + 1;
        afterCommit(() -> {
            try {
                if (!tail.isEmpty()) events.publish(identity.username(), AgentStreamEvent.messageDelta(job.stream(), 0, round, tail));
                events.publish(identity.username(), AgentStreamEvent.messageDone(job.stream(), 0, reply, extra));
            } finally {
                events.clear(job.stream());
            }
        });
    }

    private boolean materialSourcesReadable(Job job) {
        if (!grpcEnabled || !job.model()) return true;
        var sources = db.query("""
                SELECT DISTINCT response->'material'->>'materialId', response->'material'->>'baseline'
                FROM agent_worker_rpc_receipt WHERE job_id = ? AND attempt = ? AND operation = 'tool'
                  AND response->'material'->>'baseline' IS NOT NULL
                """, (rs, row) -> new com.pams.module.agent.service.AgentMaterialReadService.Source(
                rs.getLong(1), rs.getString(2)), job.id(), job.attempt());
        if (sources.isEmpty()) return true;
        var ctx = toolContext(job);
        return sources.stream().allMatch(source -> materials.stillReadable(ctx, source));
    }

    private String receipt(Job job, LeaseProof proof, String kind, UUID operation, String hash) {
        if (job == null) return null;
        var entries = db.query("""
                SELECT request_hash, COALESCE(response::text, 'null') FROM agent_worker_rpc_receipt
                WHERE job_id = ? AND attempt = ? AND operation = ? AND operation_id = ?
                """, (rs, row) -> List.of(rs.getString(1), rs.getString(2)), job.id(), proof.attempt(), kind, operation);
        if (entries.isEmpty()) return null;
        var identity = authority(job);
        if (!identity.authorized() || identity.cancelled()) throw new BizException(409, "执行租约已失效");
        if (!Objects.equals(hash, entries.getFirst().getFirst())) throw new BizException(409, "操作标识已使用");
        return entries.getFirst().getLast();
    }

    private void saveReceipt(UUID id, LeaseProof proof, String kind, UUID operation, String hash, Object response) {
        try {
            db.update("""
                    INSERT INTO agent_worker_rpc_receipt(job_id, attempt, operation, operation_id, request_hash, response)
                    VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb))
                    """, id, proof.attempt(), kind, operation, hash,
                    response == null ? null : json.writeValueAsString(response));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot encode worker receipt", ex);
        }
    }

    private <T> T decodeReceipt(String response, Class<T> type) {
        try {
            return json.readValue(response, type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot decode worker receipt", ex);
        }
    }

    public List<UUID> due() {
        return db.query("""
                SELECT j.id FROM agent_python_job j JOIN agent_request r ON r.id = j.request_id
                LEFT JOIN sys_user u ON u.id = j.user_id LEFT JOIN organization o ON o.id = j.org_id
                WHERE j.status IN ('QUEUED', 'RUNNING', 'WAITING_INPUT', 'WAITING_CONFIRM') AND
                  ((j.status IN ('QUEUED', 'RUNNING') AND
                     (j.deadline <= clock_timestamp() OR j.lease_until <= clock_timestamp())) OR r.cancelled
                   OR u.id IS NULL OR u.org_id <> j.org_id OR u.status IS DISTINCT FROM 1
                   OR u.deleted <> 0 OR u.role_id IS NULL OR o.id IS NULL OR o.status IS DISTINCT FROM 1
                   OR o.deleted <> 0 OR o.authz_version <> j.authz_version)
                ORDER BY j.deadline LIMIT 50
                """, (rs, row) -> rs.getObject(1, UUID.class));
    }

    @Transactional
    public void recover(UUID id) {
        Job job = lock(id);
        if (job == null || !(ACTIVE.contains(job.status()) || WAITING.contains(job.status()))) return;
        var authority = authority(job);
        if (WAITING.contains(job.status())) {
            if (!authority.authorized() || authority.cancelled()) {
                db.update("""
                        UPDATE agent_task SET status='CANCELLED', finished_at=clock_timestamp(), row_version=row_version+1
                        WHERE id=(SELECT action_id FROM agent_python_job WHERE id=?)
                          AND org_id=? AND user_id=? AND status IN ('WAITING_INPUT','PENDING_CONFIRM','REVIEW_REQUIRED')
                        """, id, job.org(), job.user());
                terminal(job, authority.cancelled() ? "CANCELLED" : "REVOKED", authority.username(), false);
            }
            return;
        }
        if (ready(job, authority) && "RUNNING".equals(job.status()) && !job.leaseLive())
            retry(job, authority.username());
    }

    private boolean ready(Job job, Authority authority) {
        if (!authority.authorized()) terminal(job, "REVOKED", authority.username(), false);
        else if (authority.cancelled()) terminal(job, "CANCELLED", authority.username(), false);
        else if (!job.deadlineLive()) terminal(job, "FAILED", authority.username(), true);
        else return true;
        return false;
    }

    // authority() holds the request row lock through tool dispatch or final commit.
    // Fence the previous lease before dispatching a new attempt with the same request and budgets.
    private boolean rescheduleIfCorrected(Job job) {
        var request = requests.byStream(job.stream()).orElseThrow();
        if (requests.steeringAfter(job.stream(), request.getSteeringConsumed(), false).isEmpty()) return false;
        requeue(job, 0);
        return true;
    }

    private void retry(Job job, String username) {
        if (job.attempt() > RETRY_SECONDS.length) {
            terminal(job, "FAILED", username, true);
            return;
        }
        requeue(job, RETRY_SECONDS[job.attempt() - 1]);
    }

    private void requeue(Job job, int delaySeconds) {
        long version = job.dispatch() + 1;
        db.update("""
                UPDATE agent_python_job SET status = 'QUEUED', lease_token = NULL, lease_until = NULL,
                    dispatch_version = ? WHERE id = ?
                """, version, job.id());
        dispatch(job.id(), version, "work", delaySeconds);
    }

    private void terminal(Job job, String status, String username, boolean dead) {
        db.update("""
                UPDATE agent_python_job SET status = ?, finished_at = clock_timestamp(), prompt = NULL, context_history = NULL,
                    lease_token = NULL, lease_until = NULL WHERE id = ?
                """, status, job.id());
        requests.finish(job.stream(), "REVOKED".equals(status) ? "FAILED" : status);
        if (WAITING.contains(job.status())) updateInteractionMessage(job, "REVOKED".equals(status) ? "FAILED" : status);
        if (dead) dispatch(job.id(), job.dispatch(), "dead", 0);
        if (!"SUCCESS".equals(status)) afterCommit(() -> {
            try {
                if ("CANCELLED".equals(status)) events.publish(username, AgentStreamEvent.aborted(job.stream(), 0));
                if ("FAILED".equals(status)) events.publish(username,
                        AgentStreamEvent.error(job.stream(), 0, "本次执行未完成，请稍后重试。"));
            } finally {
                events.clear(job.stream());
            }
        });
    }

    private Job leased(UUID id, LeaseProof proof) {
        if (proof == null || proof.lease_token() == null) return null;
        Job job = lock(id);
        if (job == null || !"RUNNING".equals(job.status()) || !job.leaseLive()
                || job.org() != proof.org_id() || job.dispatch() != proof.dispatch_version()
                || job.attempt() != proof.attempt() || !proof.lease_token().equals(job.leaseToken())
                || !matchesEvent(job, proof.event_id())) return null;
        return job;
    }

    private boolean leaseLive(UUID id) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT lease_until > clock_timestamp() AND deadline > clock_timestamp()
                FROM agent_python_job WHERE id = ?
                """, Boolean.class, id));
    }

    private boolean matchesEvent(Job job, UUID event) {
        return event != null && Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM agent_python_dispatch WHERE event_id = ? AND job_id = ?
                               AND dispatch_version = ? AND route = 'work')
                """, Boolean.class, event, job.id(), job.dispatch()));
    }

    private Authority authority(Job job) {
        return db.query("""
                SELECT u.username, r.cancelled,
                  u.org_id = ? AND u.status = 1 AND u.deleted = 0 AND u.role_id IS NOT NULL
                    AND o.status = 1 AND o.deleted = 0 AND o.authz_version = ?
                    AND r.org_id = ? AND r.user_id = u.id AND r.authz_version = ?
                    AND r.stream_id = ? AND r.conversation_id = ? AS allowed
                FROM agent_request r JOIN sys_user u ON u.id = ? JOIN organization o ON o.id = ?
                WHERE r.id = ? FOR UPDATE OF r FOR SHARE OF u, o
                """, (rs, row) -> new Authority(rs.getString(1), rs.getBoolean(3), rs.getBoolean(2)),
                job.org(), job.authzVersion(), job.org(), job.authzVersion(), job.stream(), job.conversation(),
                job.user(), job.org(), job.request())
                .stream().findFirst().orElse(new Authority("", false, false));
    }

    private Job lock(UUID id) {
        return db.query("""
                SELECT *, lease_until > clock_timestamp() AS lease_live, deadline > clock_timestamp() AS deadline_live
                FROM agent_python_job WHERE id = ? FOR UPDATE
                """, this::job, id).stream().findFirst().orElse(null);
    }

    private Job job(ResultSet rs, int row) throws SQLException {
        return new Job(rs.getObject("id", UUID.class), rs.getString("request_id"), rs.getLong("org_id"),
                rs.getLong("user_id"), rs.getLong("authz_version"), rs.getLong("conversation_id"),
                rs.getString("stream_id"), rs.getString("mode"), rs.getString("status"),
                rs.getLong("dispatch_version"), rs.getInt("attempt"), rs.getObject("lease_token", UUID.class),
                rs.getBoolean("lease_live"), rs.getBoolean("deadline_live"), rs.getString("prompt"),
                rs.getObject("provider_id", Long.class), rs.getObject("provider_version", Long.class),
                rs.getInt("input_version"), "MODEL".equals(rs.getString("engine")), rs.getString("context_history"),
                rs.getInt("model_calls"), rs.getInt("tool_calls"));
    }

    private void dispatch(UUID job, long version, String route, int delay) {
        db.update("""
                INSERT INTO agent_python_dispatch (event_id, job_id, dispatch_version, route, available_at)
                VALUES (?, ?, ?, ?, clock_timestamp() + make_interval(secs => ?))
                """, UUID.randomUUID(), job, version, route, delay);
    }

    private static void afterCommit(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { action.run(); }
        });
    }
}

package com.pams.module.agent.orchestration;

import com.pams.module.agent.python.LocalPython;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.agent.entity.AgentRun;
import com.pams.module.agent.entity.AgentStep;
import com.pams.module.agent.registry.AgentCatalog;
import com.pams.module.agent.registry.AgentRegistry;
import com.pams.module.agent.stream.AgentEventPublisher;
import com.pams.module.agent.stream.AgentStreamEvent;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 协作入口：生成带显式依赖的计划，交给持久化 DAG 调度器执行。
 * 业务写入由 TaskGate 确认。
 */
@lombok.extern.slf4j.Slf4j
@Service
public class CoordinatorAgent {

    @org.springframework.beans.factory.annotation.Autowired
    private com.pams.module.agent.provider.TaskProviderRegistry providers;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.pams.config.PythonCollaborationGrpc python;
    private final AgentRegistry registry;
    private final AgentRunService runService;
    private final AgentEventPublisher eventPublisher;
    private final DagScheduler dagScheduler;

    public CoordinatorAgent(AgentRegistry registry,
                            AgentRunService runService,
                            AgentEventPublisher eventPublisher,
                            DagScheduler dagScheduler) {
        this.registry = registry;
        this.runService = runService;
        this.eventPublisher = eventPublisher;
        this.dagScheduler = dagScheduler;
    }

    public Blackboard plan(String goal) {
        return pythonPlan(goal == null ? "" : goal, false, "", false);
    }

    /**
     * 一次协作执行的结果：Run（已落库）+ 内存里的黑板。
     *
     * <p>为什么两个都要返回：灵思需要黑板来组织回复，而基准服务需要 Run 的 id 去查步骤。
     * 只在 Run 上存 {@code blackboardJson}、让调用方再反序列化一次是多余的往返。
     */
    public record RunOutcome(AgentRun run, Blackboard blackboard) {
    }

    /**
     * 执行一次协作 Run（C 批次：规划 → 逐步委派专家 → 落库）。
     *
     * @param ctx      工具执行上下文（含发起用户与权限）；为专家执行时以「发起用户身份」鉴权
     * @param streamId 可空；非空时推送协作事件（前端协作视图）
     */
    public AgentRun run(String goal, ToolContext ctx, Long conversationId, String mode, String streamId) {
        return executeRun(start(goal, ctx, conversationId, mode), goal, ctx, streamId, mode).run();
    }

    /**
     * 同 {@link #run}，但把黑板一并返回 —— 灵思需要黑板内容来组织给用户的回复。
     * 与只取 Run 的版本分开，是为了不改变既有调用点与测试的签名。
     */
    public RunOutcome runWithBlackboard(String goal, ToolContext ctx, Long conversationId,
                                        String mode, String streamId) {
        return executeRun(start(goal, ctx, conversationId, mode), goal, ctx, streamId, mode);
    }

    public RunOutcome runWithBlackboard(String goal, ToolContext ctx, Long conversationId,
                                        String mode, String streamId, String context) {
        return executeRun(start(goal,ctx,conversationId,mode),goal,ctx,streamId,mode,context);
    }

    /** 只创建 Run（异步执行入口：先返回 runId/streamId 给前端，再后台执行）。 */
    public AgentRun start(String goal, ToolContext ctx, Long conversationId, String mode) {
        Long userId = ctx == null ? null : ctx.getUserId();
        return runService.startRun(conversationId, userId, goal, mode);
    }

    /** 执行已创建的 Run：规划 → 委派专家 → 落库，返回 Run 与黑板。 */
    public RunOutcome executeRun(AgentRun run, String goal, ToolContext ctx, String streamId, String mode) {
        return executeRun(run,goal,ctx,streamId,mode,"");
    }

    private RunOutcome executeRun(AgentRun run, String goal, ToolContext ctx, String streamId, String mode, String context) {
        final boolean remote;
        Blackboard bb;
        try {
            remote = python != null && providers.collaboration(streamId) != null;
            if (ctx != null && ctx.getRequestId() != null) {
                log.info("agent.scheduler request={} org={} engine={}", ctx.getRequestId(), run.getOrgId(),
                        remote ? "python_collab" : "python_local_collab");
            }
            bb = planWithContext(goal, mode, context, false, remote);
        } catch (RuntimeException failure) {
            runService.finishRun(run.getId(), AgentRun.STATUS_FAILED, new Blackboard());
            throw failure;
        }

        String username = ctx != null && ctx.getLoginUser() != null
                ? ctx.getLoginUser().getUsername() : null;

        // 协调者：规划步骤
        emit(username, streamId, AgentStreamEvent.agentStart(
                streamId, 0, AgentCatalog.COORDINATOR, null, null,
                run.getConversationId()));
        long t0 = System.currentTimeMillis();
        AgentStep step = runService.recordStep(run.getId(), AgentCatalog.COORDINATOR,
                runService.nextSeq(run.getId()), null,
                runService.toJson(java.util.Map.of("goal", goal == null ? "" : goal)),
                runService.toJson(bb.getPlan()), AgentStep.STATUS_SUCCESS, System.currentTimeMillis() - t0);
        long planDuration = System.currentTimeMillis() - t0;
        emit(username, streamId, AgentStreamEvent.agentEnd(
                streamId, 0, AgentCatalog.COORDINATOR,
                step.getId(), AgentStep.STATUS_SUCCESS, planDuration, run.getConversationId()));
        bb.addFinding(AgentCatalog.COORDINATOR, "已生成 " + bb.getPlan().size() + " 步协作计划", 1.0);

        ToolContext runContext = ctx.derive(run.getConversationId(), streamId).withRunId(run.getId());
        bb = ctx.getRequestId() == null
                ? dagScheduler.start(run, bb, runContext)
                : dagScheduler.start(run, bb, runContext, updated -> planWithContext(updated, mode, context, true, remote));
        AgentRun persisted = runService.getOwned(run.getId(), ctx.getUserId());
        run.setStatus(persisted.getStatus());
        run.setBlackboardJson(persisted.getBlackboardJson());
        run.setFinishedAt(persisted.getFinishedAt());
        return new RunOutcome(run, bb);
    }

    private Blackboard planWithContext(String goal, String mode, String context, boolean amended, boolean remote) {
        Blackboard bb = pythonPlan(goal, remote, context, amended);
        bb.setMode(mode);
        return bb;
    }

    private Blackboard pythonPlan(String goal, boolean remote, String context, boolean amended) {
        var allowed = java.util.Set.of(AgentCatalog.RETRIEVAL, AgentCatalog.PLANNING, AgentCatalog.WRITING,
                AgentCatalog.SCHEDULING, AgentCatalog.DATA, AgentCatalog.REVIEWER);
        var enabled = registry.enabled().stream().map(com.pams.module.agent.entity.AgentDefinition::getName)
                .filter(allowed::contains).collect(java.util.stream.Collectors.toSet());
        var request = com.pams.contracts.agent.v1.CollabGoal.newBuilder()
                .setGoal(new com.pams.module.agent.core.PolicyGuard().mask(goal)).addAllEnabled(enabled).build();
        var response = remote ? python.plan(request) : standalonePlan(request);
        Blackboard board = new Blackboard();
        board.setPythonScheduled(true);
        board.setLocalPython(!remote);
        board.setGoal(goal);
        int reads = 0;
        if (response.getStepsCount() > CollaborationRouter.MAX_EXPERTS + 1)
            throw new IllegalStateException("协作计划超出节点预算");
        for (var step : response.getStepsList()) {
            int key = board.getPlan().size() + 1;
            boolean retrieval = AgentCatalog.RETRIEVAL.equals(step.getExpert());
            boolean permitted = retrieval ? enabled.contains(step.getExpert()) && ++reads <= 2
                    : enabled.remove(step.getExpert());
            if (!permitted || step.getInstruction().isBlank()
                    || step.getInstruction().length() > 1024 || step.getDependenciesCount() >= key
                    || step.getDependenciesList().stream().anyMatch(dep -> dep < 1 || dep >= key)
                    || step.getDependenciesList().stream().distinct().count() != step.getDependenciesCount()) {
                throw new IllegalStateException("协作计划无效");
            }
            var item = new Blackboard.PlanItem();
            item.setId(key);
            item.setAgent(step.getExpert());
            item.setTask(step.getInstruction());
            item.setDependsOn(step.getDependenciesList());
            board.getPlan().add(item);
        }
        if (!remote && board.getPlan().isEmpty()) return board;
        if (board.getPlan().isEmpty()) throw new IllegalStateException("没有可执行的协作专家");
        var tasks = LocalPython.decide("tasks", Map.of("goal", goal, "amended", amended,
                "context", context == null ? "" : context,
                "steps", board.getPlan().stream().map(Blackboard.PlanItem::getTask).toList()));
        if (tasks.size() != board.getPlan().size()) throw new IllegalStateException("协作任务数量不一致");
        for (int i = 0; i < tasks.size(); i++) board.getPlan().get(i).setTask(tasks.get(i).asText());
        WorkItemState.validate(board.getPlan());
        return board;
    }

    private com.pams.contracts.agent.v1.CollabPlan standalonePlan(com.pams.contracts.agent.v1.CollabGoal request) {
        try (var runtime = new LocalPython()) {
            var steps = runtime.exchange(Map.of("goal", request.getGoal(), "enabled", request.getEnabledList()));
            var plan = com.pams.contracts.agent.v1.CollabPlan.newBuilder();
            for (var step : steps) {
                var item = plan.addStepsBuilder().setExpert(step.required("expert").asText())
                        .setInstruction(step.required("instruction").asText());
                step.required("dependencies").forEach(dep -> item.addDependencies(dep.asInt()));
            }
            return plan.build();
        }
    }

    private void emit(String username, String streamId, AgentStreamEvent event) {
        if (streamId != null && username != null) {
            eventPublisher.publish(username, event);
        }
    }

}

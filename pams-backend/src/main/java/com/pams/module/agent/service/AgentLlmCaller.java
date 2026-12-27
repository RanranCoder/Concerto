package com.pams.module.agent.service;

import com.pams.module.agent.python.LocalPython;

import com.pams.module.agent.config.AgentProperties;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.agent.llm.LlmProvider;
import com.pams.module.agent.stream.AgentEventPublisher;
import com.pams.module.agent.stream.AgentStreamEvent;
import com.pams.module.agent.stream.ThinkingTrace;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 一次 LLM 调用（含重试 1 次 + 降级 + 字符流推送）。
 *
 * <h3>为什么从编排器里抽出来</h3>
 * 两条流水线都需要它：办事型（工具循环，{@code AgentOrchestrator}）
 * 与资料型（知识库问答，{@code KbPipeline}）。抽出来的直接动因是**消除循环依赖**
 * （KbPipeline 需要它、编排器又需要 KbPipeline），但即使没有这个动因也该抽：
 * 这里的三件事都踩过坑，**复制一份就等于埋一个"两条链路行为分叉"的隐患**：
 * <ol>
 *   <li><b>round 语义</b>：重试 → {@code round+1000}，降级 → {@code round+2000}。
 *       前端"遇 round 变化即清空已拼装回复"，所以每次"重新生成一段文本"都必须换 round。</li>
 *   <li><b>DeltaBatch 双阈值合并</b>：长度 24 字符 或 60ms。一个 token 一条 WS 消息
 *       会把 STOMP 连接与前端渲染都打爆。</li>
 *   <li><b>降级也走同一套拼装逻辑</b>：用 {@link #emitWhole} 把整段文本当成
 *       "一个 round 只有一条 delta"，而不是给降级单独写渲染分支。</li>
 * </ol>
 */
@Slf4j
@Service
public class AgentLlmCaller {

    private final LlmProvider primaryProvider;
    private final LlmProvider stubProvider;
    private final AgentProperties props;
    private final AgentEventPublisher publisher;
    private final ThinkingTrace thinkingTrace;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.pams.module.agent.provider.TaskProviderRegistry taskProviders;

    public void beginTask(String stream, ToolContext ctx) {
        if (taskProviders != null) taskProviders.begin(stream, ctx.getLoginUser().getOrgId());
    }
    public void endTask(String stream) { if (taskProviders != null) taskProviders.release(stream); }
    private LlmProvider selected(String stream) { return taskProviders == null ? primaryProvider : taskProviders.get(stream); }
    private int contextWindow(LlmProvider provider) {
        Integer window = provider.contextWindowTokens();
        return window == null || window <= 0 ? props.getContextWindowTokens() : window;
    }
    @org.springframework.beans.factory.annotation.Autowired(required=false) private AgentEvaluationMeter evaluation;
    @org.springframework.beans.factory.annotation.Autowired
    private com.pams.module.agent.llm.LlmCancellation cancellation = new com.pams.module.agent.llm.LlmCancellation();

    public AgentLlmCaller(LlmProvider primaryProvider,
                          @Qualifier("stubProvider") LlmProvider stubProvider,
                          AgentProperties props,
                          AgentEventPublisher publisher,
                          ThinkingTrace thinkingTrace) {
        this.primaryProvider = primaryProvider;
        this.stubProvider = stubProvider;
        this.props = props;
        this.publisher = publisher;
        this.thinkingTrace = thinkingTrace;
    }

    /**
     * 调 LLM。
     *
     * @param specs 工具清单；**知识库问答传空列表** —— 空 specs 意味着模型不会产出 tool_calls，
     *              这正是"对话档位没有工具"的物理体现，而不是靠 prompt 请求它别调
     * @param round 本轮序号（从 0 起）；调用方只在"需要重新生成一段文本"时才递增
     */
    public LlmProvider.ChatResponse callLlm(List<LlmProvider.ChatMessage> messages,
                                           List<LlmProvider.ToolSpec> specs,
                                           ToolContext ctx, String streamId, int round) {
        if(streamId!=null && publisher.isAborted(streamId)) throw new java.util.concurrent.CancellationException();
        final LlmProvider primaryProvider = selected(streamId);
        LlmProvider.ChatRequest req = new LlmProvider.ChatRequest(
                new ContextBudget(props, contextWindow(primaryProvider)).fit(messages, specs), specs, props.getTemperature(), props.getMaxTokens());

        return invoke(streamId, primaryProvider, false, offset -> {
            var output = new DeltaBatch(ctx, streamId, round + offset);
            var thoughts = new ReasoningBatch(ctx, streamId, round + offset);
            try {
                LlmProvider.ChatResponse resp = cancellation.call(streamId,()->streamId!=null && publisher.isAborted(streamId),props.getTimeoutMs(),
                    ()->observed(streamId,req,r->primaryProvider.chatStream(r, piece -> {
                        thoughts.flush();
                        output.accept(piece);
                    }, thoughts::accept)));
                thoughts.finish();
                output.flush();
                return resp;
            } catch (RuntimeException failure) {
                output.discard();
                thoughts.discard();
                throw failure;
            }
        }, () -> emitWhole(observed(streamId,req,this::safeStub), ctx, streamId, round + 2000));
    }

    private LlmProvider.ChatResponse invoke(String stream, LlmProvider provider, boolean remote,
            java.util.function.IntFunction<LlmProvider.ChatResponse> model,
            java.util.function.Supplier<LlmProvider.ChatResponse> fallback) {
        var actions = LocalPython.decide("attempts", java.util.Map.of(
                "remote", remote, "stub", "stub".equals(provider.name())));
        int attempts = 0;
        RuntimeException failure = null;
        for (var action : actions) {
            if (stream != null && publisher.isAborted(stream)) throw new java.util.concurrent.CancellationException();
            switch (action.asText()) {
                case "model" -> {
                    if (++attempts > 2) throw new IllegalStateException("模型调用超限");
                    try {
                        return model.apply((attempts - 1) * 1000);
                    } catch (AgentEvaluationMeter.LimitExceeded | java.util.concurrent.CancellationException stop) {
                        throw stop;
                    } catch (RuntimeException error) {
                        failure = error;
                        log.warn("模型调用失败：attempt={} type={}", attempts, error.getClass().getSimpleName());
                    }
                }
                case "stub" -> {
                    if (remote) throw new IllegalStateException("远程任务不可切换服务");
                    return fallback.get();
                }
                case "fail" -> throw new IllegalStateException("专家模型推理未完成", failure);
                default -> throw new IllegalStateException("无效的模型调用指令");
            }
        }
        throw new IllegalStateException("模型调用缺少终态", failure);
    }

    /** Specialist output is task-local and must not enter the shared final-answer delta channel. */
    public LlmProvider.ChatResponse callIsolated(List<LlmProvider.ChatMessage> messages,
                                               List<LlmProvider.ToolSpec> specs, String streamId) {
        return callIsolated(messages, specs, streamId, collaboration(streamId));
    }

    public LlmProvider.ChatResponse callKnowledge(List<LlmProvider.ChatMessage> messages, String streamId) {
        return callIsolated(messages, List.of(), streamId, null);
    }

    private LlmProvider collaboration(String streamId) {
        return taskProviders == null ? null : taskProviders.collaboration(streamId);
    }

    private LlmProvider.ChatResponse callIsolated(List<LlmProvider.ChatMessage> messages,
                                                 List<LlmProvider.ToolSpec> specs, String streamId, LlmProvider remote) {
        final LlmProvider primaryProvider = remote == null ? selected(streamId) : remote;
        LlmProvider.ChatRequest req = new LlmProvider.ChatRequest(new ContextBudget(props, contextWindow(primaryProvider)).fit(messages,specs),specs,props.getTemperature(),props.getMaxTokens());
        return invoke(streamId, primaryProvider, remote != null, offset -> {
            var response = cancellation.call(streamId, () -> streamId != null && publisher.isAborted(streamId),
                    props.getTimeoutMs(), () -> observed(streamId, req, primaryProvider::chat));
            if (streamId != null && publisher.isAborted(streamId)) throw new java.util.concurrent.CancellationException();
            if (remote == null) return response;
            return new LlmProvider.ChatResponse(response.content(), response.toolCalls(),
                    "python", response.degraded(), response.reasoningContent(), response.usage(), response.model(),
                    response.finishReason(), response.nativeItems());
        }, () -> observed(streamId, req, this::safeStub));
    }

    /** Optional compaction gets one bounded attempt, never delays chat through retry + fallback. */
    public LlmProvider.ChatResponse callSummary(List<LlmProvider.ChatMessage> messages, String streamId) {
        final LlmProvider primaryProvider = selected(streamId);
        if(streamId!=null && publisher.isAborted(streamId)) throw new java.util.concurrent.CancellationException();
        var req=new LlmProvider.ChatRequest(new ContextBudget(props, contextWindow(primaryProvider)).fit(messages,List.of()),List.of(),props.getTemperature(),
                Math.max(1,Math.min(props.getMaxTokens(),props.getContextSummaryMaxTokens())));
        if("stub".equals(primaryProvider.name())) return observed(streamId,req,this::safeStub);
        return cancellation.call(streamId,()->streamId!=null && publisher.isAborted(streamId),
                Math.max(1,Math.min(props.getTimeoutMs(),props.getContextSummaryTimeoutMs())),
                ()->observed(streamId,req,primaryProvider::chat));
    }
    /** One bounded, tool-free planning attempt. The caller owns the single optional repair. */
    public LlmProvider.ChatResponse callPlanning(List<LlmProvider.ChatMessage> messages,String streamId) {
        var remote = collaboration(streamId);
        final LlmProvider provider = remote == null ? selected(streamId) : remote;
        int max=Math.max(1,Math.min(2048,props.getMaxTokens()));
        int input=0;
        for(var message:messages){
            input+=ContextBudget.tokens(java.util.Objects.toString(message.content(),""));
            try{if(message.nativeItems()!=null && !message.nativeItems().isEmpty())input+=ContextBudget.tokens(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(message.nativeItems()));}
            catch(Exception e){throw new IllegalArgumentException("Planning context native state cannot be budgeted",e);}
        }
        if(input+max+props.getContextSafetyTokens()>contextWindow(provider)) throw new IllegalArgumentException("Planning context budget exceeded");
        var req=new LlmProvider.ChatRequest(messages,List.of(),0.0,max);
        if("stub".equals(provider.name())) return observed(streamId,req,this::safeStub);
        return cancellation.call(streamId,()->streamId!=null && publisher.isAborted(streamId),Math.max(1,Math.min(15000,props.getTimeoutMs())),()->observed(streamId,req,provider::chat));
    }

    private LlmProvider.ChatResponse observed(String stream,LlmProvider.ChatRequest req,java.util.function.Function<LlmProvider.ChatRequest,LlmProvider.ChatResponse> call) {
        int cap=evaluation==null?req.maxTokens():evaluation.before(stream,req.maxTokens());
        var limited=new LlmProvider.ChatRequest(req.messages(),req.tools(),req.temperature(),cap);
        long started=System.nanoTime();
        try {
            var response=call.apply(limited);
            if(evaluation!=null)evaluation.record(stream,response,(System.nanoTime()-started)/1000000,false);
            return response;
        } catch(RuntimeException e) {
            if(evaluation!=null)evaluation.record(stream,null,(System.nanoTime()-started)/1000000,true);
            throw e;
        }
    }

    /**
     * 非流式结果的整段推送（降级路径用）：语义上等价于"一个 round 只有一条 delta"，
     * 让降级回复也走同一套前端拼装逻辑，而不是给降级单独写一条渲染分支。
     */
    LlmProvider.ChatResponse emitWhole(LlmProvider.ChatResponse resp, ToolContext ctx,
                                       String streamId, int round) {
        String text = resp.content();
        if (text != null && !text.isEmpty()) {
            emit(ctx, AgentStreamEvent.messageDelta(streamId, 0, round, text));
        }
        return resp;
    }

    /**
     * 首段立即发送，后续增量按长度和到达间隔合并。
     *
     * <p>短而快的时候攒着，长或慢就立刻发，体感延迟控制在几十毫秒内。
     */
    private class DeltaBatch {
        private static final int MAX_CHARS = 24;
        private static final long MAX_MS = 60;

        private final ToolContext ctx;
        private final String streamId;
        private final int round;
        private final StringBuilder buf = new StringBuilder();
        private long lastFlush = System.currentTimeMillis();
        private boolean sent;
        private boolean discarded;

        DeltaBatch(ToolContext ctx, String streamId, int round) {
            this.ctx = ctx;
            this.streamId = streamId;
            this.round = round;
        }

        void accept(String piece) {
            if(streamId!=null && publisher.isAborted(streamId)) throw new java.util.concurrent.CancellationException();
            if (discarded || piece == null || piece.isEmpty()) return;
            buf.append(piece);
            if (!sent || buf.length() >= MAX_CHARS || System.currentTimeMillis() - lastFlush >= MAX_MS) flush();
        }

        void flush() {
            if (discarded || buf.length() == 0) return;
            emit(ctx, AgentStreamEvent.messageDelta(streamId, 0, round, buf.toString()));
            sent = true;
            buf.setLength(0);
            lastFlush = System.currentTimeMillis();
        }

        /** 调用失败：已攒的片段作废（下一个 round 会重发完整文本） */
        void discard() {
            discarded = true;
            buf.setLength(0);
        }
    }

    /**
     * 推理摘要首段立即发送，后续按长度和到达间隔合并。
     *
     * <p>为什么不复用 DeltaBatch：两条流的<b>落点不同</b>。
     * 正文进 MESSAGE_DELTA（前端拼装答复）；推理既要实时推 THINKING_DELTA，
     * 又要**全量**写进 {@link ThinkingTrace} 供收官落库（合并后的片段无法还原原文，
     * 所以进 trace 的是未合并的增量）。混在一个类里会让"谁负责丢弃半截内容"变得含糊。
     */
    private class ReasoningBatch {
        private static final int MAX_CHARS = 48;
        private static final long MAX_MS = 80;

        private final ToolContext ctx;
        private final String streamId;
        private final int round;
        private final StringBuilder buf = new StringBuilder();
        private long lastFlush = System.currentTimeMillis();
        private boolean sent;
        private boolean discarded;

        ReasoningBatch(ToolContext ctx, String streamId, int round) {
            this.ctx = ctx;
            this.streamId = streamId;
            this.round = round;
            thinkingTrace.begin(streamId, round);
        }

        void accept(String piece) {
            if(streamId!=null && publisher.isAborted(streamId)) throw new java.util.concurrent.CancellationException();
            if (discarded || piece == null || piece.isEmpty()) return;
            thinkingTrace.append(streamId, round, piece);
            buf.append(piece);
            if (!sent || buf.length() >= MAX_CHARS || System.currentTimeMillis() - lastFlush >= MAX_MS) flush();
        }

        void flush() {
            if (discarded || buf.length() == 0) return;
            emit(ctx, AgentStreamEvent.thinkingDelta(streamId, 0, round, buf.toString()));
            sent = true;
            buf.setLength(0);
            lastFlush = System.currentTimeMillis();
        }

        /** 正常收尾：把尾巴推出去并记结束时间（折叠态的"第 N 段 · 耗时"依赖它） */
        void finish() {
            flush();
            thinkingTrace.end(streamId, round);
        }

        /** 调用失败：这一轮的推理作废（重试换 round 会重发，留着就会出现两段半截推理） */
        void discard() {
            discarded = true;
            buf.setLength(0);
            thinkingTrace.drop(streamId, round);
        }
    }

    private LlmProvider.ChatResponse safeStub(LlmProvider.ChatRequest req) {        try {
            LlmProvider.ChatResponse r = stubProvider.chat(req);
            if (r.degraded()) return r;
            return new LlmProvider.ChatResponse(r.content(), r.toolCalls(), "stub", true);
        } catch (Exception e) {
            log.error("灵思兜底 provider 也失败", e);
            return LlmProvider.ChatResponse.stub(
                    "当前无法连接到智能服务，请稍后再试。你仍可正常使用系统中的各项业务功能。");
        }
    }

    /** 推事件（用户定向队列）。推送失败不阻断主链路 */
    private void emit(ToolContext ctx, AgentStreamEvent event) {
        if (ctx == null || ctx.getLoginUser() == null) return;
        publisher.publish(ctx.getLoginUser().getUsername(), event);
    }
}

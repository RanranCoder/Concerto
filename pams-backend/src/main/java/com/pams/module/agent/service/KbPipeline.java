package com.pams.module.agent.service;

import com.pams.module.agent.python.LocalPython;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.module.agent.core.CitationMapper;
import com.pams.module.agent.core.KbPrompts;
import com.pams.module.agent.core.PolicyGuard;
import com.pams.module.agent.core.Sensitivity;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.agent.llm.LlmProvider;
import com.pams.module.agent.stream.AgentEventPublisher;
import com.pams.module.agent.stream.AgentStreamEvent;
import com.pams.module.agent.stream.ThinkingTrace;
import com.pams.module.knowledge.entity.KbRetrievalLog;
import com.pams.module.knowledge.repository.KbRetrievalLogRepository;
import com.pams.module.knowledge.retriever.ScoredChunk;
import com.pams.module.knowledge.service.KnowledgeQuery;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识库问答流水线（灵思「对话」档位）。
 *
 * <h3>为什么是独立流水线，而不是"给工具循环开一个只读工具"</h3>
 * <table>
 *   <tr><td>确定性</td><td>检索一次、生成一次，不依赖模型决定检索几轮</td></tr>
 *   <tr><td>延迟</td><td>一轮 LLM 调用 + 一次检索，TTFE 与总时长可预估</td></tr>
 *   <tr><td>安全</td><td><b>没有工具循环 = 不存在被诱导调工具的可能</b>。比"靠可见性过滤挡住"更彻底</td></tr>
 *   <tr><td>可审计</td><td>一次问答一条检索记录，行数固定</td></tr>
 * </table>
 * 代价是没有多跳能力（一期接受，见方案 §1.5）。
 *
 * <h3>五步，每一步都有对应的闸口</h3>
 * <pre>
 * ① 推 THINKING（TTFE 起算，必须在检索之前）
 * ② 检索 + 权限复核（闸口 A：粗筛在 SQL、复核回源）
 * ③ 无依据 → 直接拒答，**不调 LLM**（省钱、且避免模型硬编）
 * ④ 片段过 PolicyGuard（闸口 B：唯一出网口）→ 拼 prompt → 暂存答复并复核访问权限
 * ⑤ 服务端回填引用（模型只写编号）；零引用**不静默通过**（闸口 C）
 * </pre>
 */
@Slf4j
@Service
public class KbPipeline {
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy private LongTermMemory longTermMemory;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.pams.module.permission.service.TenantAuthorizationService authorization;

    /** 引用卡片段摘要的截断长度（不等于给 LLM 的片段长度） */
    private static final int SNIPPET_CHARS = 240;

    @org.springframework.beans.factory.annotation.Autowired
    private com.pams.module.knowledge.repository.KbSnapshotRepository snapshots;
    @org.springframework.beans.factory.annotation.Autowired
    private com.pams.module.knowledge.snapshot.SnapshotSpecRegistry specs;
    @org.springframework.beans.factory.annotation.Autowired
    private com.pams.module.knowledge.source.ActivityPlanSource plans;
    private final KnowledgeQuery knowledgeQuery;
    private final CitationMapper citationMapper;
    private final PolicyGuard policyGuard;
    private final AgentEventPublisher publisher;
    private final KbRetrievalLogRepository logRepository;
    /**
     * 一次 LLM 调用（重试/降级/字符流）。
     *
     * <p>依赖 {@link AgentLlmCaller} 而**不是**编排器：编排器已经依赖本类，
     * 反向依赖会构成循环。抽成独立组件比 {@code @Lazy} 硬解更好 ——
     * 它把这层关系表达成"两条流水线共用一个能力"，而不是"两个类互相需要"。
     */
    private final AgentLlmCaller llmCaller;
    /** 思维链暂存：对话档位的旁白（「已找到 N 条相关依据」）也要落库，否则刷新即丢（V36） */
    private final ThinkingTrace thinkingTrace;
    private final ObjectMapper mapper = new ObjectMapper();

    public KbPipeline(KnowledgeQuery knowledgeQuery,
                      CitationMapper citationMapper,
                      PolicyGuard policyGuard,
                      AgentEventPublisher publisher,
                      KbRetrievalLogRepository logRepository,
                      AgentLlmCaller llmCaller,
                      ThinkingTrace thinkingTrace) {
        this.knowledgeQuery = knowledgeQuery;
        this.citationMapper = citationMapper;
        this.policyGuard = policyGuard;
        this.publisher = publisher;
        this.logRepository = logRepository;
        this.llmCaller = llmCaller;
        this.thinkingTrace = thinkingTrace;
    }

    /**
     * 跑一次知识库问答。
     *
     * <p>调用前提（由编排器保证）：会话已建立、{@code ctx} 已 derive、
     * 用户消息已落库、THINKING 已推。
     *
     * @return 答复与依据；落库与 MESSAGE_DONE 由编排器统一做
     *         （避免两条链路各写一份"收官逻辑"而漂移）
     */
    public KbOutcome run(String question, Long convId, ToolContext ctx, String streamId) {
        try (var runtime = new LocalPython()) {
            String policy = runtime.exchange(Map.of("knowledge", true)).required("policy").asText();
            return run(question, convId, ctx, streamId, policy);
        }
    }

    KbOutcome run(String question, Long convId, ToolContext ctx, String streamId, String policy) {
        var prepared = prepare(question, ctx);
        emitNote(ctx, streamId, prepared.retrieval().usable() ? "正在核验知识库依据…" : "知识库里没有找到相关依据");
        prepared = review(prepared, ctx);
        if (prepared.fragments().isEmpty()) return finish(question, convId, ctx, prepared, "", null, false);
        var messages = modelMessages(question, prepared, ctx, policy);
        var response = llmCaller.callKnowledge(messages, streamId);
        return finish(question, convId, ctx, prepared, response.content(), response.provider(), response.degraded());
    }

    public PreparedAnswer prepare(String question, ToolContext ctx) {
        long startedAt = System.currentTimeMillis();
        var outcome = knowledgeQuery.retrieve(question, authorization == null ? ctx : authorization.refresh(ctx));
        var safe = outcome.usable() ? KbPrompts.selectFragments(egressFragments(refreshSources(question,outcome.allowed()))) : List.<ScoredChunk>of();
        // Audit retains hit identities. Only the selected and filtered model input retains fragment text.
        var hits = outcome.allowed().stream().map(c -> new ScoredChunk(c.id(), c.sourceType(), c.sourceId(),
                c.sourceKey(), c.seq(), null, c.path(), null, null, null, null, c.score())).toList();
        var diagnostics = new KnowledgeQuery.RetrievalOutcome(hits, outcome.hitCount(), outcome.filteredCount(),
                outcome.topScore(), outcome.scanMs(), outcome.skipReason());
        return new PreparedAnswer(diagnostics, safe, startedAt, false, null);
    }

    public PreparedAnswer prepareWorker(String question, ToolContext ctx) {
        var prepared = prepare(question, ctx);
        if (prepared.fragments().isEmpty()) return prepared;
        var digest = knowledgeQuery.sourceDigest(prepared.fragments(), ctx);
        if (digest == null) return prepared.revoke();
        return new PreparedAnswer(prepared.retrieval(), prepared.fragments(), prepared.startedAt(), false, digest);
    }

    public PreparedAnswer review(PreparedAnswer prepared, ToolContext ctx) {
        if (prepared.fragments().isEmpty()) return prepared;
        var current = authorization == null ? ctx : authorization.refresh(ctx);
        boolean allowed = prepared.sourceDigest() == null
                ? knowledgeQuery.stillAccessible(prepared.fragments(), current)
                : prepared.sourceDigest().equals(knowledgeQuery.sourceDigest(prepared.fragments(), current));
        return allowed ? prepared : prepared.revoke();
    }

    public List<LlmProvider.ChatMessage> modelMessages(String question, PreparedAnswer prepared, ToolContext ctx) {
        return modelMessages(question, prepared, ctx, "");
    }

    private List<LlmProvider.ChatMessage> modelMessages(String question, PreparedAnswer prepared, ToolContext ctx, String policy) {
        List<LlmProvider.ChatMessage> messages = new ArrayList<>();
        messages.add(LlmProvider.ChatMessage.text("system", LocalPython.decide("knowledge",
                Map.of("system", KbPrompts.KB_SYSTEM, "policy", policy)).asText()));
        if(longTermMemory!=null) try {
            String preferences=policyGuard.egressText(Sensitivity.SENSITIVE, longTermMemory.context(ctx,question));
            if(!preferences.isBlank())messages.add(LlmProvider.ChatMessage.text("user",preferences));
        } catch(RuntimeException e) { log.warn("Long-term memory unavailable in KB: {}",e.getClass().getSimpleName()); }
        messages.add(LlmProvider.ChatMessage.text("user", KbPrompts.buildUserMessage(
                policyGuard.egressText(Sensitivity.SENSITIVE, question), prepared.fragments())));
        return messages;
    }

    public KbOutcome finish(String question, Long convId, ToolContext ctx, PreparedAnswer snapshot,
                            String reply, String provider, boolean degraded) {
        var prepared = review(snapshot, ctx);
        var safe = prepared.fragments();
        if (safe.isEmpty()) return noEvidence(question, convId, ctx, prepared);
        if (reply == null) reply = "";
        CitationMapper.MapResult mapped = citationMapper.map(reply, safe, SNIPPET_CHARS);
        String skipReason = null;
        if (mapped.empty() && !reply.isBlank()) {
            // 零引用不静默通过：附提示而**不是**判死（模型有时把依据融进叙述忘了标编号，
            // 答案本身可能是对的，直接判死会误伤）
            reply = reply + KbPrompts.NO_CITATION_NOTICE;
            skipReason = KbRetrievalLog.SKIP_NO_CITATION;
        }

        // Citation selection can cross a service boundary, so recheck just before releasing the mapped answer.
        prepared = review(prepared, ctx);
        if (prepared.revoked()) return noEvidence(question, convId, ctx, prepared);
        List<Map<String, Object>> citationMaps = toMaps(mapped.citations());
        for(var citation:citationMaps) {
            var fragment=safe.get(((Number)citation.get("index")).intValue()-1);
            citation.put("inputFragment",KbPrompts.fragmentMetadata(fragment));
        }
        writeLog(ctx, convId, question, prepared.retrieval(), safe.size(), skipReason,
                provider, degraded, System.currentTimeMillis() - prepared.startedAt(), safe);
        return new KbOutcome(reply, provider, degraded, citationMaps);
    }

    private KbOutcome noEvidence(String question, Long convId, ToolContext ctx, PreparedAnswer prepared) {
        writeLog(ctx, convId, question, prepared.retrieval(), 0, prepared.revoked() ? "access_changed" : null,
                null, false, System.currentTimeMillis() - prepared.startedAt(), List.of());
        return new KbOutcome(KbPrompts.noEvidenceReply(question), null, false, List.of());
    }

    /* ------------------------------------------------------------------ 内部 */

    /**
     * 片段出网（闸口 B）。
     *
     * <p>逐片段按自己的 sensitivity 过闸口：{@code restricted} 的片段**整条丢弃**
     * （而不是替换成占位——占位会让模型以为"这里有个片段但看不到"，进而编内容）。
     */
    // Only refresh permission-filtered hits, before the normal egress policy.
    private List<ScoredChunk> refreshSources(String question,List<ScoredChunk> hits) {
        boolean realtime=question!=null && question.matches("(?s).*(当前|现在|实时|目前|今天|最新|多少|几场|几人).*");
        List<ScoredChunk> refreshed=new ArrayList<>();
        for(var hit:hits) {
            if(realtime && "snapshot".equals(hit.sourceType()) && snapshots!=null) {
                var snapshot=snapshots.findById(hit.sourceId()).orElse(null);
                if(snapshot==null) continue;
                var spec=specs.byCode(snapshot.getSpecCode());
                if(spec==null) continue;
                var content=spec.narrator().apply(snapshot.getScopeId());
                if(content==null) continue;
                refreshed.add(new ScoredChunk(hit.id(),hit.sourceType(),hit.sourceId(),hit.sourceKey(),hit.seq(),
                        snapshot.getTitle()+" · 业务实时查询",hit.path(),content,hit.tier(),hit.sensitivity(),
                        java.time.LocalDateTime.now(com.pams.common.BusinessTime.ZONE),hit.score()));
            } else if("activity_plan".equals(hit.sourceType()) && plans!=null) {
                var docs=plans.extractOne(hit.sourceId());
                if(docs.isEmpty()) continue;
                var doc=docs.getFirst();
                // A stale chunk must never inherit the date or version of newly edited content.
                if(hit.asOf()==null || doc.asOf()==null || !hit.asOf().withNano(0).equals(doc.asOf().withNano(0))) continue;
                refreshed.add(new ScoredChunk(hit.id(),hit.sourceType(),hit.sourceId(),hit.sourceKey(),hit.seq(),
                        doc.title(),null,hit.content(),hit.tier(),hit.sensitivity(),hit.asOf(),hit.score()));
            } else refreshed.add(hit);
        }
        return refreshed;
    }

    private List<ScoredChunk> egressFragments(List<ScoredChunk> allowed) {
        List<ScoredChunk> out = new ArrayList<>(allowed.size());
        for (ScoredChunk c : allowed) {
            String content = "activity_plan".equals(c.sourceType())
                    ? com.pams.module.knowledge.source.PlanSectionText.readable(c.content()) : c.content();
            String text = policyGuard.egressText(Sensitivity.of(c.sensitivity()), content);
            if (text == null) {
                log.warn("知识库片段被出网闸口拦下（restricted）：{}:{} seq={}",
                        c.sourceType(), c.sourceId(), c.seq());
                continue;
            }
            var sensitivity = Sensitivity.of(c.sensitivity());
            out.add(new ScoredChunk(c.id(), c.sourceType(), c.sourceId(), c.sourceKey(), c.seq(),
                    policyGuard.egressText(sensitivity, c.title()), policyGuard.egressText(sensitivity, c.path()),
                    text, c.tier(), c.sensitivity(), c.asOf(), c.score()));
        }
        return out;
    }

    private void emitNote(ToolContext ctx, String streamId, String note) {
        if (ctx == null || ctx.getLoginUser() == null) return;
        // 先收集再发送：否则事件已到前端而落库快照里没有，刷新后少一行（与编排器同一约定）
        thinkingTrace.note(streamId, note);
        publisher.publish(ctx.getLoginUser().getUsername(),
                AgentStreamEvent.thinking(streamId, 0, note));
    }

    private List<Map<String, Object>> toMaps(List<CitationMapper.KnowledgeCitation> citations) {
        List<Map<String, Object>> out = new ArrayList<>(citations.size());
        for (CitationMapper.KnowledgeCitation c : citations) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("index", c.index());
            m.put("sourceType", c.sourceType());
            m.put("sourceId", c.sourceId());
            m.put("sourceTitle", c.sourceTitle());
            m.put("path", c.path());
            m.put("snippet", c.snippet());
            m.put("link", c.link());
            m.put("asOf", c.asOfDate());          // 前端展示"数据截至 YYYY-MM-DD"
            m.put("revoked", false);
            out.add(m);
        }
        return out;
    }

    /**
     * 落检索记录。
     *
     * <p><b>失败绝不能影响问答</b>：记录是为了审计与运营，不该成为主链路的故障点，
     * 所以整体 try/catch（与 {@code safeAudit} 同一条思路）。
     */
    private void writeLog(ToolContext ctx, Long convId, String question,
                          KnowledgeQuery.RetrievalOutcome outcome, int allowedCount,
                          String skipReason, String provider, boolean degraded, long totalMs,List<ScoredChunk> input) {
        try {
            KbRetrievalLog row = new KbRetrievalLog();
            row.setUserId(ctx.getUserId());
            row.setConversationId(convId);
            row.setStreamId(ctx.getStreamId());
            row.setQueryText(policyGuard.mask(question));      // 用户原话可能含个人信息
            row.setRawQuestion(policyGuard.mask(question));
            row.setMode(ctx.getMode());
            row.setHitCount(outcome.hitCount());
            row.setAllowedCount(allowedCount);
            row.setFilteredCount(outcome.filteredCount());
            row.setTopScore(BigDecimal.valueOf(outcome.topScore()));
            row.setScanMs((int) outcome.scanMs());
            row.setTotalMs((int) totalMs);
            row.setSkipReason(skipReason);
            row.setProvider(provider);
            row.setDegraded(degraded ? 1 : 0);
            row.setHitsJson(buildHitsJson(outcome.allowed()));
            row.setInputFragmentsJson(mapper.writeValueAsString(input.stream().map(KbPrompts::fragmentMetadata).toList()));
            row.setCreatedAt(LocalDateTime.now());
            logRepository.save(row);
        } catch (Exception e) {
            log.warn("知识库检索记录落库失败（不影响问答）：{}", e.getMessage());
        }
    }

    private String buildHitsJson(List<ScoredChunk> allowed) {
        try {
            List<Map<String, Object>> hits = new ArrayList<>(allowed.size());
            for (ScoredChunk c : allowed) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("sourceType", c.sourceType());
                m.put("sourceId", c.sourceId());
                m.put("sourceKey", c.sourceKey());
                m.put("seq", c.seq());
                m.put("path", c.path());
                m.put("score", c.score());
                hits.add(m);
            }
            return mapper.writeValueAsString(hits);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * @param reply      最终答复（可能已追加"未标注出处"提示）
     * @param citations  已完成回填的依据（**只允许从这里取**）
     */
    public record KbOutcome(String reply, String provider, boolean degraded,
                            List<Map<String, Object>> citations) {}

    public record PreparedAnswer(KnowledgeQuery.RetrievalOutcome retrieval, List<ScoredChunk> fragments,
                                 long startedAt, boolean revoked, String sourceDigest) {
        PreparedAnswer revoke() {
            return new PreparedAnswer(retrieval, List.of(), startedAt, true, null);
        }
    }
}

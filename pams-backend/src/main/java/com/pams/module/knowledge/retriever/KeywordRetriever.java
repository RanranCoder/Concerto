package com.pams.module.knowledge.retriever;

import com.pams.common.OrgContext;
import com.pams.module.knowledge.python.LocalKnowledge;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.knowledge.python.PythonKnowledgeClient;
import com.pams.module.knowledge.source.KnowledgeSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 关键词检索实现（一期）。
 *
 * <p><b>技术路线定性</b>：本类就是 RAG 里的那个 R。它是**关键词检索型**，
 * 不是向量检索 —— 方案 §3.3 已经说明 RAG ≠ 向量数据库。
 * 检索层设计了 SPI 接缝，二期接向量时**只换本接口的实现**，
 * 编排层、权限复核、引用回填、前端全都不动。
 *
 * <h3>打分公式</h3>
 * <pre>
 * T1（全文级）：score = BM25(ngram 全文命中) × 源权重
 * T2（字段级）：score = 0.4（标题命中固定分） × 源权重     ← 正文权重为 0
 * </pre>
 * T2 的 0.4 是**固定低分**而不是 BM25：T2 的内容是"模板名""材料描述"这类短元数据，
 * 它们的分值不该与制度条款同台竞争（方案 R13）。固定低分保证它们
 * "能被找到，但不会挤掉正文命中"。
 *
 * <p>源权重由各 {@link KnowledgeSource#weight()} 显式声明，
 * 表达的是**权威度**（制度/公告 1.0 &gt; 稿件/策划书 0.9），不是篇幅或热度。
 */
@Slf4j
@Service
public class KeywordRetriever implements KnowledgeRetriever {

    /** T2 标题命中的固定基础分（乘源权重之前） */
    public static final double T2_TITLE_SCORE = 0.4;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PythonKnowledgeClient python;

    private final ChunkSearchRepository search;
    private final KnowledgeSearchMode mode;
    private final Map<String, Double> weights = new LinkedHashMap<>();

    public KeywordRetriever(ChunkSearchRepository search,
                           KnowledgeSearchMode mode,
                           List<KnowledgeSource> sources) {
        this.search = search;
        this.mode = mode;
        // 启动期就把权重表建好：检索是热路径，不该每次去问源列表
        for (KnowledgeSource s : sources) {
            weights.put(s.sourceType(), s.weight());
        }
        log.info("知识库检索权重表：{}", weights);
    }

    @Override
    public String name() { return "keyword"; }

    @Override
    public List<ScoredChunk> search(String query, ToolContext ctx, int topK) {
        if (query == null || query.isBlank() || topK <= 0) return List.of();

        try (var local = new LocalKnowledge()) {
            boolean remote = python != null && python.enabledFor(OrgContext.getOrDefault());
            var terms = remote ? python.terms(query) : null;
            if (terms == null) terms = local.terms(query);
            int t1Limit = Math.max(topK * 2, 20);
            var t1 = mode.fulltextAvailable() ? search.fulltextT1(terms, ctx, t1Limit)
                    : search.likeT1(terms.tokens(), ctx, t1Limit);
            var t2 = search.titleMatchT2(terms.tokens(), ctx, Math.max(topK / 2, 3));

            List<ScoredChunk> merged = new ArrayList<>(t1.size() + t2.size());
            List<PythonKnowledgeClient.Candidate> candidates = new ArrayList<>();
            Map<String, Integer> groups = new LinkedHashMap<>();
            for (boolean titleOnly : new boolean[]{false, true}) {
                for (ScoredChunk chunk : titleOnly ? t2 : t1) {
                    double score = titleOnly ? T2_TITLE_SCORE : chunk.score();
                    double weight = weightOf(chunk.sourceType());
                    merged.add(chunk.withScore(score * weight));
                    int group = groups.computeIfAbsent(key(chunk), ignored -> groups.size());
                    candidates.add(new PythonKnowledgeClient.Candidate(group, score, weight, titleOnly));
                }
            }
            if (candidates.isEmpty()) return List.of();
            int expected = Math.min(groups.size(), topK);
            var ranked = remote ? python.rank(candidates, topK) : null;
            if (!valid(ranked, candidates, expected)) {
                ranked = local.rank(candidates, topK);
                if (!valid(ranked, candidates, expected)) throw new IllegalStateException("知识库排序结果无效");
            }
            return ranked.stream().map(merged::get).toList();
        }
    }

    private boolean valid(List<Integer> ranked, List<PythonKnowledgeClient.Candidate> candidates, int expected) {
        var seen = new java.util.HashSet<Integer>();
        return ranked != null && ranked.size() == expected && ranked.stream().allMatch(
                i -> i != null && i >= 0 && i < candidates.size() && seen.add(candidates.get(i).group()));
    }

    private String key(ScoredChunk chunk) {
        return chunk.sourceKey() + "#" + chunk.seq();
    }

    private double weightOf(String sourceType) {
        // 未声明的源权重按 0 处理：宁可让它检索不出来，也不要悄悄给一个 1.0
        // （那会让新增源"看起来接好了"，实际权重是拍脑袋定的）
        Double w = weights.get(sourceType);
        if (w == null) {
            log.warn("知识源 {} 未声明权重，检索时将不参与打分", sourceType);
            return 0.0;
        }
        return w;
    }
}

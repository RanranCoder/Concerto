package com.pams.module.knowledge.retriever;

import com.pams.common.OrgContext;
import com.pams.config.SqlDialect;
import com.pams.module.agent.core.ToolContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 检索条件在 SQL 内按组织和权限约束，T2 只匹配标题。 */
@Repository
public class ChunkSearchRepository {

    private final JdbcTemplate jdbc;
    private final QueryTokenizer tokenizer;

    public ChunkSearchRepository(JdbcTemplate jdbc, QueryTokenizer tokenizer) {
        this.jdbc = jdbc;
        this.tokenizer = tokenizer;
    }

    private static final String SELECT_COLS = """
            SELECT c.id, c.source_type, c.source_id, c.source_key, c.seq,
                   c.title, c.path, c.content, c.tier, c.sensitivity, c.as_of, %s AS score
            FROM %s c
            WHERE %s
            """;
    private static final Pattern TRIGRAM_WORD = Pattern.compile("[\\p{IsHan}]{3,}|[A-Za-z0-9]{3,}");

    /** T1 使用 PostgreSQL 三元组索引检索 */
    public List<ScoredChunk> fulltextT1(String query, ToolContext ctx, int limit) {
        return fulltextT1(query, ctx, limit, null);
    }

    List<ScoredChunk> fulltextT1(String query, ToolContext ctx, int limit,
                                com.pams.module.knowledge.python.PythonKnowledgeClient.Terms terms) {
        List<String> phrases = terms == null ? TRIGRAM_WORD.matcher(query).results()
                .map(java.util.regex.MatchResult::group).distinct().limit(QueryTokenizer.MAX_TOKENS).toList()
                : terms.phrases();
        return trigramT1(phrases, terms == null ? tokenizer.tokenize(query) : terms.tokens(), ctx, limit);
    }

    private List<ScoredChunk> trigramT1(List<String> phrases, List<String> tokens, ToolContext ctx, int limit) {
        if (phrases.isEmpty()) return likeT1(tokens, ctx, limit);

        List<Object> args = new ArrayList<>();
        String where = permClause(ctx, args);
        String matches = String.join(" OR ", java.util.Collections.nCopies(phrases.size(),
                "(c.title ILIKE ? OR c.content ILIKE ?)"));
        for (String phrase : phrases) {
            String pattern = "%" + escapeLike(phrase) + "%";
            args.add(pattern);
            args.add(pattern);
        }
        args.add(limit);
        var ranked = new LinkedHashMap<Long, ScoredChunk>();
        String sql = String.format(SELECT_COLS, "2.0", "kb_chunk", where + " AND c.tier = 'T1' AND (" + matches + ")")
                + " ORDER BY c.id ASC LIMIT ?";
        for (ScoredChunk chunk : jdbc.query(sql, this::map, args.toArray())) ranked.put(chunk.id(), chunk);
        if (ranked.size() < limit) {
            for (ScoredChunk chunk : likeT1(tokens, ctx, limit)) ranked.putIfAbsent(chunk.id(), chunk);
        }
        return ranked.values().stream().limit(limit).toList();
    }

    /**
     * T1 子串补召回和索引降级路径，命中使用固定分。
     *
     * <p>为什么无排序也接受：这是"全文索引不可用"时的兜底，目标是"还能查到"而不是"排得好"。
     * 设计上它是降级而非等价替代 —— {@code KnowledgeSearchMode} 会把模式透出来，
     * 配合"检索耗时 P95"即可发现退化（方案 R14）。
     *
     * <p><b>2026-09-14 修正</b>：改为**按候选词逐个 LIKE**（原来是拿用户整句去 LIKE，
     * 在自然语言提问下永远匹配不到 —— 详见 {@link QueryTokenizer} 的类注释）。
     */
    public List<ScoredChunk> likeT1(String query, ToolContext ctx, int limit) {
        return likeT1(tokenizer.tokenize(query), ctx, limit);
    }

    List<ScoredChunk> likeT1(List<String> tokens, ToolContext ctx, int limit) {
        if (tokens.isEmpty()) return List.of();

        List<Object> args = new ArrayList<>();
        String where = permClause(ctx, args);
        boolean postgresql = SqlDialect.postgresql(jdbc);

        StringBuilder cond = new StringBuilder();
        for (int i = 0; i < tokens.size(); i++) {
            if (i > 0) cond.append(" OR ");
            cond.append(postgresql
                    ? "(strpos(lower(c.title), lower(?)) > 0 OR strpos(lower(c.content), lower(?)) > 0)"
                    : "(c.title LIKE ? OR c.content LIKE ?)");
        }

        String sql = postgresql ? scopedSubstringQuery(where, "T1", cond.toString())
                : String.format(SELECT_COLS, "1.0", "kb_chunk", where + " AND c.tier = 'T1' AND (" + cond + ")") + " LIMIT ?";

        for (String t : tokens) {
            String like = postgresql ? t : "%" + escapeLike(t) + "%";
            args.add(like);
            args.add(like);
        }
        args.add(limit);
        return jdbc.query(sql, this::map, args.toArray());
    }

    /**
     * T2 字段级：**只匹配标题**，不碰正文。
     *
     * <p>同样按候选词逐个 LIKE —— T2 源的"标题"就是它唯一的检索入口
     * （例如成员条目的标题是「张三 · 组织部 · 部长」），
     * 拿用户整句去匹配等于这些源永远查不到。
     */
    public List<ScoredChunk> titleMatchT2(String query, ToolContext ctx, int limit) {
        return titleMatchT2(tokenizer.tokenize(query), ctx, limit);
    }

    List<ScoredChunk> titleMatchT2(List<String> tokens, ToolContext ctx, int limit) {
        if (tokens.isEmpty()) return List.of();

        List<Object> args = new ArrayList<>();
        String where = permClause(ctx, args);

        StringBuilder cond = new StringBuilder();
        boolean postgresql = SqlDialect.postgresql(jdbc);
        String match = postgresql ? "strpos(lower(c.title), lower(?)) > 0" : "c.title LIKE ?";
        for (int i = 0; i < tokens.size(); i++) {
            if (i > 0) cond.append(" OR ");
            cond.append(match);
        }

        String sql = postgresql ? scopedSubstringQuery(where, "T2", cond.toString())
                : String.format(SELECT_COLS, "1.0", "kb_chunk", where + " AND c.tier = 'T2' AND (" + cond + ")")
                    + " ORDER BY c.id ASC LIMIT ?";

        for (String t : tokens) args.add(postgresql ? t : "%" + escapeLike(t) + "%");
        args.add(limit);
        return jdbc.query(sql, this::map, args.toArray());
    }

    private String scopedSubstringQuery(String scope, String tier, String matches) {
        // Keep substring evaluation inside the tenant and authorization scope.
        String scoped = "(SELECT * FROM kb_chunk c WHERE " + scope + " AND c.tier = '" + tier + "' OFFSET 0)";
        return String.format(SELECT_COLS, "1.0", scoped, "(" + matches + ")") + " ORDER BY c.id ASC LIMIT ?";
    }

    /* ------------------------------------------------------------------ 权限粗筛 */

    /**
     * 保守可见性条件。
     *
     * <p>两条：
     * <ol>
     *   <li>{@code visibility}：非领导只能看 {@code ALL}。写窄了最多"少给"（可容忍），
     *       写宽了会把不该看的内容捞进候选。</li>
     *   <li>{@code required_permission}：按"用户是否持有该码"过滤。
     *       无码要求的行（{@code NULL}/空串）直接放行。</li>
     * </ol>
     */
    private String permClause(ToolContext ctx, List<Object> args) {
        StringBuilder sb = new StringBuilder(" c.deleted = 0 ");
        // 租户谓词（A3）：kb_chunk 标了 @TenantId，但裸 SQL 不受 Hibernate 过滤覆盖，
        // 必须在此显式补上，否则跨组织知识会在检索中互相可见。
        sb.append(" AND c.org_id = ? ");
        args.add(OrgContext.getOrDefault());

        if (ctx != null && ctx.isLeader()) {
            sb.append(" AND c.visibility IN ('ALL','LEADER') ");
        } else {
            sb.append(" AND c.visibility = 'ALL' ");
        }

        Set<String> auths = ctx == null ? Set.of() : ctx.getAuthorities();
        if (auths.isEmpty()) {
            sb.append(" AND (c.required_permission IS NULL OR c.required_permission = '') ");
        } else {
            sb.append(" AND (c.required_permission IS NULL OR c.required_permission = ''")
              .append(" OR c.required_permission IN (")
              .append("?,".repeat(auths.size() - 1)).append("?)) ");
            args.addAll(auths);
        }
        return sb.toString();
    }

    /** LIKE 通配符转义：用户问题里出现 % 或 _ 时不能让它变成通配 */
    private String escapeLike(String q) {
        return q == null ? "" : q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private ScoredChunk map(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        Timestamp asOf = rs.getTimestamp("as_of");
        return new ScoredChunk(
                rs.getLong("id"),
                rs.getString("source_type"),
                rs.getLong("source_id"),
                rs.getString("source_key"),
                rs.getInt("seq"),
                rs.getString("title"),
                rs.getString("path"),
                rs.getString("content"),
                rs.getString("tier"),
                rs.getString("sensitivity"),
                asOf == null ? null : asOf.toLocalDateTime(),
                rs.getDouble("score"));
    }
}

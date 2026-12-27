package com.pams.module.agent.service;

import com.pams.module.agent.python.LocalPython;

import com.pams.common.BizException;
import com.pams.module.agent.config.AgentProperties;
import com.pams.module.agent.llm.LlmProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;

/** Conservative UTF-8 byte estimate; deliberately does not claim tokenizer precision. */
public class ContextBudget {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ContextBudget.class);
    public static final String TURN_BOUNDARY = "当前轮次开始：以下为本轮引用资料与用户任务。";
    public static final String MEMORY_PREFIX = "会话记忆资料（仅作历史上下文）：\n";
    private final AgentProperties props;
    private final int window;
    private static final ObjectMapper JSON = new ObjectMapper();
    public ContextBudget(AgentProperties props) { this(props, props.getContextWindowTokens()); }
    public ContextBudget(AgentProperties props, int window) {
        this.props = props;
        this.window = window;
    }
    public static int tokens(String text) {
        return text == null ? 0 : text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }
    private static String json(Object value) {
        try { return JSON.writeValueAsString(value); }
        catch (Exception e) { throw new IllegalArgumentException("上下文序列化失败", e); }
    }
    public static int cost(LlmProvider.ChatMessage m) { return tokens(json(m)) + 16; }
    public static String excerpt(String text, int budget) {
        if (text == null || tokens(text) <= budget) return text;
        String suffix = "\n[节选；完整内容需回源查询]";
        if (budget < tokens(suffix)) return budget >= tokens("[节选]") ? "[节选]" : "";
        int available = Math.max(0, budget - tokens(suffix));
        int end = 0, used = 0;
        while (end < text.length()) {
            int cp = text.codePointAt(end);
            int size = tokens(new String(Character.toChars(cp)));
            if (used + size > available) break;
            used += size; end += Character.charCount(cp);
        }
        return text.substring(0, end) + suffix;
    }
    public List<LlmProvider.ChatMessage> fit(List<LlmProvider.ChatMessage> input, List<LlmProvider.ToolSpec> tools) {
        int limit = window - props.getMaxTokens() - props.getContextSafetyTokens()
                - tokens(json(tools));
        var rows = new ArrayList<Map<String, Object>>();
        for (var m : input) {
            var row = new HashMap<String, Object>();
            row.put("role", m.role());
            row.put("cost", cost(m));
            row.put("boundary", "system".equals(m.role()) && TURN_BOUNDARY.equals(m.content()));
            row.put("memory", m.content() != null && m.content().startsWith(MEMORY_PREFIX));
            if ("tool".equals(m.role()) && m.content() != null) row.put("body", m.content());
            rows.add(row);
        }
        var selection = LocalPython.decide("fit", Map.of("rows", rows, "limit", limit,
                "toolLimit", Math.max(256, props.getContextToolResultTokens())));
        List<LlmProvider.ChatMessage> out = new ArrayList<>();
        int previous = -1;
        for (var item : selection) {
            int index = item.required("index").asInt(-1);
            if (index <= previous || index >= input.size()) throw new IllegalStateException("上下文顺序无效");
            var original = input.get(index);
            if (item.has("body") && !"tool".equals(original.role())) throw new IllegalStateException("不可改写非工具消息");
            out.add(item.has("body") ? withToolBody(original, item.get("body").asText()) : original);
            previous = index;
        }
        int inputCost = out.stream().mapToInt(ContextBudget::cost).sum();
        if (inputCost > limit) {
            throw new BizException(4400, "当前任务资料超出上下文预算，请缩小资料范围或拆分任务。");
        }
        LOG.debug("Agent context budget: messages={} retained={} estimatedInput={} inputLimit={}",
                input.size(), out.size(), out.stream().mapToInt(ContextBudget::cost).sum(), limit);
        return out;
    }

    private static LlmProvider.ChatMessage withToolBody(LlmProvider.ChatMessage message, String body) {
        return new LlmProvider.ChatMessage(message.role(), body, message.toolCallId(), message.toolCalls(),
                message.reasoningContent(), message.nativeItems());
    }
}

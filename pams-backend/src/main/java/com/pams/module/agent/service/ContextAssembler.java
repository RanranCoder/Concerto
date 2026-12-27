package com.pams.module.agent.service;

import com.pams.module.agent.python.LocalPython;

import com.pams.module.agent.config.AgentProperties;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.agent.entity.AgentMessage;
import com.pams.module.agent.llm.LlmProvider;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import java.util.*;

/** One permission-aware entry point for conversation and specialist context. */
@Service
public class ContextAssembler {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(ContextAssembler.class);
    private final ConversationStore store;
    private final AgentProperties props;
    private final TaskGate gate;
    private final ConversationMemory memory;
    @org.springframework.beans.factory.annotation.Autowired
    @Lazy private LongTermMemory longTermMemory;
    public ContextAssembler(@Lazy ConversationStore store, AgentProperties props, @Lazy TaskGate gate) {
        this(store,props,gate,null);
    }
    @org.springframework.beans.factory.annotation.Autowired
    public ContextAssembler(@Lazy ConversationStore store, AgentProperties props, @Lazy TaskGate gate,
                            @Lazy ConversationMemory memory) {
        this.store = store; this.props = props; this.gate = gate; this.memory=memory;
    }
    public List<LlmProvider.ChatMessage> assemble(String system, Long conversationId, String current,
                                                ToolContext ctx, String refs) {
        return assemble(system, conversationId, current, ctx, refs, true);
    }
    public List<LlmProvider.ChatMessage> specialist(String system, Long conversationId, String task, ToolContext ctx) {
        return assemble(system, conversationId, task, ctx, null, false);
    }
    private List<LlmProvider.ChatMessage> assemble(String system, Long conversationId, String current,
                                                 ToolContext ctx, String refs, boolean includeAnswers) {
        var facts = new HashMap<String, Object>();
        var history = new ArrayList<Map<String, String>>();
        var excerpts = new ArrayList<Map<String, Object>>();
        facts.put("system", system);
        facts.put("recent", history);
        facts.put("sources", excerpts);
        facts.put("budget", props.getContextSummaryTokens());
        facts.put("prefix", ContextBudget.MEMORY_PREFIX);
        facts.put("boundary", ContextBudget.TURN_BOUNDARY);
        facts.put("refs", refs == null || refs.isBlank() ? null : refs);
        facts.put("current", current);
        String preferenceTask=current;
        if (conversationId != null) {
            store.require(conversationId, ctx.getUserId());
            facts.put("state", store.taskState(conversationId, ctx.getUserId()));
            String pending = gate.pendingPlanNote(conversationId, ctx.getUserId());
            facts.put("pending", pending);
            List<AgentMessage> recent = store.context(conversationId, props.getContextRounds());
            if(!includeAnswers) preferenceTask=recent.stream().filter(m->AgentMessage.ROLE_USER.equals(m.getRole()))
                    .reduce((a,b)->b).map(AgentMessage::getContent).orElse("");
            if (!recent.isEmpty()) {
                if(memory!=null) {
                    try {
                        String summary=memory.context(conversationId,recent.getFirst().getId(),ctx);
                        if(!summary.isBlank()) facts.put("summary", summary);
                    } catch(java.util.concurrent.CancellationException | com.pams.common.BizException e) { throw e;
                    } catch(RuntimeException e) { LOG.warn("Agent summary unavailable; using source excerpts: {}",e.getClass().getSimpleName()); }
                }
                for (var m : store.memorySources(conversationId, recent.getFirst().getId())) {
                    excerpts.add(Map.of("id", m.getId(), "text", Objects.toString(store.contextText(m, ctx), "")));
                }
            }
            for (var m : recent) {
                if (!includeAnswers && !AgentMessage.ROLE_USER.equals(m.getRole())) continue;
                if (m == recent.getLast() && AgentMessage.ROLE_USER.equals(m.getRole()) && Objects.equals(current, m.getContent())) continue;
                String text = store.contextText(m, ctx);
                if (text != null && !text.isBlank()) history.add(Map.of(
                        "role", AgentMessage.ROLE_USER.equals(m.getRole()) ? "user" : "assistant", "content", text));
            }
            store.require(conversationId, ctx.getUserId());
        }
        if(longTermMemory!=null) {
            try {
                String preferences=longTermMemory.context(ctx,preferenceTask);
                if(!preferences.isBlank())facts.put("preferences", preferences);
            } catch(RuntimeException e) { LOG.warn("Long-term memory unavailable: {}",e.getClass().getSimpleName()); }
        }
        var messages = new ArrayList<LlmProvider.ChatMessage>();
        for (var item : LocalPython.decide("context", facts)) {
            String role = item.required("role").asText();
            if (!Set.of("system", "user", "assistant").contains(role)) throw new IllegalStateException("非法上下文角色");
            messages.add(LlmProvider.ChatMessage.text(role, item.required("content").asText()));
        }
        return messages;
    }
}

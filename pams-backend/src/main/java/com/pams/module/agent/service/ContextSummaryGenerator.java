package com.pams.module.agent.service;

import com.pams.module.agent.python.LocalPython;

import com.pams.module.agent.llm.LlmProvider;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Map;

/** Isolated call: no tools, no shared answer deltas, no recursive context assembly. */
@Service
public class ContextSummaryGenerator {
    @org.springframework.beans.factory.annotation.Autowired(required=false) private AgentContextMetrics metrics;
    private final AgentLlmCaller caller;
    public ContextSummaryGenerator(@Lazy AgentLlmCaller caller) { this.caller = caller; }
    public String generate(List<ConversationMemory.Item> previous, List<ConversationMemory.Source> added,
                           String streamId, int budget) {
        String payload = LocalPython.decide("summaryInput", Map.of("previous", previous,
                "added", added, "budget", budget)).asText();
        var response = caller.callSummary(List.of(LlmProvider.ChatMessage.text("system", com.pams.module.agent.prompt.PromptResolver.text(com.pams.module.agent.prompt.PromptResolver.Id.MEMORY_SUMMARY)), LlmProvider.ChatMessage.text("user", payload)), streamId);
        if(metrics!=null)metrics.usage(response.usage());
        if (response.degraded() || "length".equals(response.finishReason()) || response.content() == null
                || (response.toolCalls() != null && !response.toolCalls().isEmpty()))
            throw new IllegalStateException("摘要模型未返回完整结果");
        return response.content();
    }
}

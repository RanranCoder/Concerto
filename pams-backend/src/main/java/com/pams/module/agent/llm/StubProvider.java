package com.pams.module.agent.llm;

import com.pams.module.agent.python.LocalPython;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** Offline adapter. The model may only request tools visible in this turn. */
@Component
public class StubProvider implements LlmProvider {

    @Override
    public String name() { return "stub"; }

    @Override
    public boolean supportsToolCalling() { return true; }

    @Override
    public ChatResponse chat(ChatRequest request) {
        String userText = lastUserText(request);
        if (!request.tools().isEmpty() && request.messages().stream().noneMatch(m -> "tool".equalsIgnoreCase(m.role()))) {
            try (var runtime = new LocalPython()) {
                var result = runtime.exchange(Map.of("offline", userText));
                String tool = result.path("tool").asText("");
                if (request.tools().stream().anyMatch(t -> t.name().equals(tool))) {
                    var keyword = result.required("args").get("keyword");
                    Map<String, Object> args = keyword == null ? Map.of() : Map.of("keyword", keyword.asText());
                    return new ChatResponse("", List.of(new ToolCallRequest("stub_" + tool, tool, args)), name(), true);
                }
            }
        }
        return ChatResponse.stub(fallback(userText, request));
    }

    private String lastUserText(ChatRequest req) {
        for (int i = req.messages().size() - 1; i >= 0; i--) {
            ChatMessage m = req.messages().get(i);
            if ("user".equalsIgnoreCase(m.role())) return m.content() == null ? "" : m.content();
        }
        return "";
    }

    /** 兜底话术：明确告知当前是规则模式，并给出可用问法（避免用户以为"坏了"） */
    private String fallback(String userText, ChatRequest req) {
        var results = req.messages().stream().filter(m -> "tool".equals(m.role()) && m.content() != null)
                .map(ChatMessage::content).toList();
        return LocalPython.decide("offline", Map.of("question", userText, "results", results)).asText();
    }
}

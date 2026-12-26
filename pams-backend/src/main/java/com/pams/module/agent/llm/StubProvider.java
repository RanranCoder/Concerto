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
        StringBuilder sb = new StringBuilder();
        sb.append("当前为**规则模式**。仅支持有限的关键词查询；复杂生成需要恢复智能服务。\n\n");
        for (ChatMessage message : req.messages()) {
            if ("tool".equals(message.role()) && message.content() != null) sb.append(message.content()).append("\n\n");
        }
        if (!userText.isBlank()) {
            sb.append("你问的是：「").append(userText.length() > 60 ? userText.substring(0, 60) + "…" : userText).append("」\n\n");
        }
        sb.append("规则模式下支持这些问法：\n")
          .append("- 最近有哪些事等着我处理？\n")
          .append("- 找一下 XX 活动的材料\n")
          .append("- 下周三下午部门开会有空吗？\n")
          .append("- 这个月有哪些活动？\n")
          .append("- 有哪些任务逾期了？\n")
          .append("- 帮我把这次活动的推文起草了\n")
          .append("- 给签到人员批量加素拓分\n");
        return sb.toString();
    }
}

package com.pams.module.agent.prompt;

import com.pams.module.agent.python.LocalPython;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.module.agent.core.*;
import java.time.Clock;
import java.util.*;

/** Instructions are pinned; runtime facts are serialized separately and never template-expanded. */
public final class PromptRenderer {
    private static final ObjectMapper JSON=new ObjectMapper();
    private PromptRenderer() {}
    public static String executor(ToolContext ctx, List<AgentTool> tools, String role, int maxIterations) {
        return executor(ctx,tools,role,maxIterations,Clock.systemUTC());
    }
    static String executor(ToolContext ctx, List<AgentTool> tools, String role, int maxIterations, Clock clock) {
        var runtime=new LinkedHashMap<String,Object>();
        runtime.put("currentTime",clock.instant().toString());
        runtime.put("timezone",ctx.getTimezone());
        runtime.put("timezoneSource",ctx.getTimezone()==null?"USER_TIMEZONE_UNAVAILABLE":"USER_CLIENT_PREFERENCE");
        runtime.put("localDate",ctx.getTimezone()==null?null:clock.instant().atZone(java.time.ZoneId.of(ctx.getTimezone())).toLocalDate().toString());
        runtime.put("currentLocalTime",ctx.getTimezone()==null?null:clock.instant().atZone(java.time.ZoneId.of(ctx.getTimezone())).toOffsetDateTime().toString());
        runtime.put("promptRecovery",ctx.getPromptBundleJson()==null?"CURRENT_RESOURCES_UNPINNED":"PERSISTED_BUNDLE");
        runtime.put("mode",ctx.getMode());
        runtime.put("runId",ctx.getRunId());runtime.put("workItemId",ctx.getWorkItemId());
        runtime.put("revision",ctx.getWorkItemRevision());runtime.put("attempt",ctx.getAttempt());
        runtime.put("maxToolIterations",maxIterations);
        runtime.put("capabilities",tools.stream().sorted(Comparator.comparing(AgentTool::name)).map(t->Map.of(
                "name",t.name(),"supportsForm",t.supportsForm(),"operationKind",t.writeOperation()?"PREPARE":"READ")).toList());
        try {
            return LocalPython.decide("executor", Map.of(
                    "hash", PromptResolver.resolve(PromptResolver.Id.CORE_POLICY).sha256(),
                    "core", PromptBundle.text(ctx.getPromptBundleJson(),PromptResolver.Id.CORE_POLICY),
                    "executor", PromptBundle.text(ctx.getPromptBundleJson(),PromptResolver.Id.EXECUTOR),
                    "role", Objects.toString(role, ""), "facts", JSON.writeValueAsString(runtime))).asText();
        } catch(Exception e) { throw new IllegalStateException("Cannot render runtime envelope",e); }
    }
}

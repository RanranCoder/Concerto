package com.pams.module.agent.service;

import com.pams.module.agent.config.AgentProperties;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.agent.llm.LlmProvider;
import com.pams.module.agent.stream.AgentEventPublisher;
import com.pams.module.agent.stream.AgentStreamEvent;
import com.pams.module.agent.stream.ThinkingTrace;
import com.pams.security.LoginUser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentLlmCallerStreamingTest {
    @Test
    void publishesShortFirstChunkBeforeTheModelReturns() {
        String streamId = "st_test";
        var user = new LoginUser(1L, "teacher", "Teacher", "TEACHER", 2, null, null, 1L);
        var ctx = new ToolContext(user, List.of(), null, streamId);
        var provider = mock(LlmProvider.class);
        var publisher = mock(AgentEventPublisher.class);
        var caller = new AgentLlmCaller(provider, mock(LlmProvider.class), new AgentProperties(), publisher, new ThinkingTrace());
        when(provider.name()).thenReturn("test-model");
        when(provider.chatStream(any(), any(), any())).thenAnswer(invocation -> {
            Consumer<String> output = invocation.getArgument(1);
            output.accept("首段");
            verify(publisher).publish(eq("teacher"), argThat(event -> isDelta(event, "首段")));
            output.accept("末段");
            return LlmProvider.ChatResponse.text("首段末段", "test-model");
        });

        var answer = caller.callLlm(List.of(LlmProvider.ChatMessage.text("user", "你好")), List.of(), ctx, streamId, 0);

        assertThat(answer.content()).isEqualTo("首段末段");
        verify(publisher).publish(eq("teacher"), argThat(event -> isDelta(event, "末段")));
    }

    @Test
    void publishesShortSummaryBeforeAnswerAndKeepsCompleteTrace() {
        String streamId = "st_summary";
        var user = new LoginUser(1L, "teacher", "Teacher", "TEACHER", 2, null, null, 1L);
        var ctx = new ToolContext(user, List.of(), null, streamId);
        var provider = mock(LlmProvider.class);
        var publisher = mock(AgentEventPublisher.class);
        var trace = new ThinkingTrace();
        var caller = new AgentLlmCaller(provider, mock(LlmProvider.class), new AgentProperties(), publisher, trace);
        when(provider.name()).thenReturn("test-model");
        when(provider.chatStream(any(), any(), any())).thenAnswer(invocation -> {
            Consumer<String> output = invocation.getArgument(1);
            Consumer<String> summary = invocation.getArgument(2);
            summary.accept("核对资料");
            verify(publisher).publish(eq("teacher"), argThat(event -> isSummary(event, "核对资料")));
            summary.accept("后整理清单");
            output.accept("已完成");
            return LlmProvider.ChatResponse.text("已完成", "test-model");
        });

        caller.callLlm(List.of(LlmProvider.ChatMessage.text("user", "你好")), List.of(), ctx, streamId, 0);

        var ordered = org.mockito.Mockito.inOrder(publisher);
        ordered.verify(publisher).publish(eq("teacher"), argThat(event -> isSummary(event, "核对资料")));
        ordered.verify(publisher).publish(eq("teacher"), argThat(event -> isSummary(event, "后整理清单")));
        ordered.verify(publisher).publish(eq("teacher"), argThat(event -> isDelta(event, "已完成")));
        assertThat(trace.steps(streamId)).extracting(ThinkingTrace.Step::text).containsExactly("核对资料后整理清单");
    }

    private static boolean isDelta(AgentStreamEvent event, String text) {
        return AgentStreamEvent.MESSAGE_DELTA.equals(event.type()) && text.equals(event.payload().get("text"));
    }

    private static boolean isSummary(AgentStreamEvent event, String text) {
        return AgentStreamEvent.THINKING_DELTA.equals(event.type()) && text.equals(event.payload().get("text"));
    }
}

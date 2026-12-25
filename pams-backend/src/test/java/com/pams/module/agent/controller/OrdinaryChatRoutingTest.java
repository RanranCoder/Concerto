package com.pams.module.agent.controller;

import com.pams.module.agent.core.ToolContext;
import com.pams.module.agent.python.PythonAgentJobs;
import com.pams.module.agent.service.AgentOrchestrator;
import com.pams.security.LoginUser;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class OrdinaryChatRoutingTest {
    private final AgentOrchestrator javaEngine = mock(AgentOrchestrator.class);
    private final PythonAgentJobs worker = mock(PythonAgentJobs.class);
    private final AgentController controller = new AgentController(javaEngine, null, null, null, null, null);
    private final LoginUser user = mock(LoginUser.class);
    private final Map<String, Object> accepted = Map.of("accepted", true, "streamId", "stream", "requestId", "request1");

    OrdinaryChatRoutingTest() {
        ReflectionTestUtils.setField(controller, "pythonJobs", worker);
        when(worker.route(anyString(), any(), anyList(), anyBoolean()))
                .thenReturn(new PythonAgentJobs.Route(true, "standard"));
        when(worker.submit(anyString(), any(), anyList())).thenReturn(accepted);
    }

    @Test void timeoutKeepsTheOnlyReceiptAndNeverFallsBack() {
        ReflectionTestUtils.setField(controller, "syncWaitMs", 0L);
        when(worker.syncResult(any(), anyLong())).thenReturn(null);
        var response = controller.chat(Map.of("message", "创建活动", "requestId", "request1"), user);
        assertThat(response.getCode()).isEqualTo(202);
        assertThat(response.getData()).isEqualTo(accepted);
        verify(worker).submit(eq("创建活动"), any(), anyList());
        verifyNoInteractions(javaEngine);
    }

    @Test void backgroundDoesNotPoll() {
        var response = controller.chat(Map.of("message", "创建活动", "requestId", "request1", "background", true), user);
        assertThat(response.getData()).isEqualTo(accepted);
        verify(worker, never()).syncResult(any(), anyLong());
    }

    @Test void bothEntryPointsPreserveJavaWhenOutsideScope() {
        when(worker.route(anyString(), any(), anyList(), anyBoolean()))
                .thenReturn(new PythonAgentJobs.Route(false, "write_scope"));
        for (boolean background : new boolean[]{true, false})
            controller.chat(Map.of("message", "查看活动", "background", background), user);
        verify(javaEngine).chatSync(eq("查看活动"), isNull(), any(ToolContext.class), anyList(), eq(true));
        verify(javaEngine).submitChat(eq("查看活动"), isNull(), any(ToolContext.class), anyList(), eq(true));
        verify(worker, never()).submit(anyString(), any(), anyList());
    }
}

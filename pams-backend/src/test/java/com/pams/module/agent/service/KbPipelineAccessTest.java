package com.pams.module.agent.service;

import com.pams.module.agent.core.CitationMapper;
import com.pams.module.agent.core.KbPrompts;
import com.pams.module.agent.core.PolicyGuard;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.agent.llm.LlmProvider;
import com.pams.module.agent.stream.AgentEventPublisher;
import com.pams.module.agent.stream.ThinkingTrace;
import com.pams.module.knowledge.repository.KbRetrievalLogRepository;
import com.pams.module.knowledge.retriever.KnowledgeRetriever;
import com.pams.module.knowledge.retriever.ScoredChunk;
import com.pams.module.knowledge.service.KnowledgeQuery;
import com.pams.module.knowledge.service.PermissionResolver;
import com.pams.module.knowledge.source.KnowledgeSource;
import com.pams.module.permission.service.TenantAuthorizationService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class KbPipelineAccessTest {
    @org.junit.jupiter.api.Test
    void currentQuestionRefreshesOnlyPermittedSnapshot() {
        var ctx=new ToolContext(null,List.of(),1L,"test-stream",ToolContext.MODE_KB);
        var source=mock(KnowledgeSource.class);
        when(source.sourceType()).thenReturn("snapshot");
        when(source.canAccess(ctx,42L)).thenReturn(true);
        var retriever=mock(KnowledgeRetriever.class);
        var fragment=new ScoredChunk(5,"snapshot",42L,"snapshot:42",0,"活动","汇总","旧计数",
                "T1","normal",java.time.LocalDateTime.of(2026,1,1,0,0),1);
        when(retriever.search(anyString(),eq(ctx),anyInt())).thenReturn(List.of(fragment));
        var pipeline=new KbPipeline(new KnowledgeQuery(retriever,new PermissionResolver(List.of(source))),
                new CitationMapper(List.of(source)),new PolicyGuard(),mock(AgentEventPublisher.class),
                mock(KbRetrievalLogRepository.class),mock(AgentLlmCaller.class),mock(ThinkingTrace.class));
        var snapshots=mock(com.pams.module.knowledge.repository.KbSnapshotRepository.class);
        var row=new com.pams.module.knowledge.entity.KbSnapshot();
        row.setSpecCode("activity_overview");
        row.setTitle("活动");
        when(snapshots.findById(42L)).thenReturn(java.util.Optional.of(row));
        var registry=mock(com.pams.module.knowledge.snapshot.SnapshotSpecRegistry.class);
        var spec=mock(com.pams.module.knowledge.snapshot.SnapshotSpec.class);
        when(registry.byCode("activity_overview")).thenReturn(spec);
        when(spec.narrator()).thenReturn(id->"已核对 8 场");
        ReflectionTestUtils.setField(pipeline,"snapshots",snapshots);
        ReflectionTestUtils.setField(pipeline,"specs",registry);
        assertThat(pipeline.prepare("目前有多少活动",ctx).fragments().getFirst().content()).isEqualTo("已核对 8 场");
        assertThat(pipeline.prepare("历史活动概览",ctx).fragments().getFirst().content()).isEqualTo("旧计数");
        when(source.canAccess(ctx,42L)).thenReturn(false);
        assertThat(pipeline.prepare("目前有多少活动",ctx).fragments()).isEmpty();
        verify(snapshots,times(1)).findById(42L);
    }
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void appliesCurrentSourcePermissionBeforeReleasingAnAnswer(boolean revoked) {
        String question = "报销规则";
        var ctx = new ToolContext(null, List.of(), 1L, "test-stream", ToolContext.MODE_KB);
        var readable = new AtomicBoolean(true);
        var source = mock(KnowledgeSource.class);
        when(source.sourceType()).thenReturn("manual");
        when(source.canAccess(ctx, 42L)).thenAnswer(ignored -> readable.get());
        var retriever = mock(KnowledgeRetriever.class);
        var fragment = new ScoredChunk(5, "manual", 42L, "manual:42", 0,
                "报销规则", "登记", "仅凭有效票据报销", "T1", "normal", null, 1);
        when(retriever.search(eq(question), eq(ctx), anyInt())).thenReturn(List.of(fragment));
        var authorization = mock(TenantAuthorizationService.class);
        when(authorization.refresh(ctx)).thenReturn(ctx);
        var caller = mock(AgentLlmCaller.class);
        when(caller.callKnowledge(anyList(), eq("test-stream"))).thenAnswer(ignored -> {
            readable.set(!revoked);
            return LlmProvider.ChatResponse.text("仅凭有效票据报销 [1]", "fixture");
        });
        var publisher = mock(AgentEventPublisher.class);
        var pipeline = new KbPipeline(new KnowledgeQuery(retriever, new PermissionResolver(List.of(source))),
                new CitationMapper(List.of(source)), new PolicyGuard(), publisher,
                mock(KbRetrievalLogRepository.class), caller, mock(ThinkingTrace.class));
        ReflectionTestUtils.setField(pipeline, "authorization", authorization);

        var result = pipeline.run(question, 1L, ctx, "test-stream");

        if (revoked) {
            assertThat(result.reply()).isEqualTo(KbPrompts.noEvidenceReply(question));
            assertThat(result.citations()).isEmpty();
        } else {
            assertThat(result.reply()).isEqualTo("仅凭有效票据报销 [1]");
            assertThat(result.citations()).hasSize(1);
            assertThat(result.citations().getFirst()).containsEntry("sourceId", 42L);
        }
        verifyNoInteractions(publisher);
    }
}

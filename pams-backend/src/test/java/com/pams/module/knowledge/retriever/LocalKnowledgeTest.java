package com.pams.module.knowledge.retriever;

import com.pams.module.knowledge.python.PythonKnowledgeClient;
import com.pams.module.knowledge.service.KnowledgeChunker;
import com.pams.module.knowledge.source.KnowledgeSource;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class LocalKnowledgeTest {
    @Test void unconfiguredQueriesUseThePythonCorrectionAndPolitenessRules() {
        var terms = new QueryTokenizer().terms("旧资料\n\n用户在执行中补充的要求（与前文冲突时，以此为准）：\n请问，志愿时长");
        assertThat(terms.phrases()).containsExactly("志愿时长", "旧资料");
        assertThat(terms.tokens()).startsWith("志愿", "愿时", "时长").doesNotContain("请问");
    }

    @Test void invalidRemotePositionsAreRecomputedLocallyWithoutReturningDuplicates() {
        var source = mock(KnowledgeSource.class);
        when(source.sourceType()).thenReturn("manual");
        when(source.weight()).thenReturn(1.0);
        var search = mock(ChunkSearchRepository.class);
        var query = new KeywordRetriever(search, new KnowledgeSearchMode(), List.of(source));
        var remote = mock(PythonKnowledgeClient.class);
        ReflectionTestUtils.setField(query, "python", remote);
        when(remote.enabledFor(anyLong())).thenReturn(true);
        when(remote.rank(anyList(), eq(2))).thenReturn(List.of(0, 1));
        when(search.likeT1(anyList(), isNull(), eq(20))).thenReturn(List.of(
                hit(1, "A", 0.2), hit(2, "A", 0.8), hit(3, "B", 0.5)));
        when(search.titleMatchT2(anyList(), isNull(), eq(3))).thenReturn(List.of(hit(4, "C", 1.0)));
        assertThat(query.search("志愿时长", null, 2)).extracting(ScoredChunk::id).containsExactly(2L, 3L);
        verify(remote).rank(anyList(), eq(2));
    }

    private ScoredChunk hit(long id, String key, double score) {
        return new ScoredChunk(id, "manual", id, key, 0, "资料", null, "内容", "T1", "normal", null, score);
    }

    @Test void chunkOffsetsPreserveSupplementaryCharactersAndSectionBoundaries() {
        String text = "𠮷".repeat(480) + "。" + "甲".repeat(160);
        var doc = KnowledgeSource.KnowledgeDoc.of("manual", 1L, "资料", KnowledgeSource.Tier.T1,
                List.of(KnowledgeSource.Section.of("第一节", text)), null);
        var result = new KnowledgeChunker().chunk(doc);
        assertThat(result).extracting(KnowledgeChunker.ChunkDraft::content)
                .containsExactly("𠮷".repeat(480) + "。", "甲".repeat(160));
    }
}

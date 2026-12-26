package com.pams.module.knowledge.service;

import com.pams.common.OrgContext;
import com.pams.module.knowledge.repository.KbChunkRepository;
import com.pams.module.knowledge.source.KnowledgeSource;
import com.pams.module.org.repository.OrganizationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@SpringBootTest
@ActiveProfiles("test")
class KnowledgeIndexerConcurrencyTest {
    @Autowired KbChunkRepository chunks;
    @Autowired OrganizationRepository organizations;
    @Autowired PlatformTransactionManager manager;

    @Test void concurrentFirstReplacementsLeaveOneCommittedCopy() throws Exception {
        String type = "concurrent_index_test";
        var doc = KnowledgeSource.KnowledgeDoc.of(type, 1L, "并发重建", KnowledgeSource.Tier.T1,
                List.of(KnowledgeSource.Section.of("第一节", "正文")), null);
        var source = mock(KnowledgeSource.class);
        when(source.sourceType()).thenReturn(type);
        when(source.extractOne(1L)).thenReturn(List.of(doc));
        var indexer = new KnowledgeIndexer(List.of(source), chunks, new KnowledgeChunker(), organizations);
        var tx = new TransactionTemplate(manager);
        var barrier = new CyclicBarrier(2);
        Callable<Integer> replace = () -> {
            OrgContext.set(1L);
            try {
                barrier.await(10, TimeUnit.SECONDS);
                return tx.execute(status -> indexer.reindexSource(type, 1L));
            } finally {
                OrgContext.clear();
            }
        };
        OrgContext.set(1L);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(replace);
            var second = pool.submit(replace);
            assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(second.get(15, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(chunks.countBySourceType(type)).isEqualTo(1);
        } finally {
            try {
                tx.executeWithoutResult(status -> chunks.deleteBySourceType(type));
            } finally {
                OrgContext.clear();
            }
        }
    }
}

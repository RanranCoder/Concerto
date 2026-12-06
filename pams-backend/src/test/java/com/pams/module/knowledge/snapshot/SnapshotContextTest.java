package com.pams.module.knowledge.snapshot;

import com.pams.common.BizException;
import com.pams.common.OrgContext;
import com.pams.module.knowledge.repository.KbSnapshotRepository;
import com.pams.module.knowledge.service.KnowledgeIndexer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SnapshotContextTest {
    @AfterEach void clear() { OrgContext.clear(); }

    @Test
    void missingContextCannotGenerateOrPruneDefaultOrganization() {
        var registry = mock(SnapshotSpecRegistry.class);
        var repository = mock(KbSnapshotRepository.class);
        var indexer = mock(KnowledgeIndexer.class);
        var generator = new SnapshotGenerator(registry, repository, indexer);
        OrgContext.clear();
        assertThatThrownBy(generator::generateAll).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> generator.generateOne(null, null)).isInstanceOf(BizException.class);
        assertThatThrownBy(generator::pruneOldSnapshots).isInstanceOf(BizException.class);
        verifyNoInteractions(registry, repository, indexer);
    }
}

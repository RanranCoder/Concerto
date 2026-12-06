package com.pams.module.knowledge.snapshot;

import com.pams.common.OrgContext;
import com.pams.module.org.repository.OrganizationRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SnapshotGenerationTaskTest {
    @AfterEach void clear() { OrgContext.clear(); }

    @Test
    void onlyEnabledOrganizationsAreRequestedAndEnumerationFailureRestoresContext() {
        var organizations = mock(OrganizationRepository.class);
        var generator = mock(SnapshotGenerator.class);
        var task = new SnapshotGenerationTask(organizations, generator);
        OrgContext.set(71L);
        when(organizations.findByStatusOrderByIdAsc(1)).thenThrow(new IllegalStateException("enumeration failure"));
        assertThatThrownBy(task::dailyGenerate).isInstanceOf(IllegalStateException.class);
        assertThat(OrgContext.get()).isEqualTo(71L);
        verifyNoInteractions(generator);
    }

    @Test
    void emptyEnabledOrganizationListDoesNotFallBackToDefaultTenant() {
        var organizations = mock(OrganizationRepository.class);
        var generator = mock(SnapshotGenerator.class);
        when(organizations.findByStatusOrderByIdAsc(1)).thenReturn(List.of());
        OrgContext.clear();
        new SnapshotGenerationTask(organizations, generator).dailyGenerate();
        assertThat(OrgContext.get()).isNull();
        verifyNoInteractions(generator);
    }
}

package com.pams.module.knowledge.source;

import com.pams.module.activity.entity.*;
import com.pams.module.activity.repository.*;
import com.pams.module.activity.service.PlanAccessService;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ActivityPlanSourceTest {
    @Test void bothVersionsReindexInTenantEvenIfFirstFails() {
        var indexer=mock(com.pams.module.knowledge.service.KnowledgeIndexer.class);
        var jobs=new java.util.ArrayList<Runnable>();
        var listener=new com.pams.module.knowledge.listener.KnowledgeIndexListener(indexer,jobs::add);
        when(indexer.reindexSource("activity_plan",7L)).thenThrow(new IllegalStateException("test failure"));
        when(indexer.reindexSource("activity_plan",9L)).thenAnswer(call->{
            assertThat(com.pams.common.OrgContext.get()).isEqualTo(17L);
            return 1;
        });
        com.pams.common.OrgContext.set(17L);
        try {
            listener.onBindingChanged(new com.pams.module.activity.service.ActivityChangeService.BindingChanged(7L,9L));
        } finally { com.pams.common.OrgContext.clear(); }
        jobs.forEach(Runnable::run);
        verify(indexer).reindexSource("activity_plan",7L);
        verify(indexer).reindexSource("activity_plan",9L);
        assertThat(com.pams.common.OrgContext.get()).isNull();
    }

    @Test void bindingRatherThanVersionNumberDeterminesCurrentPlan() {
        var plans=mock(ActivityPlanRepository.class);
        var activities=mock(ActivityRepository.class);
        var source=new ActivityPlanSource(plans,activities,mock(PlanAccessService.class));
        var plan=new ActivityPlan();
        plan.setId(7L);
        plan.setActivityId(8L);
        plan.setVersion(2);
        plan.setStatus(ActivityPlan.PlanStatus.APPROVED);
        plan.setUpdatedAt(LocalDateTime.of(2026,12,1,8,30));
        plan.setContent("核对执行定稿");
        var activity=new Activity();
        activity.setEffectivePlanId(7L);
        when(activities.findById(8L)).thenReturn(Optional.of(activity));
        when(plans.findById(7L)).thenReturn(Optional.of(plan));
        var current=source.extractOne(7L).getFirst();
        assertThat(current.title()).contains("v2","当前执行定稿");
        assertThat(current.asOf()).isEqualTo(plan.getUpdatedAt());
        assertThat(source.link(7L)).isEqualTo("/activities/8?tab=plan&planId=7");
        activity.setEffectivePlanId(9L);
        assertThat(source.extractOne(7L).getFirst().title()).contains("历史版本");
    }
}

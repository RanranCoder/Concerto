package com.pams.module.agent.tool;

import com.pams.module.activity.entity.Activity;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.archive.service.CreditService;
import com.pams.module.permission.service.TenantAuthorizationService;
import com.pams.security.LoginUser;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class PreviewCreditBatchToolTest {
    @Test
    void confirmationReauthorizesAndNeverParsesLabels() {
        var ledger=mock(CreditService.class);
        var resolver=mock(ActivityResolver.class);
        var auth=mock(TenantAuthorizationService.class);
        var tool=new PreviewCreditBatchTool(ledger,resolver,auth);
        var activity=new Activity();
        activity.setId(1L);
        when(resolver.resolve(1L,null)).thenReturn(new ActivityResolver.Resolution(activity,null));
        var candidate=new CreditService.Candidate(51L,7L,"同名","002","ELIGIBLE","已核验","time","SCAN:ACCOUNT");
        when(ledger.preview(any())).thenReturn(new CreditService.Preview(true,List.of(),List.of(),List.of(candidate),"base"));
        var user=new LoginUser(1L,"tester","测试","STAFF",1,null,null,1L);
        for (var grants:List.of(Set.<String>of(),Set.of("quality:add"),Set.of("quality:activity_add"),Set.of("quality:add","quality:activity_add"))) {
            when(auth.business(1L)).thenReturn(grants);
            var ctx=new ToolContext(user,grants.stream().map(SimpleGrantedAuthority::new).toList(),null,null);
            var result=tool.execute(ctx,Map.of("activityId",1L,"credit",1));
            if (!grants.contains("quality:activity_add")) {
                assertThat(result.status()).isEqualTo("DENIED");
                continue;
            }
            assertThat(result.plan().items().getFirst().id()).isEqualTo(51L);
            when(auth.business(1L)).thenReturn(Set.of());
            assertThat(tool.commit(ctx,result.plan()).status()).isEqualTo("FAILED");
        }
        verify(ledger,never()).confirm(any(),any());
    }
}

package com.pams.module.org;

import com.pams.common.OrgScoped;
import jakarta.persistence.Entity;
import org.hibernate.annotations.TenantId;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.*;

/** Structural gate only; query/authorization safety still requires cross-organization regression tests. */
class TenantEntityContractTest {
    // Exact class allowlist. A new entity must declare its tenant or receive a reviewed, specific exception.
    // These legacy exceptions are inventory, not proof that every query against them is safe (S05).
    private static final Map<String, String> EXCEPTIONS = Map.ofEntries(
            Map.entry("com.pams.entity.Department", "组织注册供给与组织树；显式组织查询，CrossOrgIsolationTest"),
            Map.entry("com.pams.entity.User", "跨组织登录与注册；认证回源及显式组织查询，CrossOrgIsolationTest"),
            Map.entry("com.pams.entity.Role", "角色供给与治理；显式组织授权，TenantRoleManagementTest"),
            Map.entry("com.pams.module.permission.entity.Permission", "全局权限目录，不承载组织业务数据"),
            Map.entry("com.pams.module.permission.entity.RolePermission", "权限目录关联，组织归属由 Role 决定"),
            Map.entry("com.pams.module.org.entity.Organization", "全局租户目录，登录选择与后台任务枚举入口"),
            Map.entry("com.pams.module.org.entity.OrgInvitation", "公开邀请兑换需按 token 查找，组织由邀请归属决定"),
            Map.entry("com.pams.module.org.entity.OrgPosition", "组织注册供给，读写必须显式校验组织"),
            Map.entry("com.pams.module.agent.entity.AgentDefinition", "全局 Agent 定义目录，不按组织复制"),
            Map.entry("com.pams.module.agent.entity.AgentRun", "跨组织 Worker 恢复入口；业务读取须校验运行归属"),
            Map.entry("com.pams.module.agent.entity.AgentRunEvent", "Worker 运行事件；组织权限继承所属 Run"),
            Map.entry("com.pams.module.agent.entity.AgentRequest", "运行请求幂等账本；必须校验用户与组织"),
            Map.entry("com.pams.module.agent.entity.AgentWorkItem", "跨组织 Worker 租约调度；访问继承 Run 授权"),
            Map.entry("com.pams.module.agent.entity.AgentStep", "运行步骤，无独立组织字段；访问继承 Run 授权"),
            Map.entry("com.pams.module.agent.entity.AgentReviewIssue", "运行审阅问题，无独立组织字段；访问继承 Run 授权"),
            Map.entry("com.pams.module.agent.entity.AgentArtifact", "运行成果；访问必须校验所属 Run 与用户组织"),
            Map.entry("com.pams.module.agent.entity.AgentArtifactVersion", "成果版本，无独立组织字段；访问继承 Artifact 授权")
    );

    @Test
    void everyEntityDeclaresTenantOrAnExactDocumentedException() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
        Set<String> exceptionsUsed = new TreeSet<>();
        var entities = scanner.findCandidateComponents("com.pams");
        assertThat(entities).isNotEmpty();
        for (var bean : entities) {
            Class<?> type = Class.forName(bean.getBeanClassName());
            List<Field> tenantFields = fields(type).stream().filter(f -> f.isAnnotationPresent(TenantId.class)).toList();
            if (EXCEPTIONS.containsKey(type.getName())) {
                assertThat(EXCEPTIONS.get(type.getName())).isNotBlank();
                assertThat(tenantFields).as("已隔离实体应移除过期例外：%s", type.getName()).isEmpty();
                exceptionsUsed.add(type.getName());
            } else {
                assertThat(tenantFields).as("实体缺少租户声明或经审查的例外：%s", type.getName()).hasSize(1);
                assertThat(OrgScoped.class.isAssignableFrom(type)).as(type.getName()).isTrue();
                assertThat(tenantFields.getFirst().getType()).isEqualTo(Long.class);
            }
        }
        assertThat(exceptionsUsed).as("删除或改名实体后必须同步清理例外")
                .containsExactlyInAnyOrderElementsOf(EXCEPTIONS.keySet());
    }

    @Test
    void regressionEntitiesCannotBeGrandfatheredIntoExceptions() {
        assertThat(EXCEPTIONS.keySet()).doesNotContain(
                "com.pams.module.archive.entity.TemplateAsset",
                "com.pams.module.archive.entity.FileRecord",
                "com.pams.module.agent.entity.AgentBenchmark",
                "com.pams.module.knowledge.entity.KbSnapshot",
                "com.pams.module.knowledge.entity.KbChunk");
    }

    private static List<Field> fields(Class<?> type) {
        var result = new ArrayList<Field>();
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            result.addAll(Arrays.asList(current.getDeclaredFields()));
        }
        return result;
    }
}

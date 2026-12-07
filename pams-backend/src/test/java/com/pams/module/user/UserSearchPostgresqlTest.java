package com.pams.module.user;

import com.pams.common.OrgContext;
import com.pams.support.PostgresqlAcceptanceDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "PAMS_POSTGRESQL_ACCEPTANCE", matches = "1")
@Transactional
class UserSearchPostgresqlTest {
    @Autowired JdbcTemplate db;
    @Autowired UserService users;

    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry registry) {
        PostgresqlAcceptanceDatabase.register(registry);
    }

    @Test
    void userPageUsesPostgresqlCollationAndTreatsSearchMetacharactersLiterally() {
        assertThat(db.queryForObject("SELECT current_setting('server_version_num')::int", Integer.class))
                .isBetween(180000, 189999);
        String marker = UUID.randomUUID().toString().substring(0, 8);
        long otherOrg = db.queryForObject("INSERT INTO organization(name) VALUES (?) RETURNING id",
                Long.class, "检索验收-" + marker);
        long localRole = role(1L, marker);
        long otherRole = role(otherOrg, marker);
        long match = user(1L, localRole, "Réunion-" + marker + "-%_\\",
                "中文名单-" + marker, 0);
        user(1L, localRole, "Reunion-" + marker + "-abc", "对照-" + marker, 0);
        user(1L, localRole, "Reunion-" + marker + "-%_\\-deleted", "中文名单-" + marker, 1);
        user(otherOrg, otherRole, "Reunion-" + marker + "-%_\\-other", "中文名单-" + marker, 0);

        OrgContext.set(1L);
        try {
            for (String query : new String[]{"REUNION-" + marker + "-%", marker + "-%_", marker + "-%_\\", "中文名单-" + marker}) {
                var result = users.page(query, null, null, false, 1, 1);
                assertThat(result.getRecords()).extracting(row -> row.get("id")).containsExactly(match);
                assertThat(result.getTotal()).isEqualTo(1L);
            }
        } finally {
            OrgContext.clear();
        }
    }

    @Test
    void migratedUsernameUniqueConstraintUsesTheSameCollation() {
        String marker = UUID.randomUUID().toString().substring(0, 8);
        long role = role(1L, marker);
        user(1L, role, "Réunion-" + marker, "姓名", 0);
        assertThatThrownBy(() -> user(1L, role, "REUNION-" + marker, "同名", 0))
                .isInstanceOf(DuplicateKeyException.class);
    }

    private long role(long org, String marker) {
        return db.queryForObject("INSERT INTO sys_role(org_id,code,name) VALUES (?,?,'测试角色') RETURNING id",
                Long.class, org, "PG_SEARCH_" + marker);
    }

    private long user(long org, long role, String username, String realName, int deleted) {
        return db.queryForObject("""
                INSERT INTO sys_user(org_id,role_id,username,password,real_name,deleted)
                VALUES (?,?,?,'fixture',?,?) RETURNING id
                """, Long.class, org, role, username, realName, deleted);
    }
}

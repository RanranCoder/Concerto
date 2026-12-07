package com.pams.module.notification;

import com.pams.common.OrgContext;
import com.pams.module.notification.entity.NotificationType;
import com.pams.module.notification.service.NotificationService;
import com.pams.support.PostgresqlAcceptanceDatabase;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class NotificationPageQueryTest {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationPageQueryTest.class);
    @MockitoSpyBean JdbcTemplate db;
    @Autowired NotificationService notifications;

    @DynamicPropertySource
    static void optionalPostgres(DynamicPropertyRegistry registry) {
        PostgresqlAcceptanceDatabase.registerIfRequested(registry);
    }

    @Test
    void systemNotificationPageDoesNotAddQueriesPerMessage() {
        long user = db.queryForObject("SELECT id FROM sys_user WHERE username='teacher'", Long.class);
        for (int i = 0; i < 12; i++) {
            String title = "batch-notification-query-" + i;
            db.update("INSERT INTO notification(type,title,content,org_id) VALUES ('SYSTEM',?,'fixture',1)", title);
            db.update("""
                    INSERT INTO notification_inbox(org_id,user_id,message_id,created_at)
                    SELECT 1,?,id,CURRENT_TIMESTAMP FROM notification WHERE org_id=1 AND title=?
                    """, user, title);
        }
        OrgContext.set(1L);
        try {
            long single = countFor(user, 1);
            long many = countFor(user, 12);
            LOG.info("Inbox page JDBC SELECT calls (1 / 12 rows): {} / {}", single, many);
            assertThat(many).as("JDBC SELECT counts for 1 and 12 rows: %d and %d", single, many)
                    .isEqualTo(single).isLessThanOrEqualTo(12);
            assertThat(notifications.pageForUser(user, null, null, NotificationType.SYSTEM, 0, Integer.MAX_VALUE).getSize())
                    .isEqualTo(100);
        } finally {
            OrgContext.clear();
        }
    }

    private long countFor(long user, int size) {
        clearInvocations(db);
        var page = notifications.pageForUser(user, null, null, NotificationType.SYSTEM, 1, size);
        assertThat(page.getRecords()).hasSize(size).allSatisfy(row -> assertThat(row.getTitle()).startsWith("batch-notification-query-"));
        return mockingDetails(db).getInvocations().stream()
                .filter(call -> call.getArguments().length > 0 && call.getArguments()[0] instanceof String sql
                        && sql.stripLeading().startsWith("SELECT"))
                .count();
    }
}

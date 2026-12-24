package com.pams.module.activity;

import com.pams.common.OrgContext;
import com.pams.common.BizException;
import com.pams.module.activity.entity.Signin;
import com.pams.module.activity.service.SigninRosterService;
import com.pams.module.activity.service.SigninService;
import com.pams.module.notification.event.SigninCompletedEvent;
import com.pams.support.PostgresqlAcceptanceDatabase;
import com.pams.security.LoginUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@RecordApplicationEvents
@Timeout(20)
class SigninRosterWorkflowTest {
    @Autowired SigninRosterService rosters;
    @Autowired SigninService signins;
    @Autowired JdbcTemplate db;
    @Autowired ApplicationEvents events;
    private long activity;

    @DynamicPropertySource
    static void optionalPostgres(DynamicPropertyRegistry registry) {
        PostgresqlAcceptanceDatabase.registerIfRequested(registry);
    }

    @BeforeEach
    void createFixture() {
        OrgContext.set(1L);
        String name = "signin-fixture-" + UUID.randomUUID();
        db.update("INSERT INTO activity(name,org_id,type,status,deleted) VALUES (?,1,'OTHER','EXECUTING',0)", name);
        activity = db.queryForObject("SELECT id FROM activity WHERE name=?", Long.class, name);
    }

    @AfterEach
    void cleanup() {
        try {
            db.update("DELETE FROM activity_participant WHERE activity_id=? AND org_id=1", activity);
            db.update("DELETE FROM signin WHERE activity_id=? AND org_id=1", activity);
            db.update("DELETE FROM signin_roster WHERE activity_id=? AND org_id=1", activity);
            db.update("DELETE FROM activity WHERE id=? AND org_id=1", activity);
        } finally {
            OrgContext.clear();
        }
    }

    private long roster(String json) {
        db.update("INSERT INTO signin_roster(activity_id,fields_json,org_id) VALUES (?,?,1)", activity, json);
        return db.queryForObject("SELECT MAX(id) FROM signin_roster WHERE activity_id=? AND org_id=1", Long.class, activity);
    }

    @Test
    void scanAndBackfillCountCustomValuesAndNotifyOnlyWhenEveryRowMatches() {
        roster("{\"姓名\":\"测试甲\",\"学号\":\"001\",\"核验号\":\"A\"}");
        long second = roster("{\"姓名\":\"测试乙\",\"学号\":\"002\",\"核验号\":\"B\"}");
        String token = signins.generateToken(activity, Signin.ScanMode.GUEST).getToken();
        signins.scanSignin(token, "测试甲", "001", Map.of("核验号", "wrong"));
        assertThat(rosters.summary(activity).getSigned()).isZero();
        signins.scanSignin(token, "测试甲", "001", Map.of("核验号", " A "));
        assertThat(rosters.summary(activity).getSigned()).isEqualTo(1);
        assertThat(events.stream(SigninCompletedEvent.class)).isEmpty();
        assertThat(rosters.backfill(activity, List.of(second, second), 1L)).isEqualTo(1);
        assertThat(rosters.backfill(activity, List.of(second), 1L)).isZero();
        assertThat(rosters.summary(activity).getSigned()).isEqualTo(2);
        assertThat(events.stream(SigninCompletedEvent.class)).singleElement().satisfies(event -> {
            assertThat(event.getSigned()).isEqualTo(2);
            assertThat(event.getExpected()).isEqualTo(2);
        });
    }

    @Test
    void guestAndFormalWithoutShiftHaveDistinctReceiptsAndGuestCannotCompleteFormalRoster() {
        long member = db.queryForObject("SELECT MIN(id) FROM sys_user WHERE org_id=1 AND status=1 AND deleted=0", Long.class);
        String name = db.queryForObject("SELECT real_name FROM sys_user WHERE id=?", String.class, member);
        roster("{\"姓名\":\"" + name + "\",\"核验号\":\"A\"}");
        String guestToken = signins.generateToken(activity, Signin.ScanMode.GUEST).getToken();
        var guest = signins.scanSignin(guestToken, name, null, Map.of("核验号", "A"));
        var guestRetry = signins.scanSignin(guestToken, " " + name + " ", null, Map.of("核验号", " A "));
        assertThat(guest.getId()).isEqualTo(guestRetry.getId());
        assertThat(guest.getScanVerification()).isEqualTo(Signin.ScanVerification.SELF_REPORTED);
        assertThat(guest.getPersonId()).isNull();

        String formalToken = signins.generateToken(activity, Signin.ScanMode.ACCOUNT).getToken();
        assertThat(signins.scanRequiresAccount(activity)).isTrue();
        assertThat(rosters.summary(activity).getSigned()).isZero();
        assertThatThrownBy(() -> signins.scanSignin(formalToken, name, null, Map.of("核验号", "A")))
                .isInstanceOfSatisfying(BizException.class, ex -> assertThat(ex.getCode()).isEqualTo(2307));
        var wrongOrg = new LoginUser(member, "fixture", name, "STAFF", 1, null, null, 2L);
        assertThatThrownBy(() -> signins.scanSignin(formalToken, name, null, Map.of(), wrongOrg))
                .isInstanceOfSatisfying(BizException.class, ex -> assertThat(ex.getCode()).isEqualTo(2307));
        assertThatThrownBy(() -> signins.scanSignin(guestToken, name, null))
                .isInstanceOfSatisfying(BizException.class, ex -> assertThat(ex.getCode()).isEqualTo(2302));

        var account = new LoginUser(member, "fixture", name, "STAFF", 1, null, null, 1L);
        var formal = signins.scanSignin(formalToken, "submitted name", "untrusted", Map.of("核验号", "A"), account);
        var retry = signins.scanSignin(formalToken, null, null, Map.of("核验号", "B"), account);
        assertThat(formal.getId()).isEqualTo(retry.getId());
        assertThat(formal.getScanVerification()).isEqualTo(Signin.ScanVerification.ACCOUNT);
        assertThat(formal.getName()).isEqualTo(name);
        assertThat(formal.getPersonId()).isEqualTo(member);
        assertThat(formal.getStudentNo()).isNotEqualTo("untrusted");
        assertThat(formal.getScheduleId()).isNull();
        assertThat(signins.count(activity)).isEqualTo(2);
        assertThat(rosters.summary(activity).getSigned()).isEqualTo(1);
        assertThat(events.stream(SigninCompletedEvent.class).map(SigninCompletedEvent::isFormal))
                .containsExactly(false, true);
    }

    @Test
    void concurrentBackfillsCommitOneRecordForTheSameRosterIdentity() throws Exception {
        long row = roster("{\"姓名\":\"测试甲\",\"核验号\":\"A\"}");
        var start = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> backfill(row, start));
            var second = threads.submit(() -> backfill(row, start));
            start.countDown();
            assertThat(List.of(first.get(8, TimeUnit.SECONDS), second.get(8, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(1, 0);
        }
        assertThat(signins.count(activity)).isEqualTo(1);
        assertThat(rosters.summary(activity).getSigned()).isEqualTo(1);
    }

    @Test
    void concurrentIdenticalVisitorSubmissionsReturnOneReceipt() throws Exception {
        String token = signins.generateToken(activity, Signin.ScanMode.GUEST).getToken();
        var start = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> scanVisitor(token, start));
            var second = threads.submit(() -> scanVisitor(token, start));
            start.countDown();
            assertThat(first.get(8, TimeUnit.SECONDS)).isNotNull().isEqualTo(second.get(8, TimeUnit.SECONDS));
        }
        assertThat(signins.count(activity)).isEqualTo(1);
    }

    private Long scanVisitor(String token, CountDownLatch start) throws InterruptedException {
        OrgContext.set(1L);
        try {
            start.await();
            return signins.scanSignin(token, "访客", null, Map.of("核验号", "01")).getId();
        } finally {
            OrgContext.clear();
        }
    }

    private int backfill(long row, CountDownLatch start) throws InterruptedException {
        OrgContext.set(1L);
        try {
            start.await();
            return rosters.backfill(activity, List.of(row), 1L);
        } finally {
            OrgContext.clear();
        }
    }
}

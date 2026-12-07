package com.pams.module.routine;

import com.pams.common.BizException;
import com.pams.common.OrgContext;
import com.pams.module.activity.entity.ActivityStatus;
import com.pams.module.activity.service.ActivityService;
import com.pams.module.activity.service.SigninService;
import com.pams.module.activity.entity.Signin;
import com.pams.module.routine.dto.ActivityScheduleSaveRequest;
import com.pams.module.routine.dto.AttendanceStatusRequest;
import com.pams.module.routine.service.ActivityScheduleService;
import com.pams.module.routine.service.AttendanceAutoJob;
import com.pams.module.routine.service.AttendanceManageService;
import com.pams.module.routine.service.AttendanceWindow;
import com.pams.security.LoginUser;
import com.pams.support.PostgresqlAcceptanceDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@EnabledIf("databaseRequested")
@Timeout(35)
class RoutinePostgresqlConcurrencyTest {
    @Autowired JdbcTemplate db;
    @Autowired PlatformTransactionManager manager;
    @Autowired SigninService signins;
    @Autowired AttendanceAutoJob settlement;
    @Autowired AttendanceManageService attendance;
    @Autowired ActivityScheduleService publication;
    @Autowired ActivityService activities;

    static boolean databaseRequested() {
        return "1".equals(System.getenv("PAMS_POSTGRESQL_ACCEPTANCE"));
    }

    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry registry) {
        PostgresqlAcceptanceDatabase.register(registry);
    }

    @BeforeEach
    void requireIsolatedSchema() {
        assertThat(db.queryForObject("SELECT current_database()", String.class)).startsWith("pams_acceptance_");
    }

    private record Shift(long activity, long schedule, long attendance, String token, LocalDateTime end, long member) {}

    private Shift shift(LocalDateTime end) {
        String name = "考勤并发-" + UUID.randomUUID();
        db.update("INSERT INTO activity(name, org_id, status, deleted) VALUES (?,1,'EXECUTING',0)", name);
        long activity = db.queryForObject("SELECT id FROM activity WHERE name=?", Long.class, name);
        db.update("""
                INSERT INTO schedule(schedule_type,activity_id,schedule_date,start_time,end_time,status,org_id)
                VALUES ('ACTIVITY',?,?,?,?,'PUBLISHED',1)
                """, activity, end.toLocalDate(), java.time.LocalTime.of(0, 0, 1), end.toLocalTime());
        long schedule = db.queryForObject("SELECT id FROM schedule WHERE activity_id=?", Long.class, activity);
        long member = db.queryForObject("SELECT MIN(id) FROM sys_user WHERE org_id=1 AND status=1 AND deleted=0", Long.class);
        db.update("INSERT INTO schedule_person(schedule_id,user_id,person_name,org_id) VALUES (?,?,'回归成员',1)", schedule, member);
        db.update("""
                INSERT INTO attendance(schedule_id,person_id,person_name,status,status_source,org_id)
                VALUES (?,?,'回归成员','PENDING','AUTO',1)
                """, schedule, member);
        long row = db.queryForObject("SELECT id FROM attendance WHERE schedule_id=?", Long.class, schedule);
        return new Shift(activity, schedule, row, signins.generateToken(activity).getToken(), end, member);
    }

    @Test
    void concurrentScansWriteOneSigninAndOneResult() throws Exception {
        var shift = shift(AttendanceWindow.now().plusMinutes(8));
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { start.await(); return scanReceipt(shift).getId(); });
            var second = pool.submit(() -> { start.await(); return scanReceipt(shift).getId(); });
            start.countDown();
            assertThat(first.get(12, TimeUnit.SECONDS)).isNotNull()
                    .isEqualTo(second.get(12, TimeUnit.SECONDS));
        }
        assertThat(signCount(shift)).isEqualTo(1);
        assertThat(status(shift)).isEqualTo("LATE");
    }

    @Test
    void explicitVisitorCodeCannotChangeScheduledAttendance() throws Exception {
        var shift = shift(AttendanceWindow.now().plusMinutes(8));
        var guest = inOrg(() -> {
            String token = signins.generateToken(shift.activity(), Signin.ScanMode.GUEST).getToken();
            return signins.scanSignin(token, "回归成员", "12345");
        });
        assertThat(guest.getScanVerification()).isEqualTo(Signin.ScanVerification.SELF_REPORTED);
        assertThat(guest.getPersonId()).isNull();
        assertThat(guest.getScheduleId()).isNull();
        assertThat(status(shift)).isEqualTo("PENDING");
        assertThat(signCount(shift)).isZero();
    }

    @Test
    void overlappingDraftsForTheSameMemberCannotBothPublish() throws Exception {
        long member = db.queryForObject("SELECT MIN(id) FROM sys_user WHERE org_id=1 AND status=1 AND deleted=0", Long.class);
        var firstFreeDate = AttendanceWindow.now().toLocalDate().plusDays(5);
        var lastFixture = db.queryForObject("SELECT MAX(schedule_date) FROM schedule WHERE org_id=1", java.time.LocalDate.class);
        var date = lastFixture != null && !lastFixture.isBefore(firstFreeDate) ? lastFixture.plusDays(1) : firstFreeDate;
        long first = draftFor(member, date);
        long second = draftFor(member, date);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { start.await(); return publishDraft(first); });
            var b = pool.submit(() -> { start.await(); return publishDraft(second); });
            start.countDown();
            assertThat(java.util.List.of(a.get(12, TimeUnit.SECONDS), b.get(12, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(db.queryForObject("SELECT COUNT(*) FROM schedule WHERE id IN (?,?) AND status='PUBLISHED'",
                Integer.class, first, second)).isEqualTo(1);
    }

    private long draftFor(long member, java.time.LocalDate date) {
        String name = "发布并发-" + UUID.randomUUID();
        db.update("INSERT INTO activity(name, org_id, status, deleted) VALUES (?,1,'EXECUTING',0)", name);
        long activity = db.queryForObject("SELECT id FROM activity WHERE name=?", Long.class, name);
        db.update("""
                INSERT INTO schedule(schedule_type,activity_id,schedule_date,start_time,end_time,status,org_id)
                VALUES ('ACTIVITY',?,?,'09:00:00','10:00:00','DRAFT',1)
                """, activity, date);
        long schedule = db.queryForObject("SELECT id FROM schedule WHERE activity_id=?", Long.class, activity);
        db.update("INSERT INTO schedule_person(schedule_id,user_id,person_name,org_id) VALUES (?,?,'回归成员',1)", schedule, member);
        return schedule;
    }

    private boolean publishDraft(long id) throws Exception {
        return inOrg(() -> {
            try {
                publication.publish(id);
                return true;
            } catch (BizException error) {
                assertThat(error).hasMessageContaining("此时段排班");
                return false;
            }
        });
    }

    @Test
    void scanSettlementAndManualCorrectionKeepOneConsistentResult() throws Exception {
        var shift = shift(AttendanceWindow.now().plusSeconds(5));
        var waiting = new CountDownLatch(1);
        var scanStarted = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(3)) {
            var scan = pool.submit(() -> {
                waiting.await();
                scanStarted.countDown();
                return scan(shift);
            });
            var end = pool.submit(() -> {
                waiting.await();
                while (AttendanceWindow.now().isBefore(shift.end())) Thread.sleep(30);
                settlement.run();
                return null;
            });
            var manual = pool.submit(() -> {
                waiting.await();
                while (AttendanceWindow.now().isBefore(shift.end())) Thread.sleep(30);
                return inOrg(() -> {
                    var request = new AttendanceStatusRequest();
                    request.setNewStatus("LEAVE");
                    request.setRemark("测试确认请假");
                    return attendance.updateStatus(shift.attendance(), request, 1L, "测试管理员");
                });
            });
            new TransactionTemplate(manager).executeWithoutResult(tx -> {
                db.queryForObject("SELECT id FROM schedule WHERE id = ? FOR UPDATE", Long.class, shift.schedule());
                waiting.countDown();
                try {
                    assertThat(scanStarted.await(2, TimeUnit.SECONDS)).isTrue();
                    while (AttendanceWindow.now().isBefore(shift.end())) Thread.sleep(30);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            });
            assertThat(scan.get(12, TimeUnit.SECONDS)).isIn(200, 409, 2306);
            end.get(12, TimeUnit.SECONDS);
            manual.get(12, TimeUnit.SECONDS);
        }
        assertThat(status(shift)).isEqualTo("LEAVE");
        assertThat(signCount(shift)).isBetween(0, 1);
        assertThat(db.queryForObject("SELECT status_source FROM attendance WHERE id=?", String.class, shift.attendance()))
                .isEqualTo("MANUAL");
        assertThat(db.queryForObject("SELECT status FROM schedule WHERE id=?", String.class, shift.schedule()))
                .isEqualTo("ENDED");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM attendance_audit WHERE attendance_id=?", Integer.class, shift.attendance()))
                .isEqualTo(1);
    }

    @Test
    void settlementDoesNotInventAbsenceForAFormerlyUntrackedShift() {
        var shift = shift(AttendanceWindow.now().minusDays(1));
        db.update("DELETE FROM attendance WHERE id=?", shift.attendance());
        settlement.run();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM attendance WHERE schedule_id=?", Integer.class, shift.schedule()))
                .isZero();
        assertThat(db.queryForObject("SELECT status FROM schedule WHERE id=?", String.class, shift.schedule()))
                .isEqualTo("ENDED");
    }

    @Test
    void stateTransitionRechecksTheCommittedStatusAfterWaitingForAnotherWriter() throws Exception {
        var shift = shift(AttendanceWindow.now().plusDays(1));
        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<Integer> competing = inOrg(() -> new TransactionTemplate(manager).execute(tx -> {
                activities.changeStatus(shift.activity(), ActivityStatus.FINISHED);
                tx.flush();
                var attempt = pool.submit(() -> inOrg(() -> {
                    try {
                        activities.changeStatus(shift.activity(), ActivityStatus.PLAN_REVIEW);
                        return 200;
                    } catch (BizException error) {
                        return error.getCode();
                    }
                }));
                waitForTransaction(attempt);
                return attempt;
            }));
            assertThat(competing.get(12, TimeUnit.SECONDS)).isEqualTo(2002);
        }
        assertThat(db.queryForObject("SELECT status FROM activity WHERE id=?", String.class, shift.activity()))
                .isEqualTo("FINISHED");
    }

    @Test
    void deletionWinsAgainstInFlightSettlementAndPreservesReviewedAttendance() throws Exception {
        var shift = shift(AttendanceWindow.now().minusDays(1));
        long reviewed = db.queryForObject("""
                INSERT INTO attendance(schedule_id,person_name,status,status_source,org_id)
                VALUES (?,'已审核成员','LEAVE','MANUAL',1) RETURNING id
                """, Long.class, shift.schedule());
        db.update("""
                INSERT INTO attendance_audit(attendance_id,old_status,new_status,org_id)
                VALUES (?,'PENDING','LEAVE',1)
                """, reviewed);
        long draft = db.queryForObject("""
                INSERT INTO schedule(schedule_type,activity_id,status,org_id)
                VALUES ('ACTIVITY',?,'DRAFT',1) RETURNING id
                """, Long.class, shift.activity());
        long ended = db.queryForObject("""
                INSERT INTO schedule(schedule_type,activity_id,status,org_id)
                VALUES ('ACTIVITY',?,'ENDED',1) RETURNING id
                """, Long.class, shift.activity());

        try (var pool = Executors.newSingleThreadExecutor()) {
            var running = inOrg(() -> new TransactionTemplate(manager).execute(tx -> {
                activities.delete(shift.activity());
                tx.flush();
                var attempt = pool.submit(settlement::run);
                waitForTransaction(attempt);
                return attempt;
            }));
            running.get(12, TimeUnit.SECONDS);
        }
        assertThat(scheduleStatus(shift.schedule())).isEqualTo("CANCELLED");
        assertThat(scheduleStatus(draft)).isEqualTo("CANCELLED");
        assertThat(scheduleStatus(ended)).isEqualTo("ENDED");
        assertThat(status(shift)).isEqualTo("CANCELED");
        assertThat(db.queryForObject("SELECT status FROM attendance WHERE id=?", String.class, reviewed)).isEqualTo("LEAVE");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM attendance_audit WHERE attendance_id=?", Integer.class, reviewed))
                .isEqualTo(1);
        assertThatThrownBy(() -> inOrg(() -> publication.createManual(manualSchedule(shift.activity()))))
                .isInstanceOfSatisfying(BizException.class, error -> assertThat(error.getCode()).isEqualTo(2001));
    }

    @Test
    void automaticAttendanceDoesNotSettleOrBackfillHistoricallyDeletedActivities() {
        var expired = shift(AttendanceWindow.now().minusDays(1));
        var upcoming = shift(AttendanceWindow.now().plusDays(1).withHour(10));
        db.update("UPDATE schedule SET start_time='09:00:00' WHERE id=?", upcoming.schedule());
        db.update("DELETE FROM attendance WHERE id=?", upcoming.attendance());
        db.update("UPDATE activity SET deleted=1 WHERE id IN (?,?)", expired.activity(), upcoming.activity());

        settlement.run();
        settlement.reconcileUpcoming();

        assertThat(scheduleStatus(expired.schedule())).isEqualTo("PUBLISHED");
        assertThat(status(expired)).isEqualTo("PENDING");
        assertThat(scheduleStatus(upcoming.schedule())).isEqualTo("PUBLISHED");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM attendance WHERE schedule_id=?", Integer.class, upcoming.schedule()))
                .isZero();
    }

    private ActivityScheduleSaveRequest manualSchedule(long activityId) {
        var request = new ActivityScheduleSaveRequest();
        request.setActivityId(activityId);
        request.setScheduleDate(AttendanceWindow.now().toLocalDate().plusDays(1));
        request.setStartTime(java.time.LocalTime.of(9, 0));
        request.setEndTime(java.time.LocalTime.of(10, 0));
        return request;
    }

    private String scheduleStatus(long id) {
        return db.queryForObject("SELECT status FROM schedule WHERE id=?", String.class, id);
    }

    private void waitForTransaction(Future<?> contender) {
        int owner = db.queryForObject("SELECT pg_backend_pid()", Integer.class);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        try {
            while (!contender.isDone() && System.nanoTime() < deadline) {
                db.execute("SELECT pg_stat_clear_snapshot()");
                if (Boolean.TRUE.equals(db.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))
                        """, Boolean.class, owner))) return;
                Thread.sleep(25);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
        assertThat(contender.isDone()).as("contender acquired or waited on a database lock").isTrue();
    }

    private int scan(Shift shift) throws Exception {
        try {
            scanReceipt(shift);
            return 200;
        } catch (BizException e) {
            return e.getCode();
        }
    }

    private com.pams.module.activity.entity.Signin scanReceipt(Shift shift) throws Exception {
        return inOrg(() -> {
            var account = new LoginUser(shift.member(), "member", "回归成员", "STAFF", 1, null, null, 1L);
            return signins.scanSignin(shift.token(), null, null, Map.of(), account);
        });
    }

    private <T> T inOrg(Callable<T> task) throws Exception {
        OrgContext.set(1L);
        try {
            return task.call();
        } finally {
            OrgContext.clear();
        }
    }

    private String status(Shift shift) {
        return db.queryForObject("SELECT status FROM attendance WHERE id=?", String.class, shift.attendance());
    }

    private int signCount(Shift shift) {
        return db.queryForObject("SELECT COUNT(*) FROM signin WHERE schedule_id=?", Integer.class, shift.schedule());
    }
}

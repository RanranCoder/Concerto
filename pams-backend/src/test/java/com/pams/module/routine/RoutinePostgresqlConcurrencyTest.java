package com.pams.module.routine;

import com.pams.common.BizException;
import com.pams.module.archive.service.CreditService;
import com.pams.module.archive.service.CreditService.Batch;
import com.pams.module.content.service.ArticleService;
import com.pams.module.party.service.PartyMemberService;
import java.util.List;
import java.math.BigDecimal;
import com.pams.common.OrgContext;
import com.pams.module.activity.entity.ActivityStatus;
import com.pams.module.activity.service.ActivityService;
import com.pams.module.activity.service.ActivityChangeService;
import com.pams.module.activity.service.ActivityChangeService.Change;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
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
    @Autowired ActivityChangeService changes;
    @Autowired CreditService credits;
    @Autowired ArticleService articles;
    @Autowired PartyMemberService party;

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
    void cancellationWinsAgainstInFlightSettlementAndPreservesReviewedAttendance() throws Exception {
        var shift = shift(AttendanceWindow.now().minusDays(1));
        assertThatThrownBy(() -> inOrg(() -> { activities.delete(shift.activity()); return true; }))
                .isInstanceOfSatisfying(BizException.class, error -> assertThat(error.getCode()).isEqualTo(409));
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
                var user=new LoginUser(shift.member(),"member","回归","TEACHER",1,null,null,1L);
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user,null,List.of()));
                try {
                    var preview=changes.preview(shift.activity(),new Change("CANCEL",null,null,null,null,null,null));
                    changes.change(shift.activity(),new Change("CANCEL",null,null,"取消",UUID.randomUUID().toString(),preview.fingerprint(),Map.of()));
                } finally { SecurityContextHolder.clearContext(); }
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

    @Test
    void archiveRechecksLateShiftsEvenForOldClientsAndQuarantinesLegacyAbsence() throws Exception {
        var shift = shift(AttendanceWindow.now().minusDays(1));
        db.update("UPDATE activity SET status='FINISHED' WHERE id=?",shift.activity());
        db.update("UPDATE schedule SET status='CANCELLED' WHERE id=?",shift.schedule());
        var check = inOrg(() -> activities.closure(shift.activity()));
        assertThat(check.get("allowed")).isEqualTo(true);
        db.update("UPDATE schedule SET status='PUBLISHED' WHERE id=?",shift.schedule());
        for (Long revision : java.util.Arrays.asList((Long)check.get("baseline"),null)) {
            assertThatThrownBy(() -> inOrg(() -> {
                activities.changeStatus(shift.activity(),ActivityStatus.ARCHIVED,revision,null);
                return true;
            })).isInstanceOfSatisfying(BizException.class, ex -> assertThat(ex.getCode()).isEqualTo(409));
        }
        db.update("UPDATE activity SET status='ARCHIVED',created_by=? WHERE id=?",shift.member(),shift.activity());
        settlement.run();
        settlement.run();
        assertThat(db.queryForObject("SELECT count(*) FROM activity_exception WHERE org_id=1 AND source_type='SHIFT' AND source_id=?",
                Integer.class,shift.schedule())).isOne();
        assertThat(status(shift)).isEqualTo("PENDING");
        assertThat(scheduleStatus(shift.schedule())).isEqualTo("PUBLISHED");
        new TransactionTemplate(manager).executeWithoutResult(tx ->
                publication.resolveArchivedShift(shift.activity(),shift.schedule(),true));
        assertThat(status(shift)).isEqualTo("ABSENT");
        assertThat(scheduleStatus(shift.schedule())).isEqualTo("ENDED");
    }

    private long insert(String sql,Object... args) {
        return db.queryForObject(sql+" RETURNING id",Long.class,args);
    }

    @Test
    void verifiedCreditsRecheckEvidenceDeduplicateAndReverseOnlyOnce() throws Exception {
        long id=insert("INSERT INTO activity(name,org_id,status,deleted) VALUES('同名测试',1,'FINISHED',0)");
        var users=db.queryForList("SELECT id FROM sys_user WHERE org_id=1 AND status=1 AND deleted=0 ORDER BY id LIMIT 2",Long.class);
        for (var user:List.of(users.getLast(),users.getLast(),users.getLast(),users.getFirst()))
            db.update("INSERT INTO signin(activity_id,org_id,name,person_id,sign_time,sign_type,scan_verification) VALUES(?,1,'同名',?,CURRENT_TIMESTAMP,'SCAN','ACCOUNT')",id,user);
        var input=new Batch(id,"参与",BigDecimal.ONE,null,null,null,null);
        var initial=inOrg(() -> credits.preview(input));
        assertThat(initial.items()).extracting(CreditService.Candidate::status).containsExactly("ELIGIBLE","SKIP","SKIP","ELIGIBLE");
        db.update("UPDATE signin SET scan_verification='SELF_REPORTED' WHERE activity_id=? AND person_id=?",id,users.getFirst());
        var stale=new Batch(id,"参与",BigDecimal.ONE,null,null,initial.baseline(),UUID.randomUUID().toString());
        assertThatThrownBy(() -> inOrg(() -> credits.confirm(stale,users.getFirst()))).isInstanceOf(BizException.class);
        assertThat(db.queryForObject("SELECT count(*) FROM credit_record WHERE activity_id=?",Integer.class,id)).isZero();
        var actual=inOrg(() -> credits.preview(input));
        assertThat(actual.items().getLast().status()).isEqualTo("REVIEW");
        var request=new Batch(id,"参与",BigDecimal.ONE,null,null,actual.baseline(),UUID.randomUUID().toString());
        Callable<CreditService.Receipt> call=() -> inOrg(() -> credits.confirm(request,users.getFirst()));
        try (var pool=Executors.newFixedThreadPool(2)) {
            var one=pool.submit(call);
            var two=pool.submit(call);
            var receipt=one.get();
            assertThat(two.get()).isEqualTo(receipt);
            assertThat(receipt.added()).isOne();
            assertThat(db.queryForList("SELECT user_id FROM credit_record WHERE activity_id=?",Long.class,id)).containsExactly(users.getLast());
            var rows=inOrg(() -> credits.details(receipt.batchId()));
            var reversal=new CreditService.Reversal(List.of((Long)rows.getFirst().get("id")),"核对",UUID.randomUUID().toString());
            for (int retry=0;retry<2;retry++)
                assertThat(inOrg(() -> credits.reverse(receipt.batchId(),reversal,users.getFirst()))).isOne();
            assertThat(inOrg(() -> credits.page(null,null,id,1,10)).getTotal()).isZero();
            assertThat(inOrg(() -> credits.details(receipt.batchId())).getFirst().get("reason")).isEqualTo("核对");
        }
    }

    private boolean attempt(Runnable task) throws Exception {
        try {
            return inOrg(() -> { task.run(); return true; });
        } catch (BizException | org.springframework.dao.OptimisticLockingFailureException conflict) {
            return false;
        }
    }

    @Test
    void reviewersAndStageTransitionsHaveOneWinner() throws Exception {
        long article=insert("INSERT INTO article(org_id,title,content,author_id,status,deleted) VALUES(1,'审核','正文',1,'PENDING',0)");
        long member=insert("INSERT INTO party_member(org_id,name,deleted) VALUES(1,'阶段测试',0)");
        try (var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(() -> attempt(() -> articles.review(article,true,null,2L,0L)));
            var b=pool.submit(() -> attempt(() -> articles.review(article,false,"退回",3L,0L)));
            assertThat(a.get()).isNotEqualTo(b.get());
            Callable<Boolean> advance=() -> attempt(() -> party.changeStage(member,"ACTIVE",null,null,null,null));
            var first=pool.submit(advance);
            var second=pool.submit(advance);
            assertThat(first.get()).isNotEqualTo(second.get());
            var edit=new com.pams.module.party.dto.PartyMemberRequest();
            edit.setName("阶段测试");
            edit.setPhone("123");
            assertThat(attempt(() -> party.update(member,edit))).isTrue();
            edit.setPoliticalStatus("正式党员");
            assertThat(attempt(() -> party.update(member,edit))).isFalse();
            assertThat(db.queryForObject("SELECT political_status FROM party_member WHERE id=?",String.class,member)).isEqualTo("入党积极分子");
        }
    }

    @Autowired com.pams.module.member.service.MemberService members;

    @Test
    @org.springframework.transaction.annotation.Transactional
    void termHistoryUsesBoundAccountAndDateRangeOnly() throws Exception {
        var shift = shift(AttendanceWindow.now().plusMinutes(10));
        long session=insert("INSERT INTO member_session(org_id,name) VALUES(1,?)",UUID.randomUUID().toString());
        long next=insert("INSERT INTO member_session(org_id,name) VALUES(1,?)",UUID.randomUUID().toString());
        long first=insert("INSERT INTO member(org_id,session_id,name,student_no,position,deleted) VALUES(1,?,'回归成员','001','STAFF',0)",session);
        long second=insert("INSERT INTO member(org_id,session_id,name,student_no,position,deleted) VALUES(1,?,'回归成员','002','STAFF',0)",session);
        long retained=insert("INSERT INTO member(org_id,session_id,name,student_no,position,deleted) VALUES(1,?,'回归成员','002','STAFF',0)",next);
        var start=shift.end().toLocalDate().atStartOfDay();
        db.update("""
                INSERT INTO member_account_link(org_id,member_id,user_id,session_id,valid_from,valid_to,source,verified_by)
                VALUES(1,?,?,?,?,?,'test',1),(1,?,?,?,?,NULL,'test',1)
                """,second,shift.member(),session,start,start.plusYears(1),retained,shift.member(),next,start.plusYears(1));
        assertThat(inOrg(() -> members.detail(first)).scheduleCount()).isNull();
        assertThat(inOrg(() -> members.detail(second)).scheduleCount()).isPositive();
        assertThat(inOrg(() -> members.detail(retained)).attendanceCount()).isZero();
    }

    @Test
    void partialReversalPreservesBalanceAndOriginalActor() throws Exception {
        long id=insert("INSERT INTO activity(name,org_id,status,deleted) VALUES('部分冲正',1,'FINISHED',0)");
        db.update("""
            INSERT INTO signin(activity_id,org_id,name,person_id,sign_time,sign_type,scan_verification)
            SELECT ?,1,real_name,id,CURRENT_TIMESTAMP,'SCAN','ACCOUNT' FROM sys_user
            WHERE org_id=1 AND status=1 AND deleted=0 ORDER BY id LIMIT 2
            """,id);
        var preview=inOrg(() -> credits.preview(new Batch(id,"参与",BigDecimal.ONE,null,null,null,null)));
        var batch=inOrg(() -> credits.confirm(new Batch(id,"参与",BigDecimal.ONE,null,null,preview.baseline(),UUID.randomUUID().toString()),1L));
        assertThat(batch.added()).isEqualTo(2);
        var rows=inOrg(() -> credits.details(batch.batchId()));
        var request=new CreditService.Reversal(List.of((Long)rows.getFirst().get("id")),"核对",UUID.randomUUID().toString());
        assertThat(inOrg(() -> credits.reverse(batch.batchId(),request,2L))).isOne();
        assertThat(inOrg(() -> credits.page(null,null,id,1,10)).getTotal()).isOne();
        assertThat(inOrg(() -> credits.details(batch.batchId())).getFirst()).containsEntry("record_by",1L).containsEntry("actor_id",2L);
        assertThat(db.queryForObject("SELECT sum(credit) FROM credit_record WHERE activity_id=? AND entry_status='ACTIVE'",BigDecimal.class,id)).isEqualByComparingTo("1.00");
    }
}

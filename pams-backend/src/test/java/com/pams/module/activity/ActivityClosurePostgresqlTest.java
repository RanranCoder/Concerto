package com.pams.module.activity;

import com.pams.common.*;
import com.pams.module.activity.dto.*;
import com.pams.module.activity.entity.*;
import com.pams.module.activity.service.*;
import com.pams.module.activity.service.ActivityChangeService.*;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.content.dto.PublishRequest;
import com.pams.module.content.service.ArticleService;
import com.pams.module.notification.service.*;
import com.pams.security.LoginUser;
import com.pams.support.PostgresqlAcceptanceDatabase;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.*;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named="PAMS_POSTGRESQL_ACCEPTANCE",matches="1")
@Timeout(45)
class ActivityClosurePostgresqlTest {
    @Autowired JdbcTemplate db;
    @Autowired ActivityService activities;
    @Autowired TaskService tasks;
    @Autowired PlanService plans;
    @Autowired ArticleService articles;
    @Autowired ActivityChangeService changes;
    @Autowired ActivityClosureService closure;
    @Autowired PendingWorkService pending;
    @Autowired NotificationReminderService reminders;
    @Autowired SigninService signins;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresqlAcceptanceDatabase.register(registry);
    }

    @BeforeEach
    void login() {
        OrgContext.set(1L);
        var actor=new LoginUser(1L,"test","回归经办人","TEACHER",1,null,null,1L);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor,null,
                AuthorityUtils.createAuthorityList("activity:view","activity:transition","plan:view","plan:edit","plan:submit","article:manage","article:edit","article:submit","article:publish",
                        "content:view","material:view","task:manage","task:view","schedule:publish")));
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
        OrgContext.clear();
    }

    private Long create(boolean plan,boolean material,boolean article) {
        var req=new ActivityRequest();
        req.setName("S2-"+UUID.randomUUID());
        req.setPlanRequired(plan);
        req.setArticleRequired(article);
        req.setMaterialRequired(material);
        req.setStartDate(BusinessTime.today().plusDays(10));
        var id=activities.create(req);
        activities.changeStatus(id,ActivityStatus.PLANNING);
        activities.changeStatus(id,ActivityStatus.PLAN_REVIEW);
        return id;
    }

    private Long value(String sql,Object... args) {
        return db.queryForObject(sql,Long.class,args);
    }

    private void rejected(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(BizException.class);
    }

    private TaskRequest task(Long id) {
        var req=new TaskRequest();
        req.setActivityId(id);
        req.setName("检查会场");
        req.setDeptId(1L);
        req.setAssigneeUserId(8L);
        req.setStartDate(BusinessTime.today());
        req.setEndDate(BusinessTime.today().plusDays(3));
        return req;
    }

    @Test
    void approvedSnapshotAndIndependentDelivery() {
        var id=create(true,false,false);
        rejected(() -> activities.changeStatus(id,ActivityStatus.EXECUTING));
        String insert="INSERT INTO activity_plan(org_id,activity_id,version,status,revision) VALUES(1,?,?,?,0) RETURNING id";
        var first=value(insert,id,1,"APPROVED");
        var second=value(insert,id,2,"PENDING");
        rejected(() -> changes.bind(id,new Binding(second,0L,null)));
        rejected(() -> changes.bind(id,new Binding(first,1L,null)));
        changes.bind(id,new Binding(first,0L,null));
        var req=task(id);
        req.setRequiredForClosure(true);
        req.setRequiresAcceptance(true);
        req.setEndDate(null);
        req.setStartDate(null);
        var t=tasks.create(req,1L);
        rejected(() -> activities.changeStatus(id,ActivityStatus.EXECUTING));
        var tid=t.getId();
        tasks.update(tid,task(id));
        activities.changeStatus(id,ActivityStatus.EXECUTING);
        assertThat(activities.getEntity(id).getEffectivePlanId()).isEqualTo(first);
        rejected(() -> tasks.updateProgress(tid,100));
        var bypass=task(id);
        bypass.setExpectedRevision(tasks.getEntity(tid).getRevision());
        bypass.setProgress(100);
        rejected(() -> tasks.update(tid,bypass));
        rejected(() -> tasks.preview(new TaskPlan.Request(tid,bypass,null,false)));
        var revision=tasks.getEntity(tid).getRevision();
        rejected(() -> tasks.restore(new TaskPlan.Undo(id,List.of(new TaskPlan.UndoEntry(tid,revision,bypass)))));
        var submitted=tasks.decide(tid,null,new TaskService.Decision(revision,null,null,"已交付"),8L,false);
        var delivery=(Long)tasks.deliveries(tid).getFirst().get("id");
        var accept=new TaskService.Decision(submitted.getRevision(),null,true,null);
        rejected(() -> tasks.decide(tid,delivery,accept,8L,false));
        rejected(() -> tasks.decide(tid,delivery,new TaskService.Decision(submitted.getRevision(),null,false," "),1L,false));
        var returned=tasks.decide(tid,delivery,new TaskService.Decision(submitted.getRevision(),null,false,"缺照片"),1L,false);
        assertThat(returned.getAssigneeUserId()).isEqualTo(8L);
        var retry=tasks.decide(tid,null,new TaskService.Decision(returned.getRevision(),null,null,"补交"),8L,false);
        var next=(Long)tasks.deliveries(tid).getFirst().get("id");
        assertThat(tasks.decide(tid,next,new TaskService.Decision(retry.getRevision(),null,true,null),1L,false).getProgress()).isEqualTo(100);
        activities.changeStatus(id,ActivityStatus.FINISHED);
        rejected(() -> activities.changeStatus(id,ActivityStatus.ARCHIVED));
        db.update("UPDATE activity_plan SET status='WITHDRAWN' WHERE id=?",second);
        activities.changeStatus(id,ActivityStatus.ARCHIVED);
    }

    @Test
    void promisedMaterialBlocksAndDeferredArticleClosesFromSource() {
        var id=create(false,true,true);
        activities.changeStatus(id,ActivityStatus.EXECUTING);
        activities.changeStatus(id,ActivityStatus.FINISHED);
        var material=value("SELECT id FROM activity_closure_item WHERE activity_id=? AND kind='MATERIAL'",id);
        var article=value("SELECT id FROM activity_closure_item WHERE activity_id=? AND kind='ARTICLE'",id);
        var source=value("INSERT INTO article(org_id,activity_id,author_id,title,content,status) VALUES(1,?,1,'报道','稿件','DRAFT') RETURNING id",id);
        var due=BusinessTime.now().plusDays(3);
        var decision=new ActivityClosureService.Decision(source,1L,due,"补充照片");
        rejected(() -> closure.decide(id,material,decision));
        closure.decide(id,article,decision);
        rejected(() -> activities.changeStatus(id,ActivityStatus.ARCHIVED));
        var file=value("INSERT INTO material(org_id,activity_id,name,biz_type,file_id) VALUES(1,?,'讲座材料','OTHER',1) RETURNING id",id);
        closure.decide(id,material,new ActivityClosureService.Decision(file,null,null,null));
        activities.changeStatus(id,ActivityStatus.ARCHIVED);
        rejected(() -> tasks.create(task(id),1L));
        var ctx=ToolContext.current(null,null);
        assertThat(pending.summary(ctx).items()).anyMatch(i -> i.entityId()==source && i.type().equals("ARTICLE_WRITE"));
        assertThat(value("SELECT count(*) FROM pg_indexes WHERE schemaname='pams' AND indexname='closure_owner_due'")).isOne();
        reminders.reconcile("ARTICLE",source,BusinessTime.now());
        assertThat(value("SELECT count(*) FROM notification_reminder_source WHERE resource_type='ARTICLE' AND resource_id=? AND active",source)).isOne();
        db.update("UPDATE sys_user SET status=0 WHERE id=8");
        try {
            rejected(() -> closure.decide(id,article,new ActivityClosureService.Decision(source,8L,due,"移交")));
        } finally { db.update("UPDATE sys_user SET status=1 WHERE id=8"); }
        articles.submit(source,1L,false);
        articles.review(source,true,"通过",2L,articles.getEntity(source).getRevision());
        var req=new PublishRequest();
        req.setWxUrl("https://example.org/test");
        articles.publish(source,req,1L,false);
        assertThat(value("SELECT count(*) FROM activity_closure_item WHERE id=? AND status='DONE'",article)).isOne();
        assertThat(pending.summary(ctx).items()).noneMatch(i -> i.entityId()==source && i.entityType().equals("ARTICLE"));
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void inactiveReviewerCanBeReplacedByWithdrawal() {
        var id=create(true,false,false);
        var req=new PlanRequest();
        req.setActivityId(id);
        req.setContent("讲座安排");
        var draft=plans.create(req);
        plans.submit(draft.getId(),1L,List.of(2L));
        db.update("UPDATE sys_user SET status=0 WHERE id=2");
        var newer=plans.revise(draft.getId());
        plans.submit(newer.getId(),1L,List.of(7L));
        assertThat(plans.getEntity(draft.getId()).getStatus()).isEqualTo(ActivityPlan.PlanStatus.WITHDRAWN);
        assertThat(plans.getEntity(newer.getId()).getStatus()).isEqualTo(ActivityPlan.PlanStatus.PENDING);
    }

    @Test
    void simpleMeetingAndConcurrentArchive() throws Exception {
        var id=create(false,false,false);
        activities.changeStatus(id,ActivityStatus.EXECUTING);
        var task=tasks.create(task(id),1L);
        tasks.updateProgress(task.getId(),100);
        activities.changeStatus(id,ActivityStatus.FINISHED);
        var ready=new CountDownLatch(1);
        try (var pool=Executors.newFixedThreadPool(2)) {
            Future<Boolean> archive=pool.submit(() -> race(ready,() -> activities.changeStatus(id,ActivityStatus.ARCHIVED)));
            Future<Boolean> add=pool.submit(() -> race(ready,() -> tasks.create(task(id),1L)));
            ready.countDown();
            if (add.get()) {
                assertThat(archive.get()).isFalse();
                tasks.listByActivity(id).forEach(t -> tasks.updateProgress(t.getId(),100));
                activities.changeStatus(id,ActivityStatus.ARCHIVED);
            } else assertThat(archive.get()).isTrue();
        }
        assertThat(value("SELECT count(*) FROM activity_event WHERE activity_id=? AND action='ARCHIVE'",id)).isOne();
    }

    private boolean race(CountDownLatch gate,Runnable work) throws InterruptedException {
        login();
        try {
            gate.await();
            work.run();
            return true;
        } catch (BizException expected) {
            assertThat(expected.getCode()).isIn(409,2007);
            return false;
        } finally { logout(); }
    }

    @Test
    void rosterConflictRollsBackEntireChange() {
        var id=create(false,false,false);
        var t=tasks.create(task(id),1L);
        var token=signins.generateToken(id).getToken();
        var old=BusinessTime.today().plusDays(10);
        var next=old.plusDays(1);
        String insert="INSERT INTO schedule(org_id,activity_id,schedule_type,status,schedule_date,start_time,end_time) VALUES(1,?,'ACTIVITY','PUBLISHED',?,'09:00','10:00') RETURNING id";
        var shift=value(insert,id,old);
        var other=value(insert,create(false,false,false),next);
        for (var sid:List.of(shift,other))
            db.update("INSERT INTO schedule_person(org_id,schedule_id,user_id,person_name) VALUES(1,?,8,'回归')",sid);
        var p=changes.preview(id,new Change("RESCHEDULE",next,null,null,null,null,null));
        var change=new Change("RESCHEDULE",next,null,"场地调整",UUID.randomUUID().toString(),p.fingerprint(),
                Map.of("shift:"+shift,true,"task:"+t.getId(),true));
        assertThatThrownBy(() -> changes.change(id,change)).isInstanceOf(BizException.class).hasMessageContaining("时段");
        assertThat(db.queryForObject("SELECT schedule_date FROM schedule WHERE id=?",LocalDate.class,shift)).isEqualTo(old);
        assertThat(activities.getEntity(id).getCheckinToken()).isEqualTo(token);
        assertThat(tasks.getEntity(t.getId()).getEndDate()).isEqualTo(t.getEndDate());
        assertThat(value("SELECT count(*) FROM activity_event WHERE activity_id=?",id)).isZero();
        db.update("UPDATE schedule SET status='CANCELLED' WHERE id=?",other);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void disabledOwnerAppearsInManagementQueue() {
        var id=create(false,false,true);
        activities.changeStatus(id,ActivityStatus.EXECUTING);
        activities.changeStatus(id,ActivityStatus.FINISHED);
        var source=value("INSERT INTO article(org_id,activity_id,author_id,title,content,status) VALUES(1,?,8,'讲座','正文','DRAFT') RETURNING id",id);
        var item=value("SELECT id FROM activity_closure_item WHERE activity_id=?",id);
        var due=BusinessTime.now().plusDays(3);
        closure.decide(id,item,new ActivityClosureService.Decision(source,8L,due,"延后发布"));
        activities.changeStatus(id,ActivityStatus.ARCHIVED);
        db.update("UPDATE sys_user SET status=0 WHERE id=8");
        var ctx=ToolContext.current(null,null);
        assertThat(pending.summary(ctx).items()).anyMatch(i -> i.key().equals("DEFERRED:"+item));
        closure.decide(id,item,new ActivityClosureService.Decision(source,1L,due,"接管"));
        assertThat(pending.summary(ctx).items()).noneMatch(i -> i.key().equals("DEFERRED:"+item));
        assertThat(value("SELECT author_id FROM article WHERE id=?",source)).isOne();
    }

    @Test
    void archiveSerializesPublicationAndRejectsStaleReschedule() throws Exception {
        var id=create(false,false,true);
        activities.changeStatus(id,ActivityStatus.EXECUTING);
        var date=BusinessTime.today().plusDays(14);
        var preview=changes.preview(id,new Change("RESCHEDULE",date,null,null,null,null,null));
        var source=value("INSERT INTO article(org_id,activity_id,author_id,title,content,status) VALUES(1,?,1,'讲座','正文','APPROVED') RETURNING id",id);
        activities.changeStatus(id,ActivityStatus.FINISHED);
        var item=value("SELECT id FROM activity_closure_item WHERE activity_id=?",id);
        closure.decide(id,item,new ActivityClosureService.Decision(source,1L,BusinessTime.now().plusDays(3),"延后发布"));
        var req=new PublishRequest();
        req.setWxUrl("https://example.org/test");
        var gate=new CountDownLatch(1);
        try (var pool=Executors.newFixedThreadPool(3)) {
            var archive=pool.submit(() -> race(gate,() -> activities.changeStatus(id,ActivityStatus.ARCHIVED)));
            var publish=pool.submit(() -> race(gate,() -> articles.publish(source,req,1L,false)));
            var move=pool.submit(() -> race(gate,() -> changes.change(id,new Change("RESCHEDULE",date,null,"改期",
                    UUID.randomUUID().toString(),preview.fingerprint(),Map.of()))));
            gate.countDown();
            assertThat(archive.get()).isTrue();
            assertThat(publish.get()).isTrue();
            assertThat(move.get()).isFalse();
        }
        assertThat(value("SELECT count(*) FROM activity_closure_item WHERE id=? AND status='DONE'",item)).isOne();
        assertThat(activities.getEntity(id).getStatus()).isEqualTo(ActivityStatus.ARCHIVED);
    }

    @Test
    void rescheduleAndCancelOnce() {
        var id=create(false,false,false);
        activities.changeStatus(id,ActivityStatus.EXECUTING);
        rejected(() -> activities.delete(id));
        var t=tasks.create(task(id),1L);
        signins.generateToken(id);
        var day=BusinessTime.today().plusDays(12);
        var preview=changes.preview(id,new Change("RESCHEDULE",day,null,null,null,null,null));
        var change=new Change("RESCHEDULE",day,null,"调整讲座",UUID.randomUUID().toString(),preview.fingerprint(),Map.of("task:"+t.getId(),true));
        changes.change(id,change);
        changes.change(id,change);
        assertThat(tasks.getEntity(t.getId()).getEndDate()).isEqualTo(t.getEndDate().plusDays(2));
        assertThat(activities.getEntity(id).getCheckinToken()).isNull();
        var p=changes.preview(id,new Change("CANCEL",null,null,null,null,null,null));
        var cancel=new Change("CANCEL",null,null,"停办",UUID.randomUUID().toString(),p.fingerprint(),Map.of());
        long event=value("INSERT INTO volunteer_activity(org_id,activity_id,max_minutes) VALUES(1,?,100) RETURNING id",id);
        long record=value("""
                INSERT INTO volunteer_record(org_id,volunteer_activity_id,member_id,student_no)
                VALUES(1,?,1,'test') RETURNING id
                """,event);
        changes.change(id,cancel);
        changes.change(id,cancel);
        assertThat(db.queryForObject("SELECT status FROM volunteer_record WHERE id=?",String.class,record)).isEqualTo("CANCELLED");
        assertThat(tasks.getEntity(t.getId()).getTerminatedAt()).isNotNull();
        assertThat(value("SELECT count(*) FROM activity_event WHERE activity_id=? AND dispatch_ref IS NOT NULL",id)).isEqualTo(2);
        assertThat(value("SELECT count(*) FROM notification WHERE entity_type='ACTIVITY' AND entity_id=? AND type='SYSTEM'",id)).isEqualTo(2);
        rejected(() -> activities.changeStatus(id,ActivityStatus.FINISHED));
        rejected(() -> signins.generateToken(id));
        rejected(() -> tasks.create(task(id),1L));
    }
}

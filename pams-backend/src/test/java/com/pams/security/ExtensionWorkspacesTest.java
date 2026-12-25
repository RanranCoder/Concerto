package com.pams.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ExtensionWorkspacesTest {
    @org.springframework.test.context.DynamicPropertySource
    static void database(org.springframework.test.context.DynamicPropertyRegistry registry) {
        com.pams.support.PostgresqlAcceptanceDatabase.registerIfRequested(registry);
    }

    private static final java.util.concurrent.atomic.AtomicInteger registrationSources = new java.util.concurrent.atomic.AtomicInteger();
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    private final ObjectMapper json = new ObjectMapper();

    record Org(long id, long branch, long member, String student, String token) {}
    @Test
    void followupNeedsEvidenceAndKeepsSensitiveFieldsOutOfPending() throws Exception {
        var org=register(List.of("party"));
        long party=call(org,"POST","/api/party/members",Map.of("name","陈禾","studentNo",org.student,"politicalStatus","入党申请人"),200).asLong();
        long letter=call(org,"POST","/api/party/investigations",Map.of("memberId",party,"fatherName","敏感样例"),200).asLong();
        var url="/api/party/followups/investigation/"+letter;
        var open=Map.of("status","OPEN","dueAt","2099-01-01T00:00:00");
        call(org,"POST",url,open,200);
        call(org,"POST",url,open,409);
        db.update("UPDATE party_followup SET due_at='2020-01-01' WHERE org_id=?",org.id);
        assertThat(call(org,"GET","/api/notifications/pending",null,200).toString())
                .contains("PARTY_FOLLOWUP","\"overdue\":true").doesNotContain("敏感样例");
        call(org,"POST",url,Map.of("status","RECEIVED"),400);
        call(org,"POST",url,Map.of("status","STOPPED"),400);
        call(org,"POST",url,Map.of("status","STOPPED","reason","撤销申请"),200);
        assertThat(call(org,"GET","/api/notifications/pending",null,200).toString()).doesNotContain("PARTY_FOLLOWUP");
        var transfer=call(org,"POST","/api/party/transfers",Map.of("memberId",party),200).asLong();
        var path="/api/party/followups/transfer/"+transfer;
        call(org,"POST",path,open,200);
        db.update("INSERT INTO file_record(org_id,filename,stored_name,path,uploader_id,biz_type) SELECT org_id,'回执','proof','proof',id,'PARTY_ENTRY_RECEIPT' FROM sys_user WHERE org_id=?",org.id);
        long file=db.queryForObject("SELECT id FROM file_record WHERE org_id=?",Long.class,org.id);
        call(org,"POST",path,Map.of("status","RECEIVED","receiptFileId",file),200);
        assertThat(call(org,"GET",path,null,200).get(0).path("receipt_file_id").asLong()).isEqualTo(file);
        call(org,"POST",path,Map.of("status","STOPPED","reason","重复操作"),409);
    }

    @Test
    void contributionTotalsAndExternalReplayAreIsolated() throws Exception {
        var org=register(List.of("volunteer"));
        var other=register(List.of("volunteer"));
        call(org,"POST","/api/volunteer/activities",Map.of("name","核对","date","2026-11-12","maxMinutes",180),200);
        long activity=first(org,"/api/volunteer/activities").path("activityId").asLong();
        long uid=db.queryForObject("SELECT owner_user_id FROM organization WHERE id=?",Long.class,org.id);
        String batch=UUID.randomUUID().toString();
        db.update("""
            INSERT INTO credit_batch(id,org_id,activity_id,actor_id,operation_id,baseline,status,added,skipped,review_count)
            VALUES(?,?,?,?,?,'test','SUCCESS',3,0,0)
            """,batch,org.id,activity,uid,batch);
        for(int i=0;i<2;i++) db.update("""
            INSERT INTO signin(org_id,activity_id,person_id,name,sign_time) VALUES(?,?,?,'同名',CURRENT_TIMESTAMP)
            """,org.id,activity,uid);
        for(int i=0;i<3;i++) db.update("""
            INSERT INTO credit_record(org_id,activity_id,user_id,person_name,project,credit,batch_id)
            VALUES(?,?,?,'同名','核对',2,?)
            """,org.id,activity,uid,batch);
        String path="/api/activities/"+activity+"/contribution-summary";
        var person=call(org,"GET",path,null,200).path("people").get(0);
        assertThat(person.path("signins").asInt()).isEqualTo(2);
        assertThat(person.path("credits").asInt()).isEqualTo(6);
        call(other,"GET",path,null,404);
        db.update("""
            INSERT INTO sys_user(org_id,username,real_name,password,role_id,dept_id,status,deleted)
            SELECT u.org_id,?,'普通成员',u.password,r.id,?,1,0 FROM sys_user u
            JOIN sys_role r ON r.org_id=u.org_id AND r.code='STAFF' WHERE u.id=?
            ""","staff"+org.student,org.branch,uid);
        // STAFF includes quality:view by default. Exercise a restricted role in this isolated organization.
        db.update("""
            DELETE FROM role_grant WHERE org_id=? AND role_id=(SELECT id FROM sys_role WHERE org_id=? AND code='STAFF')
            AND permission_id IN (SELECT id FROM permission WHERE code IN ('quality:view','score:manage'))
            """,org.id,org.id);
        var token=call(null,"POST","/api/auth/login",Map.of("username","staff"+org.student,"password","test-password"),200).path("token").asText();
        var staff=new Org(org.id,org.branch,org.member,org.student,token);
        assertThat(call(staff,"GET",path,null,200).toString()).doesNotContain("credits","teams");
        var ids=db.queryForList("SELECT id FROM credit_record WHERE batch_id=? ORDER BY id",Long.class,batch);
        var input=Map.of("batch",batch,"source","试点","rows",List.of(
                Map.of("id",ids.getFirst(),"userId",uid,"externalRef","A","result","SUCCESS"),
                Map.of("id",ids.get(1),"userId",uid,"externalRef","A","result","SUCCESS"),
                Map.of("id",ids.getLast(),"userId",-1,"externalRef","B","result","SUCCESS")));
        var url="/api/external-receipts/";
        call(other,"POST",url+"preview",input,404);
        call(staff,"POST",url+"confirm",input,403);
        assertThat(call(org,"POST",url+"preview",input,200).path("failed").asInt()).isEqualTo(2);
        JsonNode receipt;
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first=pool.submit(()->call(org,"POST",url+"confirm",input,200));
            var second=pool.submit(()->call(org,"POST",url+"confirm",input,200));
            receipt=first.get(15,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(second.get(15,java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(receipt);
        }
        assertThat(receipt.path("succeeded").asInt()).isEqualTo(1);
        assertThat(receipt.path("failed").asInt()).isEqualTo(2);
        assertThat(call(org,"POST",url+"confirm",input,200)).isEqualTo(receipt);
        assertThat(db.queryForObject("SELECT count(*) FROM external_receipt_item WHERE org_id=?",Integer.class,org.id)).isEqualTo(3);
    }

    @Test
    void youthRecordsFollowThePackAndHandoffDoesNotChangePartyStatus() throws Exception {
        Org org = register(List.of("party"));
        call(org, "GET", "/api/youth/overview", null, 403);
        assertThat(call(org, "GET", "/api/agent/tools", null, 200).toString()).doesNotContain("queryYouthWorkSummary");
        toggle(org, "youth", true);
        assertThat(call(org, "GET", "/api/agent/tools", null, 200).toString()).contains("queryYouthWorkSummary");
        call(org, "POST", "/api/youth/members", Map.of("memberId", org.member, "branchId", org.branch, "duty", "团支书"), 200);
        long youth = first(org, "/api/youth/members").path("id").asLong();
        assertThat(call(org, "GET", "/api/youth/members/" + youth + "/history", null, 200)).hasSize(1);
        call(org, "POST", "/api/youth/life", Map.of("branchId", org.branch, "kind", "THEME_DAY", "name", "支部学习",
                "date", "2026-11-12", "agenda", "交流学习", "minutes", "会议纪要"), 200);
        var life = first(org, "/api/youth/life");
        call(org, "PUT", "/api/youth/life/" + life.path("id").asLong() + "/archive", Map.of("version", 0), 200);
        assertThat(first(org, "/api/youth/life").path("archivedAt").asText()).isNotBlank();

        for (String kind : List.of("EVALUATION", "RECOMMENDATION")) {
            call(org, "POST", "/api/youth/cases", Map.of("youthMemberId", youth, "kind", kind, "year", 2026,
                    "submission", "支部已核对材料", "criteria", "依据本年度支部评议安排"), 200);
        }
        String evaluations = "/api/youth/cases?kind=EVALUATION";
        assertThat(first(org, evaluations).path("criteria").asText()).isEqualTo("依据本年度支部评议安排");
        long evaluation = first(org, evaluations).path("id").asLong();
        call(org, "PUT", "/api/youth/cases/" + evaluation + "/review", Map.of("version", 0, "approved", true, "decision", "确认结果"), 200);
        call(org, "PUT", "/api/youth/cases/" + evaluation + "/archive", Map.of("version", 1), 200);
        assertThat(first(org, evaluations).path("status").asText()).isEqualTo("ARCHIVED");

        String recommendations = "/api/youth/cases?kind=RECOMMENDATION";
        long recommendation = first(org, recommendations).path("id").asLong();
        String url = "/api/youth/cases/" + recommendation;
        call(org, "PUT", url + "/review", Map.of("version", 0, "approved", false, "decision", "补充评议意见"), 200);
        call(org, "POST", "/api/youth/cases", Map.of("youthMemberId", youth, "kind", "RECOMMENDATION", "year", 2026,
                "submission", "已补充评议意见", "version", 1), 200);
        call(org, "PUT", url + "/review", Map.of("version", 2, "approved", true, "decision", "同意推荐"), 200);
        toggle(org, "party", false);
        assertThat(call(org, "GET", url + "/export", null, 200).path("submission").asText()).isEqualTo("已补充评议意见");
        call(org, "GET", url + "/party-matches", null, 403);
        call(org, "PUT", url + "/processing", Map.of("version",3,"result","EXTERNAL","reason","缺回执"),400);
        call(org, "PUT", url + "/processing", Map.of("version",3,"result","VERIFY","reason","缺档"),200);
        call(org, "PUT", url + "/receive", Map.of("version",4,"partyMemberId",1),403);
        toggle(org, "party", true);
        long party = call(org, "POST", "/api/party/members", Map.of("name", "陈禾", "studentNo", org.student, "politicalStatus", "入党申请人"), 200).asLong();
        assertThat(call(org, "GET", url + "/party-matches", null, 200).get(0).path("id").asLong()).isEqualTo(party);
        call(org, "PUT", url + "/receive", Map.of("version", 4, "partyMemberId", party), 200);
        call(org, "PUT", url + "/receive", Map.of("version", 5, "partyMemberId", party), 404);
        assertThat(call(org, "GET", "/api/youth/party-receipts/" + party, null, 200)).hasSize(1);
        assertThat(call(org, "GET", url + "/history", null, 200)).hasSize(6);
        assertThat(call(org, "GET", "/api/party/members/" + party, null, 200).path("politicalStatus").asText()).isEqualTo("入党申请人");
        toggle(org, "youth", false);
        call(org, "GET", recommendations, null, 403);
        assertThat(call(org, "GET", "/api/agent/tools", null, 200).toString()).doesNotContain("queryYouthWorkSummary");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM youth_case WHERE org_id=?", Integer.class, org.id)).isEqualTo(2);
        toggle(org, "youth", true);
        assertThat(first(org, recommendations).path("status").asText()).isEqualTo("RECEIVED");
    }

    @Test
    void volunteerRecordsRequireMatchingAttendanceAndRetainApprovedHours() throws Exception {
        Org org = register(List.of("volunteer"));
        Org other = register(List.of("volunteer"));
        call(org, "POST", "/api/volunteer/activities", Map.of("name", "校园志愿服务", "date", "2026-11-12", "maxMinutes", 180), 200);
        var event = first(org, "/api/volunteer/activities");
        long activityId = event.path("activityId").asLong();
        String path = "/api/volunteer/activities/" + event.path("id").asLong();
        call(other, "GET", path, null, 404);
        call(org, "POST", path + "/registrations", Map.of("memberId", other.member), 404);
        call(org, "POST", path + "/registrations", Map.of("memberId", org.member), 200);
        call(org, "POST", path + "/registrations", Map.of("memberId", org.member), 409);
        long record = call(org, "GET", path, null, 200).path("records").path("records").get(0).path("id").asLong();
        String recordPath = "/api/volunteer/records/" + record;
        call(org, "PUT", recordPath + "/submit", Map.of("version", 0, "minutes", 120), 400);
        db.update("INSERT INTO signin(org_id,activity_id,name,student_no,sign_type,sign_time,scan_verification) VALUES(?,?,?,?,?,?,'SELF_REPORTED')",
                org.id, activityId, "陈禾", org.student, "SCAN", Timestamp.valueOf(LocalDateTime.of(2026, 11, 12, 8, 59)));
        call(org, "PUT", recordPath + "/submit", Map.of("version", 0, "minutes", 120), 400);
        db.update("UPDATE sys_user SET student_no=? WHERE org_id=?",org.student,org.id);
        db.update("INSERT INTO signin(org_id,activity_id,name,student_no,sign_type,sign_time,person_id) VALUES(?,?,?,?,?,?,(SELECT id FROM sys_user WHERE org_id=?))",
                org.id, activityId, "陈禾", org.student, "MANUAL", Timestamp.valueOf(LocalDateTime.of(2026, 11, 12, 9, 0)),org.id);
        call(org, "PUT", recordPath + "/submit", Map.of("version", 0, "minutes", 181), 400);
        call(org, "PUT", recordPath + "/submit", Map.of("version", 0, "minutes", 120), 200);
        assertThat(call(org, "GET", path + "/export", null, 200)).isEmpty();
        db.update("DELETE FROM signin WHERE org_id=? AND activity_id=?", org.id, activityId);
        call(org, "PUT", recordPath + "/review", Map.of("version", 1, "approved", true), 409);
        call(org, "PUT", recordPath + "/review", Map.of("version", 1, "approved", false, "decision", "签到需重新核对"), 200);
        db.update("UPDATE sys_user SET student_no=? WHERE org_id=?",org.student,org.id);
        db.update("INSERT INTO signin(org_id,activity_id,name,student_no,sign_type,sign_time,person_id) VALUES(?,?,?,?,?,?,(SELECT id FROM sys_user WHERE org_id=?))",
                org.id, activityId, "陈禾", org.student, "MANUAL", Timestamp.valueOf(LocalDateTime.of(2026, 11, 12, 9, 0)),org.id);
        call(org, "PUT", recordPath + "/submit", Map.of("version", 2, "minutes", 120), 200);
        call(org, "PUT", recordPath + "/review", Map.of("version", 0, "approved", true), 409);
        call(org, "PUT", recordPath + "/review", Map.of("version", 3, "approved", true), 200);
        toggle(org, "volunteer", false);
        call(org, "GET", path + "/export", null, 403);
        call(org, "PUT", recordPath + "/review", Map.of("version", 2, "approved", true), 403);
        toggle(org, "volunteer", true);
        assertThat(call(org, "GET", path + "/export", null, 200).get(0).path("serviceMinutes").asInt()).isEqualTo(120);
        assertThat(first(org, "/api/volunteer/activities").path("approvedMinutes").asInt()).isEqualTo(120);
    }

    @Test void externalReceiptRequiresOwnedEvidenceAndClosesOnlyYouthWork() throws Exception {
        var org=register(List.of("youth","party"));
        db.update("INSERT INTO youth_member(org_id,member_id,branch_id) VALUES(?,?,?)",org.id,org.member,org.branch);
        long youth=db.queryForObject("SELECT id FROM youth_member WHERE org_id=?",Long.class,org.id);
        call(org,"POST","/api/youth/cases",Map.of("kind","RECOMMENDATION","year",2026,
                "youthMemberId",youth,"submission","材料"),200);
        long id=first(org,"/api/youth/cases?kind=RECOMMENDATION").path("id").asLong();
        String url="/api/youth/cases/"+id;
        call(org,"PUT",url+"/review",Map.of("version",0,"approved",true,"decision","通过"),200);
        assertThat(call(org,"GET","/api/notifications/pending",null,200).toString()).contains("YOUTH:"+id);
        db.update("INSERT INTO file_record(org_id,filename,stored_name,path,uploader_id) SELECT org_id,'凭据','file','file',id FROM sys_user WHERE org_id=?",org.id);
        long file=db.queryForObject("SELECT id FROM file_record WHERE org_id=?",Long.class,org.id);
        call(org,"PUT",url+"/processing",Map.of("version",1,"reason","外部回执","result","EXTERNAL","fileId",file),200);
        assertThat(call(org,"GET","/api/notifications/pending",null,200).toString()).doesNotContain("YOUTH:"+id);
        assertThat(db.queryForObject("SELECT receipt_file_id FROM youth_case WHERE id=? AND party_member_id IS NULL",Long.class,id)).isEqualTo(file);
        call(org,"PUT",url+"/processing",Map.of("version",2,"reason","重复","result","RETURN"),409);
    }

    @Test void turnoverKeepsHistoryAndRechecksEachDecision() throws Exception {
        var org=register(List.of("youth"));
        var foreign=register(List.of("youth"));
        long session=db.queryForObject("SELECT id FROM member_session WHERE org_id=?",Long.class,org.id);
        db.update("INSERT INTO member_session(org_id,name,is_current) VALUES(?,'下一届',0)",org.id);
        for(String name:List.of("out","next")) {
            db.update("""
                INSERT INTO sys_user(org_id,username,real_name,password,role_id,dept_id,status,deleted)
                SELECT u.org_id,?,?,u.password,r.id,?,1,0 FROM sys_user u
                JOIN sys_role r ON r.org_id=u.org_id AND r.code='ORG_LEADER'
                JOIN organization o ON o.id=u.org_id AND o.owner_user_id=u.id WHERE o.id=?
                """,name+org.student,name,org.branch,org.id);
        }
        long from=db.queryForObject("SELECT id FROM sys_user WHERE username=?",Long.class,"out"+org.student);
        long to=db.queryForObject("SELECT id FROM sys_user WHERE username=?",Long.class,"next"+org.student);
        String token=call(null,"POST","/api/auth/login",Map.of("username","next"+org.student,"password","test-password"),200).path("token").asText();
        var recipient=new Org(org.id,org.branch,org.member,org.student,token);
        String old=call(null,"POST","/api/auth/login",Map.of("username","out"+org.student,"password","test-password"),200).path("token").asText();
        var outgoing=new Org(org.id,org.branch,org.member,org.student,old);
        db.update("INSERT INTO activity(org_id,name,status,created_by,deleted) VALUES(?,'换届演练','EXECUTING',?,0)",org.id,from);
        long activity=db.queryForObject("SELECT id FROM activity WHERE org_id=? AND name='换届演练'",Long.class,org.id);
        for(String name:List.of("A","B","历史")) {
            db.update("""
                INSERT INTO task(org_id,activity_id,name,dept_id,assignee_user_id,progress,status,deleted,revision)
                VALUES(?,?,?,?,?,?,?,0,0)
                """,org.id,activity,name,org.branch,from,name.equals("历史")?100:0,name.equals("历史")?"DONE":"TODO");
        }
        String change="/api/users/status-changes",pending="/api/notifications/pending";
        assertThat(call(org,"POST",change,Map.of("userIds",List.of(from),"status",0,"emergency",false),200).toString()).contains("FAILED");
        assertThat(call(org,"POST",change,Map.of("userIds",List.of(from),"status",0,"emergency",true),200).toString()).contains("UPDATED");
        call(outgoing,"GET",pending,null,401);
        assertThat(call(org,"GET",pending,null,200).path("counts").path("ORPHAN").asInt()).isEqualTo(2);
        assertThat(call(foreign,"GET",pending,null,200).toString()).doesNotContain("ORPHAN:TASK");
        var request=new java.util.HashMap<String,Object>(Map.of("fromUserId",from,"toUserId",to,"sessionId",session));
        var preview=call(org,"POST","/api/handovers/preview",request,200);
        assertThat(preview.path("items")).hasSize(2);
        request.put("baseline",preview.path("baseline").asText());
        request.put("operationId",UUID.randomUUID().toString());
        long batch=call(org,"POST","/api/handovers",request,200).asLong();
        var items=call(recipient,"GET","/api/handovers",null,200);
        assertThat(items).hasSize(2);
        String path="/api/handovers/"+batch+"/items/";
        var accept=Map.of("accept",true,"reason","核对完成");
        call(recipient,"POST",path+items.get(0).path("id").asLong()+"/decisions",accept,200);
        db.update("UPDATE sys_user SET role_id=(SELECT id FROM sys_role WHERE org_id=? AND code='STAFF') WHERE id=?",org.id,to);
        String remaining=path+items.get(1).path("id").asLong()+"/decisions";
        call(recipient,"POST",remaining,accept,403);
        assertThat(call(recipient,"GET",pending,null,200).toString()).doesNotContain("HANDOVER:");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM task WHERE org_id=? AND assignee_user_id=?",Long.class,org.id,to)).isOne();
        db.update("UPDATE sys_user SET role_id=(SELECT id FROM sys_role WHERE org_id=? AND code='ORG_LEADER') WHERE id=?",org.id,to);
        call(recipient,"POST",remaining,accept,200);
        assertThat(call(org,"GET",pending,null,200).toString()).doesNotContain("ORPHAN:TASK");
        assertThat(db.queryForObject("SELECT status FROM handover_batch WHERE id=?",String.class,batch)).isEqualTo("CLOSED");
        assertThat(db.queryForObject("SELECT assignee_user_id FROM task WHERE org_id=? AND name='历史'",Long.class,org.id)).isEqualTo(from);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM org_role_delegation WHERE user_id=?",Long.class,to)).isZero();
    }

    private Org register(List<String> packs) throws Exception {
        String code = UUID.randomUUID().toString().substring(0, 8);
        String name = "pack_" + code;
        var payload = Map.of("org", Map.of("name", "验收组织-" + code), "admin", Map.of("username", name, "password", "test-password"),
                "units", List.of(Map.of("name", "第一支部")), "enabledPacks", packs);
        long org = call(null, "POST", "/api/orgs/register", payload, 200).path("orgId").asLong();
        String token = call(null, "POST", "/api/auth/login", Map.of("username", name, "password", "test-password"), 200).path("token").asText();
        long branch = db.queryForObject("SELECT id FROM sys_department WHERE org_id=?", Long.class, org);
        db.update("INSERT INTO member_session(org_id,name,is_current) VALUES(?,?,1)", org, "届别-" + code);
        long session = db.queryForObject("SELECT id FROM member_session WHERE org_id=?", Long.class, org);
        db.update("INSERT INTO member(org_id,session_id,dept_id,name,student_no,position,status,deleted) VALUES(?,?,?,?,?,'STAFF','ACTIVE',0)",
                org, session, branch, "陈禾", code);
        long member = db.queryForObject("SELECT id FROM member WHERE org_id=?", Long.class, org);
        return new Org(org, branch, member, code, token);
    }

    private void toggle(Org org, String pack, boolean enabled) throws Exception {
        call(org, "PUT", "/api/orgs/current/packs/" + pack, Map.of("enabled", enabled), 200);
    }

    private JsonNode first(Org org, String path) throws Exception { return call(org, "GET", path, null, 200).path("records").get(0); }

    private JsonNode call(Org org, String method, String path, Object body, int expected) throws Exception {
        var request = switch (method) { case "PUT" -> put(path); case "POST" -> post(path); default -> get(path); };
        if (org != null) request.header("Authorization", "Bearer " + org.token);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (path.equals("/api/orgs/register")) request.with(mock -> {
            mock.setRemoteAddr("192.0.2." + registrationSources.incrementAndGet());
            return mock;
        });
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString()).path("data");
    }
}

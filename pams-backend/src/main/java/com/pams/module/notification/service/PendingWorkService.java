package com.pams.module.notification.service;

import com.pams.common.BizException;
import com.pams.module.activity.service.HandoverService;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.permission.service.TenantAuthorizationService;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One current-state query contract for dashboard, inbox and agent. Never derives work from unread messages. */
@Service
@Transactional(readOnly=true)
public class PendingWorkService {
  public static final ZoneId ZONE=com.pams.common.BusinessTime.ZONE;
  public record Item(String key,String type,String entityType,long entityId,Long activityId,String title,
                     String action,LocalDateTime dueAt,boolean overdue,Integer progress,String assignee,
                     String queue,Long ownerId,String link) {
    Item(String key,String type,String entity,long id,Long activity,String title,String action,
         LocalDateTime due,boolean overdue,Integer progress,String assignee) {
      this(key,type,entity,id,activity,title,action,due,overdue,progress,assignee,"MINE",null,null);
    }
    Item assigned(long uid) {
      boolean shared=type.equals("ARTICLE_REVIEW") || action.equals("验收交付");
      String category=key.startsWith("DEFERRED:")?"UNASSIGNED":shared?"AVAILABLE":queue;
      return new Item(key,type,entityType,entityId,activityId,title,action,dueAt,overdue,progress,assignee,
          category,"MINE".equals(category)?uid:null,link);
    }
  }
  public record Summary(int total,long overdue,Map<String,Long> counts,List<Item> items) {}
  private final JdbcTemplate db;
  private final TenantAuthorizationService auth;
  public PendingWorkService(JdbcTemplate db,TenantAuthorizationService auth){this.db=db;this.auth=auth;}
  public Summary summary(ToolContext ctx){return summary(ctx,LocalDateTime.now(ZONE));}
  public Summary summary(ToolContext ctx,LocalDateTime now) {
    if(ctx==null || ctx.getUserId()==null)return new Summary(0,0,Map.of(),List.of());
    long org=NotificationPipeline.org(),uid=ctx.getUserId();
    if(!auth.valid(uid) || ((Number)auth.identity(uid).get("org_id")).longValue()!=org
        || !Objects.equals(ctx.getLoginUser().getOrgId(),org))throw new BizException(403,"当前身份无权查询该组织待办");
    var live=auth.business(uid);
    java.util.function.Predicate<String> can=p->ctx.hasPermission(p) && live.contains(p);
    List<Item> items=new ArrayList<>();
    if(can.test("activity:view") && can.test("activity:transition")) items.addAll(db.query("""
      SELECT e.id,e.activity_id,e.source_type,e.status,a.name,e.owner_id FROM activity_exception e
      JOIN activity a ON a.id=e.activity_id AND a.org_id=e.org_id
      WHERE e.org_id=? AND a.deleted=0 AND a.status='ARCHIVED' AND e.status IN ('OPEN','TRANSFERRED')
        AND (e.owner_id=? OR (e.owner_id IS NULL AND e.status='OPEN'))
      """,(r,n)->new Item("EXCEPTION:"+r.getLong("id"),"ARCHIVE_REVIEW","ACTIVITY",r.getLong("activity_id"),
          r.getLong("activity_id"),r.getString("name"),"SHIFT".equals(r.getString("source_type"))?"核实归档班次":"跟进归档任务",
          null,false,null,null,r.getObject("owner_id")==null?"UNASSIGNED":"MINE",null,null),org,uid));
    if(can.test("activity:view") && can.test("activity:transition") && can.test("article:manage")) {
      var deferred=db.queryForList("""
          SELECT c.id,c.activity_id,c.owner_id,c.due_at,a.name FROM activity_closure_item c
          JOIN activity a ON a.org_id=c.org_id AND a.id=c.activity_id
          WHERE c.org_id=? AND c.status='DEFERRED' AND c.kind='ARTICLE' AND a.deleted=0 AND a.cancelled_at IS NULL
          """,org);
      Map<Long,Boolean> eligible=new HashMap<>();
      for(var row:deferred) {
        Long owner=(Long)row.get("owner_id");
        if(eligible.computeIfAbsent(owner,id -> com.pams.module.activity.service.ActivityClosureService.capable(auth,org,id))) continue;
        var due=((java.sql.Timestamp)row.get("due_at")).toLocalDateTime();
        var activity=(Long)row.get("activity_id");
        items.add(new Item("DEFERRED:"+row.get("id"),"ARCHIVE_REVIEW","ACTIVITY",activity,activity,
            (String)row.get("name"),"移交延期报道",due,due.isBefore(now),null,null));
      }
    }
    if(can.test("task:view")) items.addAll(db.query("SELECT t.* FROM task t JOIN activity a ON a.id=t.activity_id AND a.org_id=t.org_id "
      +"WHERE t.org_id=? AND t.terminated_at IS NULL AND ((t.assignee_user_id=? AND coalesce(t.acceptance_state,'')<>'PENDING') OR (t.assignee_user_id<>? AND t.acceptance_state='PENDING' AND ?=1)) AND t.deleted=0 AND a.deleted=0 AND a.cancelled_at IS NULL AND a.status<>'ARCHIVED' "
      +"AND t.status<>'DONE' AND COALESCE(t.progress,0)<100",(r,n)->{
        LocalDate date=r.getObject("end_date",LocalDate.class);
        return new Item("TASK:"+r.getLong("id"),"TASK","TASK",r.getLong("id"),r.getLong("activity_id"),r.getString("name"),"PENDING".equals(r.getString("acceptance_state"))?"验收交付":"RETURNED".equals(r.getString("acceptance_state"))?"修改后重新交付":"处理任务",
          date==null?null:date.atTime(23,59,59),date!=null && date.isBefore(now.toLocalDate()),r.getObject("progress",Integer.class),r.getString("assignee"));
      },org,uid,uid,can.test("task:manage")?1:0));
    if(can.test("activity:view") && can.test("plan:view") && can.test("plan:review"))items.addAll(db.query(
      "SELECT p.id,p.activity_id,COALESCE(p.name_override,a.name) AS title FROM activity_plan p JOIN activity_plan_review r ON r.plan_id=p.id "
      +"JOIN activity a ON a.id=p.activity_id AND a.org_id=p.org_id WHERE p.org_id=? AND a.deleted=0 AND a.cancelled_at IS NULL AND a.status<>'ARCHIVED' "
      +"AND p.status='PENDING' AND r.reviewer_id=? AND r.approved IS NULL "
      +"AND NOT EXISTS(SELECT 1 FROM activity_plan newer WHERE newer.org_id=p.org_id AND newer.activity_id=p.activity_id AND newer.version>p.version)",
      (r,n)->new Item("PLAN:"+r.getLong("id"),"PLAN_REVIEW","PLAN",r.getLong("id"),r.getLong("activity_id"),r.getString("title"),"审核策划书",null,false,null,null),org,uid));
    if(can.test("content:view")) {
      if(can.test("article:edit") || can.test("article:submit"))articleItems(items,org,uid,"a.author_id=? AND a.status IN ('DRAFT','REJECTED')","ARTICLE_WRITE",can.test("article:edit")?"撰写推文":"提交推文审核",now);
      if(can.test("article:review"))articleItems(items,org,uid,"a.author_id<>? AND a.status='PENDING'","ARTICLE_REVIEW","审核推文",now);
      if(can.test("article:publish"))articleItems(items,org,uid,can.test("article:manage")?"? IS NOT NULL AND a.status='APPROVED'":"a.author_id=? AND a.status='APPROVED'","ARTICLE_PUBLISH","发布推文",now);
    }
    if(can.test("schedule:self:view") || can.test("schedule:view"))items.addAll(db.query(
      "SELECT DISTINCT s.* FROM schedule s JOIN schedule_person p ON p.schedule_id=s.id AND p.org_id=s.org_id "
      +"LEFT JOIN attendance a ON a.schedule_id=s.id AND a.person_id=p.user_id AND a.org_id=s.org_id "
      +"WHERE s.org_id=? AND p.user_id=? AND s.status='PUBLISHED' AND s.schedule_date IS NOT NULL "
      +"AND (s.activity_id IS NULL OR EXISTS(SELECT 1 FROM activity act WHERE act.id=s.activity_id AND act.org_id=s.org_id AND act.deleted=0 AND act.status<>'ARCHIVED')) "
      +"AND (a.id IS NULL OR a.status='PENDING')",(r,n)->{
        LocalDate date=r.getObject("schedule_date",LocalDate.class);
        LocalTime start=r.getObject("start_time",LocalTime.class),end=r.getObject("end_time",LocalTime.class);
        if(end==null ? date.isBefore(now.toLocalDate()) : date.atTime(end).isBefore(now))return null;
        return new Item("SCHEDULE:"+r.getLong("id"),"SCHEDULE","SCHEDULE",r.getLong("id"),r.getObject("activity_id",Long.class),
          "值班安排 · "+date+" "+Objects.toString(r.getString("location"),"地点待定"),"查看排班",start==null?null:date.atTime(start),false,null,null);
      },org,uid).stream().filter(Objects::nonNull).toList());
    if(can.test("notice:view"))items.addAll(db.query("SELECT a.id,a.title FROM announcement a JOIN announcement_receipt r ON r.announcement_id=a.id AND r.org_id=a.org_id AND r.version=a.confirmation_version WHERE a.org_id=? AND a.deleted=0 AND a.require_confirmation=TRUE AND r.user_id=? AND r.confirmed_at IS NULL AND r.invalid_reason IS NULL",
      (r,n)->new Item("ANNOUNCEMENT:"+r.getLong("id"),"ANNOUNCEMENT_CONFIRM","ANNOUNCEMENT",r.getLong("id"),null,r.getString("title"),"确认公告",null,false,null,null),org,uid));
    boolean manager=ctx.hasPermission("org:manage") && auth.capabilities(uid).contains("org:manage");
    var rights=new HashSet<>(live);
    rights.removeIf(p->!ctx.hasPermission(p));
    var sources=new HashMap<Long,List<HandoverService.Duty>>();
    for(var row:db.queryForList("""
        SELECT i.*,b.from_user_id,b.actor_id FROM handover_item i JOIN handover_batch b
          ON b.org_id=i.org_id AND b.id=i.batch_id
        WHERE i.org_id=? AND i.to_user_id=? AND i.status='PENDING'
        """,org,uid)) {
      long from=(long)row.get("from_user_id"),id=(long)row.get("id");
      var source=sources.computeIfAbsent(from,key->HandoverService.scan(db,org,key));
      for(var d:source) if(d.type().equals(row.get("object_type")) && Objects.equals(d.id(),row.get("object_id"))
          && Objects.equals(d.revision(),row.get("source_revision")) && HandoverService.eligible(db,org,d,uid,rights)
          && auth.capabilities((long)row.get("actor_id")).contains("org:manage")) {
        items.add(new Item("HANDOVER:"+id,"HANDOVER","HANDOVER",id,null,
            "交接 · "+d.title(),"确认交接",null,false,null,null,"MINE",uid,"/handovers?item="+id));
      }
    }
    if(manager) orphaned(items,org,now);
    if(can.test("attendance:manage") && can.test("attendance:view")) items.addAll(db.query("""
        SELECT a.id FROM attendance_appeal a WHERE a.org_id=? AND a.status='PENDING' AND a.actor_id<>?
        AND NOT EXISTS (SELECT 1 FROM attendance_audit h WHERE h.org_id=a.org_id AND h.attendance_id=a.attendance_id
          AND h.operator_id=? AND h.id=(SELECT MAX(z.id) FROM attendance_audit z
          WHERE z.org_id=a.org_id AND z.attendance_id=a.attendance_id))
        """,(r,n)->available("APPEAL",r.getLong(1),"复核考勤申诉","/routine/attendance?appeal="+r.getLong(1)),org,uid,uid));
    if(can.test("activity:view") && can.test("activity:transition")) items.addAll(db.query("""
        SELECT c.id,c.activity_id FROM activity_closure_item c JOIN activity a ON a.org_id=c.org_id AND a.id=c.activity_id
        WHERE c.org_id=? AND c.status='OPEN' AND a.deleted=0 AND a.status='FINISHED' AND a.cancelled_at IS NULL
        """,(r,n)->available("CLOSURE",r.getLong(1),"处理活动收尾","/activities/"+r.getLong(2)+"?tab=closure"),org));
    if(auth.isPackEnabled(org,"party")) {
      for(String kind:List.of("investigation","transfer")) {
        if(!can.test(kind.equals("investigation")?"party:letter":"party:entry")) continue;
        items.addAll(db.query("""
          SELECT f.record_id,f.due_at,r.member_id FROM party_followup f
          JOIN party_%s r ON r.org_id=f.org_id AND r.id=f.record_id
          WHERE f.org_id=? AND f.owner_id=? AND f.record_type=? AND f.status='OPEN'
          """.formatted(kind),(r,n)->{
            var due=r.getObject(2,LocalDateTime.class);
            return new Item("FOLLOWUP:"+kind+":"+r.getLong(1),"PARTY_FOLLOWUP","FOLLOWUP",r.getLong(1),
                null,"专项事项","办理台账",due,due.isBefore(now),null,null,"MINE",uid,"/party/members/"+r.getLong(3)+"?tab="+kind);
          },org,uid,kind));
      }
    }
    boolean volunteer=auth.isPackEnabled(org,"volunteer"),youth=auth.isPackEnabled(org,"youth");
    String volunteerSql="SELECT id,volunteer_activity_id FROM volunteer_record WHERE org_id=? AND (status='PENDING' OR review_required=true)";
    if(volunteer && can.test("volunteer:view") && can.test("volunteer:review"))
      items.addAll(db.query(volunteerSql,(r,n)->available("VOLUNTEER",r.getLong(1),"核验志愿记录",
          "/volunteer/"+r.getLong(2)+"?record="+r.getLong(1)),org));
    String youthSql="""
        SELECT id,kind,status FROM youth_case WHERE org_id=? AND (status='PENDING' OR
        (kind='RECOMMENDATION' AND status='APPROVED' AND COALESCE(processing_result,'')<>'EXTERNAL'))
        """;
    if(youth && can.test("youth:view")) {
      boolean receive=can.test("party:manage") && auth.isPackEnabled(org,"party");
      items.addAll(db.query(youthSql,(r,n)->{
        boolean review="PENDING".equals(r.getString(3));
        if(!can.test("youth:review") && (review || !receive)) return null;
        return available("YOUTH",r.getLong(1),review?"审核团务材料":"办理推优接收",
            "/youth?tab="+r.getString(2)+"&case="+r.getLong(1));
      },org).stream().filter(Objects::nonNull).toList());
    }
    if(manager && !volunteer) disabled(items,org,"VOLUNTEER",volunteerSql);
    if(manager && !youth) disabled(items,org,"YOUTH",youthSql);
    var unique=new LinkedHashMap<String,Item>();
    items.forEach(i->unique.putIfAbsent(i.key(),i.assigned(uid)));
    items.clear();
    items.addAll(unique.values());
    items.sort(Comparator.comparing(Item::overdue).reversed().thenComparing(Item::dueAt,Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(Item::key));
    Map<String,Long> counts=new LinkedHashMap<>();items.forEach(i->counts.merge(i.type(),1L,Long::sum));
    return new Summary(items.size(),items.stream().filter(Item::overdue).count(),counts,List.copyOf(items));
  }
  private Item available(String type,long id,String action,String link) {
    return new Item(type+":"+id,type,type,id,null,action+" #"+id,action,null,false,null,null,"AVAILABLE",null,link);
  }

  private void disabled(List<Item> items,long org,String pack,String sql) {
    long count=db.queryForObject("SELECT COUNT(*) FROM ("+sql+") pending",Long.class,org);
    if(count>0) items.add(new Item("DISABLED:"+pack,"PACK_DISABLED","PACK",0,null,
        (pack.equals("YOUTH")?"团务":"志愿")+"模块已关闭 · "+count+" 项待处置","检查模块",null,false,null,null,
        "UNASSIGNED",null,"/admin/settings?section=extensions"));
  }

  // Rebuild from committed responsibilities on every refresh. A failed scan never blocks deactivation.
  private void orphaned(List<Item> items,long org,LocalDateTime now) {
    items.addAll(db.query("""
        SELECT p.id,p.activity_id FROM activity_plan p JOIN activity_plan_review r ON r.plan_id=p.id
        JOIN sys_user u ON u.org_id=p.org_id AND u.id=r.reviewer_id
        JOIN activity a ON a.org_id=p.org_id AND a.id=p.activity_id
        WHERE p.org_id=? AND p.status='PENDING' AND r.approved IS NULL AND (u.status=0 OR u.deleted<>0)
          AND a.deleted=0 AND a.cancelled_at IS NULL AND a.status<>'ARCHIVED'
          AND NOT EXISTS (SELECT 1 FROM activity_plan n WHERE n.org_id=p.org_id AND n.activity_id=p.activity_id AND n.version>p.version)
        """,(r,n)->new Item("REVIEW_GAP:"+r.getLong(1),"ORPHAN","PLAN",r.getLong(1),r.getLong(2),
        "策划审核人已停用","核对审核人",null,false,null,null,"UNASSIGNED",null,
        "/activities/"+r.getLong(2)+"?tab=plan"),org));
    for(var d:HandoverService.orphaned(db,org)) {
        long from=d.ownerId();
        items.add(new Item("ORPHAN:"+d.type()+":"+d.id(),"ORPHAN","HANDOVER",d.id(),null,
            "停用账号 #"+from+" · "+d.type()+" #"+d.id(),"安排交接",null,false,null,null,
            "UNASSIGNED",null,"/handovers?from="+from));
    }
    items.addAll(db.query("""
        SELECT p.id,s.id FROM schedule_person p JOIN schedule s ON s.org_id=p.org_id AND s.id=p.schedule_id
        JOIN sys_user u ON u.org_id=p.org_id AND u.id=p.user_id WHERE p.org_id=? AND (u.status=0 OR u.deleted<>0)
        AND s.status='PUBLISHED' AND (s.schedule_date>? OR (s.schedule_date=? AND (s.end_time IS NULL OR s.end_time>?)))
        """,(r,n)->new Item("SHIFT_GAP:"+r.getLong(1),"ORPHAN","SCHEDULE",r.getLong(2),null,
        "停用账号仍有排班 #"+r.getLong(2),"核对排班",null,false,null,null,"UNASSIGNED",null,
        "/routine/activity-schedules"),org,now.toLocalDate(),now.toLocalDate(),now.toLocalTime()));
  }

  private void articleItems(List<Item> items,long org,long uid,String predicate,String type,String action,LocalDateTime now) {
    items.addAll(db.query("SELECT a.* FROM article a LEFT JOIN activity act ON act.id=a.activity_id AND act.org_id=a.org_id "
      +"WHERE a.org_id=? AND a.deleted=0 AND (act.id IS NULL OR (act.deleted=0 AND act.cancelled_at IS NULL AND (act.status<>'ARCHIVED' OR EXISTS(SELECT 1 FROM activity_closure_item c WHERE c.org_id=a.org_id AND c.activity_id=a.activity_id AND c.kind='ARTICLE' AND c.source_id=a.id AND c.status='DEFERRED')))) AND "+predicate,(r,n)->{
        LocalDateTime due=r.getObject("deadline",LocalDateTime.class);
        return new Item(type+":"+r.getLong("id"),type,"ARTICLE",r.getLong("id"),r.getObject("activity_id",Long.class),r.getString("title"),action,due,due!=null && due.isBefore(now),null,null);
      },org,uid));
  }
}

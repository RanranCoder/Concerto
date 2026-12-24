package com.pams.module.activity.service;

import com.pams.common.BizException;
import com.pams.common.BusinessTime;
import com.pams.module.activity.entity.Activity;
import com.pams.module.activity.entity.ActivityStatus;
import com.pams.module.activity.repository.ActivityRepository;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.notification.service.NotificationReminderService;
import com.pams.module.permission.service.TenantAuthorizationService;
import java.time.LocalDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ActivityClosureService {
    private final JdbcTemplate db;
    private final ActivityRepository activities;
    private final TenantAuthorizationService auth;
    private final NotificationReminderService reminders;

    void promise(Activity a,String kind) {
        db.update("INSERT INTO activity_closure_item(org_id,activity_id,kind,item_key,status) VALUES(?,?,?,?,'OPEN')",
                a.getOrgId(),a.getId(),kind,kind);
    }

    List<Map<String,Object>> items(Activity a) {
        return db.queryForList("""
            SELECT c.*, r.title, r.status AS article_status, m.name AS material_name
            FROM activity_closure_item c
            LEFT JOIN article r ON c.kind='ARTICLE' AND r.id=c.source_id AND r.org_id=c.org_id AND r.activity_id=c.activity_id AND r.deleted=0
            LEFT JOIN material m ON c.kind='MATERIAL' AND m.id=c.source_id AND m.org_id=c.org_id AND m.activity_id=c.activity_id AND m.deleted=0 AND m.file_id IS NOT NULL
            WHERE c.org_id=? AND c.activity_id=? ORDER BY c.id
            """,a.getOrgId(),a.getId());
    }

    public static boolean capable(TenantAuthorizationService auth,Long org,Long owner) {
        if (owner==null || !auth.valid(owner) || !org.equals(auth.identity(owner).get("org_id"))) return false;
        var permissions=auth.business(owner);
        return permissions.containsAll(List.of("content:view","article:edit","article:submit","article:publish"));
    }

    List<Map<String,Object>> visibleItems(Activity a) {
        var ctx=ToolContext.current(null,null);
        var result=items(a);
        for (var row:result) {
            if (!ctx.hasPermission("content:view")) row.remove("title");
            if (!ctx.hasPermission("material:view")) row.remove("material_name");
        }
        return result;
    }

    void check(Activity a,Map<String,Long> issues) {
        for (var item:items(a)) {
            if ("MATERIAL".equals(item.get("kind"))) {
                if (item.get("material_name")==null) issues.merge("必交材料",1L,Long::sum);
            } else if (!"PUBLISHED".equals(item.get("article_status"))) {
                if (!"DEFERRED".equals(item.get("status")) || item.get("title")==null)
                    issues.merge("承诺报道",1L,Long::sum);
                else if (!capable(auth,a.getOrgId(),(Long)item.get("owner_id")))
                    issues.merge("延期负责人失效，请移交",1L,Long::sum);
            }
        }
    }

    public record Decision(Long sourceId, Long ownerId, LocalDateTime dueAt, String reason, Long expectedRevision) {
        public Decision(Long sourceId, Long ownerId, LocalDateTime dueAt, String reason) {
            this(sourceId,ownerId,dueAt,reason,null);
        }
    }

    @Transactional
    public void decide(Long id,Long itemId,Decision req) {
        var a=activities.lockById(id).filter(row -> row.getCancelledAt()==null)
                .orElseThrow(() -> new BizException(409,"活动不可用"));
        if (req.reason()!=null && req.reason().length()>500) throw new BizException(400,"原因不能超过500字");
        var item=items(a).stream().filter(i -> itemId.equals(i.get("id"))).findFirst()
                .orElseThrow(() -> new BizException(404,"未找到承诺事项"));
        if (req.expectedRevision()!=null && !req.expectedRevision().equals(item.get("revision")))
            throw new BizException(409,"收尾项已变化，请重新检查");
        boolean deferred="DEFERRED".equals(item.get("status"));
        if (a.getStatus()==ActivityStatus.ARCHIVED && !deferred || deferred && !Objects.equals(item.get("source_id"),req.sourceId()))
            throw new BizException(409,"不能更换已登记的来源");
        var ctx=ToolContext.current(null,null);
        boolean material="MATERIAL".equals(item.get("kind"));
        String state="DONE";
        if (material) {
            if (req.dueAt()!=null || !ctx.hasPermission("material:view") || db.queryForList("""
                    SELECT id FROM material WHERE org_id=? AND activity_id=? AND id=? AND deleted=0 AND file_id IS NOT NULL
                    """,a.getOrgId(),id,req.sourceId()).isEmpty()) throw new BizException(409,"请选择本活动已上传的材料");
        } else {
            if (!ctx.hasPermission("content:view")) throw new BizException(403,"无稿件权限");
            var rows=db.queryForList("SELECT author_id,status FROM article WHERE org_id=? AND activity_id=? AND id=? AND deleted=0 FOR UPDATE",
                    a.getOrgId(),id,req.sourceId());
            if (rows.isEmpty()) throw new BizException(409,"请选择本活动稿件");
            if (!"PUBLISHED".equals(rows.getFirst().get("status"))) {
                state="OPEN";
                if (deferred || req.dueAt()!=null) {
                    if (!ctx.hasPermission("article:manage") || !capable(auth,a.getOrgId(),req.ownerId())
                            || req.dueAt()==null || !req.dueAt().isAfter(BusinessTime.now())
                            || req.reason()==null || req.reason().isBlank() || req.reason().length()>500
                            || (!deferred && a.getStatus()!=ActivityStatus.FINISHED))
                        throw new BizException(409,"请在收尾期由稿件管理员指定有撰写、提交、发布权限的账号、未来期限及原因");
                    if (!Objects.equals(rows.getFirst().get("author_id"),req.ownerId())
                            && !Set.of("DRAFT","REJECTED").contains(rows.getFirst().get("status")))
                        throw new BizException(409,"请先退回稿件再移交");
                    db.update("UPDATE article SET author_id=?,deadline=?,revision=revision+1 WHERE id=? AND org_id=?",
                            req.ownerId(),req.dueAt(),req.sourceId(),a.getOrgId());
                    state="DEFERRED";
                }
            }
        }
        db.update("""
            UPDATE activity_closure_item SET revision=revision+1,updated_at=CURRENT_TIMESTAMP,source_id=?,status=?,owner_id=?,due_at=?,approved_by=?,reason=?
            WHERE org_id=? AND activity_id=? AND id=?
            """,req.sourceId(),state,"DEFERRED".equals(state)?req.ownerId():null,
                "DEFERRED".equals(state)?req.dueAt():null,ctx.getUserId(),req.reason(),a.getOrgId(),id,itemId);
        db.update("""
                INSERT INTO activity_event(org_id,activity_id,action,actor_id,operation_id,reason,impact)
                VALUES(?,?,'CLOSURE_ITEM',?,?,?,?)
                """,a.getOrgId(),id,ctx.getUserId(),UUID.randomUUID().toString(),req.reason(),
                itemId+" -> "+state+" source="+req.sourceId()+" owner="+req.ownerId()+" due="+req.dueAt());
        if ("DEFERRED".equals(state)) reminders.reconcile("ARTICLE",req.sourceId(),BusinessTime.now());
    }
}

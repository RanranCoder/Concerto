package com.pams.module.activity.controller;

import com.pams.common.*;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.permission.service.TenantAuthorizationService;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
public class ContributionController {
    private final JdbcTemplate db;
    private final TenantAuthorizationService auth;
    public ContributionController(JdbcTemplate db,TenantAuthorizationService auth) {
        this.db=db;
        this.auth=auth;
    }

    @GetMapping("/api/activities/{id}/contribution-summary")
    @PreAuthorize("hasAuthority('activity:view')")
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Result<Map<String,Object>> summary(@PathVariable long id) {
        long org=OrgContext.get();
        if(db.queryForList("SELECT id FROM activity WHERE org_id=? AND id=? AND deleted=0",org,id).isEmpty())
            throw new BizException(404,"活动不可见");
        var ctx=ToolContext.current(null,null);
        var out=new LinkedHashMap<String,Object>();
        var people=new TreeMap<Long,Map<String,Object>>();
        if(ctx.hasPermission("checkin:view")) collect(people,"signins",org,id,"""
            SELECT person_id,count(*) FROM signin WHERE org_id=? AND activity_id=? AND evidence_status='VALID'
            AND sign_time IS NOT NULL GROUP BY person_id
            """);
        if(ctx.hasPermission("attendance:view")) collect(people,"attendance",org,id,"""
            SELECT a.person_id,count(*),a.status FROM attendance a JOIN schedule s ON s.org_id=a.org_id AND s.id=a.schedule_id
            WHERE a.org_id=? AND s.activity_id=? GROUP BY a.person_id,a.status
            """);
        if(ctx.hasPermission("quality:view")) collect(people,"credits",org,id,"""
            SELECT user_id,sum(credit) FROM credit_record WHERE org_id=? AND coalesce(source_activity_id,activity_id)=?
            AND entry_status='ACTIVE' GROUP BY user_id
            """);
        if(ctx.hasPermission("volunteer:view") && auth.isPackEnabled(org,"volunteer")) collect(people,"minutes",org,id,"""
            SELECT s.person_id,sum(v.service_minutes) FROM volunteer_record v
            JOIN volunteer_activity a ON a.org_id=v.org_id AND a.id=v.volunteer_activity_id
            JOIN signin s ON s.org_id=v.org_id AND s.id=v.signin_id AND s.activity_id=a.activity_id
            WHERE v.org_id=? AND a.activity_id=? AND v.status='APPROVED' AND NOT v.review_required
            AND s.evidence_status='VALID' GROUP BY s.person_id
            """);
        if(ctx.hasPermission("score:manage")) out.put("teams",db.queryForList(
                "SELECT team_name,total FROM score_record WHERE org_id=? AND activity_id=? ORDER BY id",org,id));
        if(!people.isEmpty()) {
            var params=new ArrayList<Object>();
            params.add(org);
            params.addAll(people.keySet());
            db.query("SELECT id,real_name FROM sys_user WHERE org_id=? AND id IN ("+
                    String.join(",",Collections.nCopies(people.size(),"?"))+")",
                    (org.springframework.jdbc.core.RowCallbackHandler)r->people.get(r.getLong(1)).put("name",r.getString(2)),params.toArray());
        }
        out.put("people",people.values());
        return Result.ok(out);
    }

    private void collect(Map<Long,Map<String,Object>> people,String field,long org,long id,String sql) {
        db.query(sql,r->{
            Long uid=r.getObject(1,Long.class);
            if(uid==null) return; // 未绑定账号不能按姓名归并
            var person=people.computeIfAbsent(uid,key->new LinkedHashMap<>(Map.of("id",key)));
            person.put(field.equals("attendance")?"attendance:"+r.getString(3):field,r.getObject(2));
        },org,id);
    }
}

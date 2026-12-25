package com.pams.module.archive.service;

import com.pams.common.*;
import com.pams.security.LoginUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;

@Service
public class ExternalReceiptService {
    private final JdbcTemplate db;
    public ExternalReceiptService(JdbcTemplate db) { this.db=db; }

    public record Row(@NotNull Long id, @NotNull Long userId, @NotBlank @Size(max=100) String externalRef,
                      @NotBlank @Size(max=16) String result, @Size(max=500) String reason) {}
    public record Import(@NotBlank @Size(max=36) String batch,@NotBlank @Size(max=60) String source,
                         @NotEmpty @Size(max=1000) List<@NotNull @Valid Row> rows) {}
    public record Line(int line,long id,String result,String reason) {}
    public record Summary(String id,int succeeded,int failed,List<Line> lines) {}

    @Transactional
    public Summary process(Import input,LoginUser user,boolean save) {
        long org=user.getOrgId();
        String source=input.source().strip();
        if(!Objects.equals(OrgContext.get(),org) || db.queryForList(
                "SELECT id FROM credit_batch WHERE org_id=? AND id=?",org,input.batch()).isEmpty())
            throw new BizException(404,"批次不可见");
        if(save) db.queryForList("SELECT id FROM organization WHERE id=? FOR UPDATE",org);
        String digest;
        try {
            var bytes=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(input);
            digest=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch(Exception e) { throw new IllegalStateException(e); }
        var prior=db.queryForList("SELECT id FROM external_receipt_batch WHERE org_id=? AND fingerprint=?",String.class,org,digest);
        if(!prior.isEmpty()) {
            var id=prior.getFirst();
            return summarize(id,db.query("""
                SELECT * FROM external_receipt_item WHERE org_id=? AND batch_id=? ORDER BY line_no
                """,(r,n)->new Line(r.getInt("line_no"),r.getLong("record_id"),r.getString("result"),r.getString("reason")),org,id));
        }
        var eligible=new HashMap<Long,Long>();
        db.query("""
            SELECT c.id,c.user_id FROM credit_record c JOIN sys_user u ON u.id=c.user_id AND u.org_id=c.org_id
            WHERE c.org_id=? AND c.batch_id=? AND c.entry_status='ACTIVE' AND u.status=1 AND u.deleted=0 ORDER BY c.id
            """+(save?" FOR UPDATE OF c,u":""), (org.springframework.jdbc.core.RowCallbackHandler)
            r->eligible.put(r.getLong(1),r.getLong(2)),org,input.batch());
        var refs=new HashSet<String>();
        var ids=new HashSet<Long>();
        var lines=new ArrayList<Line>();
        for(Row row:input.rows()) {
            String ref=row.externalRef().strip();
            String issue=null;
            if(!Objects.equals(eligible.get(row.id()),row.userId())) issue="原行或人员不匹配、已失效";
            else if(!"SUCCESS".equals(row.result())) issue="FAILED".equals(row.result()) && row.reason()!=null
                    && !row.reason().isBlank()?row.reason():"请核对结果与失败原因";
            else if(refs.contains(ref) || ids.contains(row.id()) || !db.queryForList("""
                SELECT 1 FROM external_receipt_item WHERE org_id=? AND source=? AND result='SUCCESS'
                AND (external_ref=? OR record_id=?)
                """,org,source,ref,row.id()).isEmpty()) issue="外部编号或原行已登记";
            else { refs.add(ref); ids.add(row.id()); }
            lines.add(new Line(lines.size()+1,row.id(),issue==null?"SUCCESS":"FAILED",issue));
        }
        var summary=summarize(save?UUID.randomUUID().toString():null,lines);
        if(save) {
            db.update("""
                INSERT INTO external_receipt_batch(id,org_id,source,credit_batch_id,actor_id,succeeded,failed,fingerprint)
                VALUES(?,?,?,?,?,?,?,?)
                """,summary.id(),org,source,input.batch(),user.getId(),summary.succeeded(),summary.failed(),digest);
            for(var line:lines) db.update("""
                INSERT INTO external_receipt_item(org_id,source,batch_id,line_no,record_id,external_ref,result,reason)
                VALUES(?,?,?,?,?,?,?,?)
                """,org,source,summary.id(),line.line(),line.id(),input.rows().get(line.line()-1).externalRef().strip(),line.result(),line.reason());
        }
        return summary;
    }

    private Summary summarize(String id,List<Line> lines) {
        int success=(int)lines.stream().filter(l->l.result().equals("SUCCESS")).count();
        return new Summary(id,success,lines.size()-success,lines);
    }
}

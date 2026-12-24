package com.pams.module.routine.service;

import com.pams.common.BizException;
import com.pams.common.OrgContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.function.LongSupplier;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DutyOperations {
    private final JdbcTemplate db;

    @Transactional(propagation=Propagation.MANDATORY)
    public long execute(String operation, long actor, String action, String reason, String payload, LongSupplier write) {
        if (operation==null || operation.isBlank() || operation.length()>64 || reason==null
                || reason.isBlank() || reason.length()>255) throw new BizException(400,"请提供操作编号和 1–255 字的原因");
        var org=OrgContext.getOrDefault();
        db.queryForObject("SELECT id FROM organization WHERE id=? FOR UPDATE",Long.class,org);
        String hash;
        try {
            hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        var previous=db.queryForList("SELECT * FROM duty_event WHERE org_id=? AND operation_id=?",org,operation);
        if (!previous.isEmpty()) {
            var row=previous.getFirst();
            if (Long.valueOf(actor).equals(row.get("actor_id")) && hash.equals(row.get("request_hash"))
                    && action.equals(row.get("action"))) return (long)row.get("result_id");
            throw new BizException(409,"操作号已用于其他请求");
        }
        long result=write.getAsLong();
        db.update("""
                INSERT INTO duty_event(org_id,operation_id,actor_id,action,request_hash,result_id,reason)
                VALUES(?,?,?,?,?,?,?)
                """,org,operation,actor,action,hash,result,reason);
        return result;
    }
}

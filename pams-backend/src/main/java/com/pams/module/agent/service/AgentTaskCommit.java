package com.pams.module.agent.service;

import com.pams.common.BizException;
import com.pams.module.agent.core.*;
import com.pams.module.agent.repository.AgentTaskRepository;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Keep the business write and its receipt atomic, separate from the confirmation claim. */
@Service
@RequiredArgsConstructor
public class AgentTaskCommit {
    private final AgentPreparedOperations operations;
    private final AgentTaskRepository tasks;
    private final JdbcTemplate db;

    // Called only after a definitive FAILED result. Missing or ambiguous operations stay non-retryable.
    public boolean rejectedPreparation(String kind,ToolContext ctx,AgentActionPlan plan) {
        if(plan.detailLines()==null) return false;
        var args=plan.detailLines().stream().filter(line->line!=null && line.startsWith("__args__:")).toList();
        if(args.size()!=1) return false;
        var fields=operations.decode(args.getFirst().substring(9));
        var id=fields.get("preparePlanRevision".equals(kind)?"changeSetId":"operationId");
        if(!(id instanceof String key) || !key.matches("[a-f0-9-]{36}")) return false;
        long org=ctx.getLoginUser().getOrgId(),uid=ctx.getUserId();
        return switch(kind) {
            case "preparePlanRevision" -> !db.queryForList(
                "SELECT id FROM agent_plan_revision WHERE id=? AND org_id=? AND user_id=? AND result_plan_id IS NULL",key,org,uid).isEmpty();
            case "prepareTaskProgressUpdate" -> !db.queryForList(
                "SELECT id FROM agent_task_progress_operation WHERE id=? AND org_id=? AND user_id=? AND result_revision IS NULL",key,org,uid).isEmpty();
            default -> !db.queryForList(
                "SELECT id FROM agent_business_operation WHERE id=? AND org_id=? AND user_id=? AND kind=? AND result_json IS NULL",key,org,uid,kind).isEmpty();
        };
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor=Exception.class)
    public WriteAgentTool.CommitResult commitTask(WriteAgentTool tool,ToolContext ctx,AgentActionPlan plan,boolean delegated) {
        var task=tasks.findByIdAndUserId(plan.planId(),ctx.getUserId()).orElseThrow();
        if(!"RUNNING".equals(task.getStatus()) || !tool.name().equals(task.getToolName())
                || !Objects.equals(task.getOrgId(),ctx.getLoginUser().getOrgId()))
            throw new BizException(409,"确认操作已失效");
        var prior=operations.taskReceipt(tool.name(),ctx,plan.planId());
        if(prior.isPresent()) return prior.get();
        String key="task-"+plan.planId();
        db.update("""
            INSERT INTO agent_business_operation(id,org_id,user_id,kind,payload_json,expires_at,created_at)
            VALUES(?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """,key,ctx.getLoginUser().getOrgId(),ctx.getUserId(),tool.name(),operations.encode(Map.of("taskId",plan.planId())));
        var result=delegated?tool.commitDelegated(ctx,plan):tool.commit(ctx,plan);
        if("FAILED".equals(result.status())) {
            org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        } else operations.finish(key,result);
        return result;
    }
}

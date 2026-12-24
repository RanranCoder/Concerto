package com.pams.module.agent.tool;

import com.pams.module.archive.service.CreditService.Batch;

import com.pams.module.agent.core.AgentActionPlan;
import com.pams.module.agent.core.Sensitivity;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.agent.core.ToolResult;
import com.pams.module.agent.core.WriteAgentTool;
import com.pams.module.archive.service.CreditService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class PreviewCreditBatchTool implements WriteAgentTool {

    private static final String PROJECT_DEFAULT = "活动参与";
    /** detailLines 里的参数载体标记（前端渲染时会隐藏以此开头的行） */
    private static final String ARGS_MARK = "__args__:";

    private final CreditService creditService;
    private final com.pams.module.permission.service.TenantAuthorizationService authorization;

    private boolean permitted(ToolContext ctx) {
        return ctx.hasPermission("quality:activity_add") && ctx.getUserId()!=null
                && authorization.business(ctx.getUserId()).contains("quality:activity_add");
    }
    private final ActivityResolver activityResolver;
    private final ObjectMapper mapper = new ObjectMapper();

    public PreviewCreditBatchTool(CreditService creditService,
                                  ActivityResolver activityResolver,
                                  com.pams.module.permission.service.TenantAuthorizationService authorization) {
        this.authorization = authorization;

        this.creditService = creditService;
        this.activityResolver = activityResolver;
    }

    @Override
    public String name() { return "previewCreditBatch"; }

    @Override
    public String label() { return "批量加分"; }

    @Override
    public String runningLabel() { return "正在核对签到名单…"; }

    @Override
    public String description() {
        return "为某个活动的签到人员批量添加素拓分。"
                + "调用后会生成一份待确认清单（含将加分的人和会自动跳过的人），"
                + "需要用户确认后才真正写入。适用于'给签到的同学加素拓分''这次活动的参与分加上'等指令。";
    }

    @Override
    public Map<String, Object> parametersSchema() {
        return ToolArgs.schema("object", ToolArgs.map(
                "activityId", ToolArgs.prop("integer", "来源活动 ID，可省略；与 activityName 二选一"),
                "activityName", ToolArgs.prop("string", ActivityResolver.NAME_DESC),
                "credit", ToolArgs.prop("number", "每人加分值，如 0.5，必填"),
                "project", ToolArgs.prop("string", "加分项目名称，默认'活动参与'"),
                "remark", ToolArgs.prop("string", "备注，可省略"),
                "onlySigned", ToolArgs.prop("boolean", "只给已签到的人加分，默认 true")
        ), List.of("credit"));
    }

    @Override
    public List<String> requiredPermissions() { return List.of("quality:activity_add"); }

    @Override
    public Sensitivity sensitivity() { return Sensitivity.NORMAL; }

    /* ============================================================ 读阶段：dry-run */

    @Override
    public ToolResult execute(ToolContext ctx, Map<String, Object> args) {
        if (!permitted(ctx)) return ToolResult.denied("无批量加分权限");
        ActivityResolver.Resolution res =
                activityResolver.resolve(ToolArgs.lng(args, "activityId"), ToolArgs.str(args, "activityName"));
        if (res.failed()) return ToolResult.failed(res.message());
        Long activityId = res.activity().getId();
        Object rawCredit = args == null ? null : args.get("credit");
        if (rawCredit == null) {
            return ToolResult.failed("需要指定每人加分值，例如 0.5 分。");
        }
        BigDecimal credit;
        try {
            credit = new BigDecimal(String.valueOf(rawCredit).trim());
        } catch (Exception e) {
            return ToolResult.failed("加分值格式不正确：" + rawCredit);
        }
        if (credit.compareTo(BigDecimal.ZERO) <= 0) {
            return ToolResult.failed("加分值必须大于 0。");
        }

        String project = ToolArgs.str(args, "project", PROJECT_DEFAULT);
        String remark = ToolArgs.str(args, "remark");
        if (Boolean.FALSE.equals(args.get("onlySigned"))) return ToolResult.failed("仅支持核验过的签到");
        try {
            var preview = creditService.preview(new Batch(activityId,project,credit,remark,null,null,null));
            var items = new ArrayList<AgentActionPlan.PlanItem>();
            var skipped = new ArrayList<AgentActionPlan.SkippedItem>();
            for (var row:preview.items()) {
                String label = row.personName()==null?"未关联":row.personName();
                String sub = "签到 #"+row.sourceId();
                if ("ELIGIBLE".equals(row.status())) items.add(new AgentActionPlan.PlanItem(row.sourceId(),label,sub));
                else skipped.add(new AgentActionPlan.SkippedItem(label,sub,row.reason()));
            }
            if (!preview.allowed()) return ToolResult.failed("没有可入账人员，请核实签到与历史账");
            var request = new Batch(activityId,project,credit,remark,preview.items().stream().map(CreditService.Candidate::sourceId).toList(),preview.baseline(),java.util.UUID.randomUUID().toString());
            String summary = "活动 "+activityId+" · "+project+" · "+items.size()+" 人 × "+credit+" 分";
            return ToolResult.plan(summary,new AgentActionPlan(null,summary,items.size(),items,skipped,
                    List.of(ARGS_MARK+mapper.writeValueAsString(request)),false,null));
        } catch (Exception e) {
            return ToolResult.failed("资格核验失败，请重新预览");
        }
    }

    @Override
    public CommitResult commit(ToolContext ctx,AgentActionPlan plan) {
        if (!permitted(ctx)) return CommitResult.failed("无批量加分权限");
        try {
            String raw=plan.detailLines().stream().filter(s -> s.startsWith(ARGS_MARK)).findFirst().orElseThrow();
            var request=mapper.readValue(raw.substring(ARGS_MARK.length()),Batch.class);
            if (request.baseline()==null) return CommitResult.failed("旧清单已失效，请重新预览");
            var receipt=creditService.confirm(request,ctx.getUserId());
            return new CommitResult("SUCCESS",receipt.added(),0,"已入账 "+receipt.added()+" 人",
                    Map.of("batchId",receipt.batchId(),"skipped",receipt.skipped(),"reviewCount",receipt.reviewCount()),List.of());
        } catch (Exception e) {
            return CommitResult.failed("清单无效或资格已变化，请重新预览");
        }
    }
}

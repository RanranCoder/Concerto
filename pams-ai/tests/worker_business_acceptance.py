import json
from uuid import uuid4

import grpc

from concerto.contracts.agent.v1 import agent_pb2 as rpc


def invoke(stub, lease, name, arguments):
    request = rpc.InvokeToolRequest(
        lease=lease, tool=rpc.ToolRef(tool_id=name, schema_version="1"), call_id=str(uuid4()),
        arguments_json=json.dumps(arguments, ensure_ascii=False).encode(),
    )
    return request, stub.InvokeTool(request, timeout=15)


def verify_draft(
    stub, claim, queued, public, sql, activity_id, *, explicit,
):
    initial_count = int(sql(f"SELECT count(*) FROM pams.activity_plan WHERE activity_id={activity_id}"))
    command = f"为活动 #{activity_id} 生成并保存 Word 策划书草稿"
    text = command if explicit else "先预览，不要自动保存"
    accepted, delivery = queued(text, mode="standard")
    lease = claim(stub, delivery)
    request, result = invoke(stub, lease, "draftPlanSections", {
        "activityId": activity_id, "documentBody": "<h1>验收草稿</h1><p>可恢复的 Word 正文</p>", "saveDraft": True,
    })
    expected = rpc.TOOL_OUTCOME_JOB_COMPLETED if explicit else rpc.TOOL_OUTCOME_WAITING_FOR_CONFIRMATION
    assert result.outcome == expected, result
    assert result == stub.InvokeTool(request, timeout=10)
    assert sql(f"SELECT count(*) FROM pams.activity_plan WHERE activity_id={activity_id}") == str(initial_count + explicit)
    task = public.get(f"agent/tasks/{result.action_id}").raise_for_status().json()["data"]
    if explicit:
        assert task["status"] == "SUCCESS" and task["artifacts"]
        assert task["result"]["authorization"]["type"] == "SCOPED_USER_MESSAGE"
        assert sql(f"SELECT status FROM pams.agent_python_job WHERE id='{lease.job_id}'") == "SUCCESS"
        assert "event:MESSAGE_DONE" in public.get(f"agent/streams/{accepted['streamId']}/events").text
        return task["result"]["detail"]["planId"]
    else:
        assert task["status"] == "PENDING_CONFIRM" and task["plan"]["confirmToken"]
    return None


def verify_revision(stub, claim, queued, public, sql, plan_id):
    _, delivery = queued(f"将原文中的“可恢复”改为“已核对”。\n将策划书 #{plan_id} 修订并另存为草稿", mode="standard")
    lease = claim(stub, delivery)
    _, read = invoke(stub, lease, "readPlanDocument", {"planId": plan_id})
    native = json.loads(read.content.split("\n", 1)[1])["data"]
    target = next(block for block in native["blocks"] if "可恢复" in block["text"])
    request, written = invoke(stub, lease, "preparePlanRevision", {
        "planId": plan_id, "documentRef": native["documentRef"], "baseline": native["baseline"], "saveDraft": True,
        "edits": [{
            "blockId": target["blockId"], "expectedHash": target["hash"], "before": "可恢复", "after": "已核对",
        }],
    })
    assert written.outcome == rpc.TOOL_OUTCOME_JOB_COMPLETED and written.HasField("action_id"), written
    assert written == stub.InvokeTool(request, timeout=10)
    task = public.get(f"agent/tasks/{written.action_id}").raise_for_status().json()["data"]
    assert task["status"] == "SUCCESS" and task["artifacts"]
    revised_id = task["result"]["detail"]["planId"]
    assert plan_id != revised_id
    assert sql(f"SELECT count(*) FROM pams.agent_plan_revision WHERE plan_id={plan_id} AND result_plan_id={revised_id}") == "1"


def verify_material(stub, claim, queued, rejects, sql, tmp_path, uid):
    attachment = tmp_path / "uploads" / "batch7-source.txt"
    attachment.parent.mkdir(exist_ok=True)
    attachment.write_text("批次七授权原文，合成电话 13812345678。", encoding="utf-8")
    file_id = int(sql(f"""
        INSERT INTO pams.file_record(filename,stored_name,path,biz_type,uploader_id,org_id)
        VALUES ('batch7-source.txt','batch7-source.txt','batch7-source.txt','OTHER',{uid},1) RETURNING id
        """))
    material_id = int(sql(f"""
        INSERT INTO pams.material(name,biz_type,file_id,uploader_id,org_id)
        VALUES ('批次七材料','OTHER',{file_id},{uid},1) RETURNING id
        """))
    accepted, delivery = queued("查阅当前材料")
    lease = claim(stub, delivery)
    request, result = invoke(stub, lease, "readMaterialDocument", {"materialId": material_id})
    assert result.outcome == rpc.TOOL_OUTCOME_RETURNED
    assert "批次七授权原文" in result.content and "138****5678" in result.content
    assert "13812345678" not in result.content
    assert result == stub.InvokeTool(request, timeout=5)
    attachment.write_text("已替换原文。", encoding="utf-8")
    rejects(grpc.StatusCode.FAILED_PRECONDITION, stub.InvokeTool, request)
    stub.CompleteJob(rpc.CompleteJobRequest(lease=lease, operation_id=str(uuid4()),
                                           status=rpc.COMPLETION_STATUS_SUCCESS, reply="旧附件原文不应发布"), timeout=5)
    assert sql(f"SELECT status FROM pams.agent_python_job WHERE id='{lease.job_id}'") == "FAILED"
    assert sql("SELECT count(*) FROM pams.agent_message "
               f"WHERE stream_id='{accepted['streamId']}' AND role='ASSISTANT'") == "0"

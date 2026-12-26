import asyncio
import json
from pathlib import Path
from uuid import uuid4

import aio_pika
from jsonschema import Draft202012Validator

from concerto_ai.knowledge import chunk
from concerto_ai.knowledge_worker import QUEUE

DISPATCH = Draft202012Validator(json.loads(
    (Path(__file__).resolve().parents[1] / "contracts/knowledge-dispatch-v1.schema.json").read_bytes()
))

# Questions and relevant source IDs are fixed across the two engines.
CASES = (
    ("志愿时长 补录时间？", (101,)),
    ("会议纪要如何归档？", (102, 106)),
    ("介绍信在哪里登记？", (103,)),
    ("财务报销 需要哪些票据？", (104,)),
    ("安全培训 需要签到吗？", (105,)),
    ("例会纪要 Revision2026", (106,)),
    ("𠮷禾工作室 的审批依据？", (107,)),
)


def recall(sql, submit, wait):
    scores = []
    for query, relevant in CASES:
        stream = submit(query, mode="kb")["streamId"]
        hits = wait(lambda stream=stream: sql(f"SELECT hits_json FROM pams.kb_retrieval_log WHERE stream_id='{stream}'"))
        found = {row["sourceId"] for row in json.loads(hits)[:5] if row["sourceType"] == "manual"}
        assert 109 not in found
        scores.append(len(found.intersection(relevant)) / len(relevant))
    return sum(scores) / len(scores)


def verify_worker_answers(public, sql, submit, wait, dbjob, model_requests, unblock):
    def finished(question):
        return wait(lambda: dbjob(question["requestId"])["status"] == "SUCCESS", timeout=25)

    def frames(question):
        return public.get(f"agent/streams/{question['streamId']}/events").raise_for_status().text

    before = len(model_requests)
    sql("UPDATE pams.kb_chunk SET as_of=timestamp '2026-11-29 09:17:31' WHERE source_id=101 AND org_id=1")
    cited = submit("志愿时长 如何补录？联系电话 13812345678", mode="kb")
    finished(cited)
    assert len(model_requests) == before + 1
    _, payload, allowed = model_requests[-1]
    assert allowed and not payload.get("tools")
    model_input = json.dumps(payload, ensure_ascii=False)
    assert "补录人需保留原始记录" in model_input
    assert "138****5678" in model_input and "13812345678" not in model_input
    assert '"citations"' in frames(cited)
    stored = sql(f"SELECT citations_json FROM pams.agent_message WHERE role='ASSISTANT' AND stream_id='{cited['streamId']}'")
    assert json.loads(stored)[0]["sourceId"] == 101
    assert dbjob(cited["requestId"])["context_history"] is None
    assert dbjob(cited["requestId"])["tool_calls"] == 0

    absent = submit("ZZZNoSuchFixtureToken", mode="kb")
    finished(absent)
    assert "没有找到能支撑这个问题的资料" in frames(absent)
    assert len(model_requests) == before + 1 and dbjob(absent["requestId"])["model_calls"] == 0

    unblock.clear()
    count = len(model_requests)
    edited = submit("财务报销 票据 暂停知识问答夹具", mode="kb")
    try:
        wait(lambda: len(model_requests) == count + 1)
        sql("UPDATE pams.kb_document SET body='内容已替换' WHERE id=104")
        unblock.set()
        finished(edited)
        result = frames(edited)
        assert "没有找到能支撑这个问题的资料" in result and "知识问答夹具完成" not in result
    finally:
        unblock.set()
        sql("UPDATE pams.kb_document SET body='财务报销需要原始票据和审批记录。' WHERE id=104")

    unblock.clear()
    count = len(model_requests)
    revoked = submit("介绍信 在哪里登记 暂停知识问答夹具", mode="kb")
    try:
        wait(lambda: len(model_requests) == count + 1)
        sql("UPDATE pams.kb_document SET required_permission='fixture:never-granted' WHERE id=103")
        unblock.set()
        finished(revoked)
        assert "没有找到能支撑这个问题的资料" in frames(revoked)
        assert "知识问答夹具完成" not in frames(revoked)
        assert sql(f"SELECT skip_reason FROM pams.kb_retrieval_log WHERE stream_id='{revoked['streamId']}'") == "access_changed"
    finally:
        unblock.set()
        sql("UPDATE pams.kb_document SET required_permission=NULL WHERE id=103")

    unblock.clear()
    count = len(model_requests)
    revised = submit("志愿时长 如何补录 暂停知识问答夹具", mode="kb")
    try:
        wait(lambda: len(model_requests) == count + 1)
        response = public.post(f"agent/requests/{revised['requestId']}/instructions", json={
            "inputId": "kb-integration-steering", "text": "志愿时长 以补充要求为准",
        })
        assert response.raise_for_status().json()["data"]["position"] == 1
    finally:
        unblock.set()
    finished(revised)
    assert "补充后的答案" in frames(revised) and "知识问答夹具完成" not in frames(revised)
    assert dbjob(revised["requestId"])["model_calls"] == 2
    assert sql(f"SELECT count(*) FROM pams.kb_retrieval_log WHERE stream_id='{revised['streamId']}'") == "1"


def verify_knowledge(public, internal, sql, submit, wait, rabbit_url, tls, start_worker, stop_api, start_api,
                     wait_queue, gate, report_failure=None):
    sql("""
        INSERT INTO pams.kb_document(id,title,body,required_permission,org_id) VALUES
        (101,'志愿时长','志愿时长可在活动结束后一周内补录。 补录人需保留原始记录。',NULL,1),
        (102,'会议纪要','会议纪要由记录员归档。每周一提交电子件。',NULL,1),
        (103,'介绍信','介绍信经秘书处审核后在台账登记。',NULL,1),
        (104,'财务报销','财务报销需要原始票据和审批记录。',NULL,1),
        (105,'安全培训','安全培训结束前请完成二维码签到。',NULL,1),
        (106,'例会纪要 Revision2026','例会纪要遵循会议纪要管理要求。',NULL,1),
        (107,'𠮷禾工作室','𠮷禾工作室审批依据由负责人归档。',NULL,1),
        (108,'图书流转',repeat('𠮷木图书尚可借阅',120),NULL,1),
        (109,'财务报销','财务报销的私人附件。','fixture:never-granted',1),
        (110,'独立组织','其他组织的同名测试条目。',NULL,9001);
        INSERT INTO pams.kb_chunk(source_type,source_id,source_key,seq,content,org_id)
        VALUES ('manual',110,'manual:110',0,'其他组织的原始索引',9001);
        INSERT INTO pams.kb_snapshot(id,spec_code,title,content,as_of,scope_type,org_id)
        VALUES (210,'activity_overview','活动情况快照','演练范围内共开展三场社团活动。',
                timestamp '2026-11-29 09:17:31','ORG',1)
        """)
    stop_api()
    response = public.post("kb/reindex")
    response.raise_for_status()
    baseline = recall(sql, submit, wait)
    assert baseline >= 0.85
    start_api()

    # Give the staged snapshot an older body, then restore the same corpus used by standalone Python for scoring.
    sql("UPDATE pams.kb_document SET body='志愿时长可在活动结束后一周内补录。' WHERE id=101")
    response = public.post("kb/reindex/jobs")
    response.raise_for_status()
    job = response.json()["data"]
    assert public.post("kb/reindex/jobs").json()["data"] == job
    baseline_version = sql("SELECT active_version FROM pams.kb_index_revision WHERE org_id=1")
    assert baseline_version
    route = f"knowledge/v1/jobs/{job}/"

    async def delivery():
        connection = await aio_pika.connect(rabbit_url, ssl_context=tls)
        async with connection:
            channel = await connection.channel()
            queue = await channel.get_queue(QUEUE, ensure=False)
            for _ in range(80):
                if item := await queue.get(fail=False):
                    payload = json.loads(item.body)
                    await item.ack()
                    return payload
                await asyncio.sleep(0.25)
        raise AssertionError("Knowledge job was not dispatched")

    wait_queue()
    envelope = asyncio.run(delivery())
    DISPATCH.validate(envelope)
    assert envelope["job_id"] == job
    assert internal.post(route + "claim", json=envelope | {"org_id": 9001}).status_code == 409
    assert internal.post(route + "claim", json=envelope, headers={"Authorization": "Bearer invalid"}).status_code == 401
    claim = internal.post(route + "claim", json=envelope)
    claim.raise_for_status()
    proof = claim.json()
    assert internal.post(route + "claim", json=envelope).status_code == 409
    first = internal.post(route + "next", json=proof).json()
    assert first["sections"]
    assert internal.post(route + "complete", json=proof).status_code == 409
    assert internal.post(route + "stage", json=proof | {
        "position": first["position"], "windows": [[0, 0, 50000]],
    }).status_code == 400
    staged = internal.post(route + "stage", json=proof | {
        "position": first["position"], "windows": chunk(first["sections"]),
    })
    assert staged.status_code == 204
    assert sql("SELECT count(*) FROM pams.kb_chunk WHERE org_id=1 AND source_id=101") == "1"
    if report_failure is None:
        sql(f"UPDATE pams.kb_index_job SET lease_until=clock_timestamp()-interval '1 second' WHERE id='{job}'")
    else:
        report_failure(job, proof["lease_token"])
        assert sql("SELECT active_version FROM pams.kb_index_revision WHERE org_id=1") == baseline_version
    assert internal.post(route + "stage", json=proof | {"position": first["position"], "windows": []}).status_code == 409

    retry = asyncio.run(delivery())
    assert retry["dispatch_version"] == 2
    claim = internal.post(route + "claim", json=retry)
    claim.raise_for_status()
    proof = claim.json()
    while (page := internal.post(route + "next", json=proof)).status_code == 200:
        part = page.json()
        assert internal.post(route + "stage", json=proof | {
            "position": part["position"], "windows": chunk(part["sections"]),
        }).status_code == 204
    assert page.status_code == 204
    sql("UPDATE pams.kb_document SET body=body || ' 补录人需保留原始记录。' WHERE id=101")
    public.post("kb/reindex").raise_for_status()
    assert internal.post(route + "complete", json=proof).json() == {"activated": False}
    updated_version = sql("SELECT active_version FROM pams.kb_index_revision WHERE org_id=1")
    assert updated_version and updated_version != baseline_version

    start_worker()
    wait(lambda: sql(f"SELECT status FROM pams.kb_index_job WHERE id='{job}'") == "SUCCESS", timeout=40)
    assert sql(f"SELECT attempt FROM pams.kb_index_job WHERE id='{job}'") == "3"
    assert sql("SELECT content FROM pams.kb_chunk WHERE org_id=9001") == "其他组织的原始索引"
    assert sql("SELECT count(*) || ':' || max(length(content)) FROM pams.kb_chunk WHERE source_id=108") == "3:500"
    assert sql("""
        SELECT min(as_of)::text FROM pams.kb_chunk
        WHERE org_id=1 AND source_type='snapshot' AND source_id=210
        """) == "2026-11-29 09:17:31"
    assert sql(f"SELECT count(*) FROM pams.kb_index_document WHERE job_id='{job}'") == "0"
    state = public.get("kb/reindex/jobs/latest").json()["data"][0]
    assert state == {"jobId": job, "status": "SUCCESS", "attempt": 3, "activeVersion": job}
    assert internal.post(route + "complete", json={"lease_token": str(uuid4())}).status_code == 409

    public.put("kb/documents/108", json={
        "title": "图书流转", "body": "𠮷木图书尚可借阅" * 120,
    }).raise_for_status()
    assert gate.with_suffix(".chunks").exists()
    assert sql("SELECT count(*) || ':' || max(length(content)) FROM pams.kb_chunk WHERE source_id=108") == "3:500"
    assert "补录人需保留原始记录" in sql(
        "SELECT content FROM pams.kb_chunk WHERE org_id=1 AND source_id=101")
    cited_stream = submit("志愿时长 补录时间？", mode="kb")["streamId"]
    frame = public.get(f"agent/streams/{cited_stream}/events").text
    assert "event:MESSAGE_DONE" in frame and "event:MESSAGE_DELTA" not in frame
    assert '"sourceId":101' in frame and "fixture:never-granted" not in frame
    assert all(gate.with_suffix("." + operation).exists() for operation in ("terms", "rank", "citations"))
    python = recall(sql, submit, wait)
    print(f"中文固定查询集 Recall@5 python_local={baseline:.3f} python_remote={python:.3f}")
    assert python >= baseline * 0.95

    gate.touch()
    try:
        revoked = submit("安全培训 需要签到吗？", mode="kb")["streamId"]
        wait(lambda: gate.with_suffix(".entered").exists(), timeout=5)
        sql("UPDATE pams.kb_document SET required_permission='fixture:never-granted' WHERE id=105")
    finally:
        gate.unlink(missing_ok=True)
    assert wait(lambda: sql(
        f"SELECT skip_reason FROM pams.kb_retrieval_log WHERE stream_id='{revoked}'"
    )) == "access_changed"
    frames = public.get(f"agent/streams/{revoked}/events").text
    assert "event:MESSAGE_DONE" in frames and "event:MESSAGE_DELTA" not in frames
    assert '"sourceId":105' not in frames and "二维码签到" not in frames

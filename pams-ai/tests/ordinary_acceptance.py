"""Ordinary chat acceptance against an isolated database and a synthetic model."""

import json
from uuid import uuid4


def verify_stream(public, submit, wait, dbjob, unblock, *, cancel):
    unblock.clear()
    job = submit("流式正文夹具")
    route = f"agent/streams/{job['streamId']}"

    def events():
        return public.get(route).raise_for_status().json()["data"]["events"]

    try:
        prefix = wait(lambda: (items := events()) and items[-1]["type"] == "MESSAGE_DELTA" and items, timeout=12)
        assert prefix[-1]["payload"]["text"] == "第一段"
        assert dbjob(job["requestId"])["status"] == "RUNNING"
        if cancel:
            assert public.post(f"agent/requests/{job['requestId']}/abort").json()["data"]["aborted"]
    finally:
        unblock.set()
    expected = "CANCELLED" if cancel else "SUCCESS"
    wait(lambda: dbjob(job["requestId"])["status"] == expected, timeout=25)
    cursor = prefix[-1]["seq"]
    resumed = public.get(route + "/events", headers={"Last-Event-ID": str(cursor)}).raise_for_status().text
    tail = [json.loads(line[5:]) for line in resumed.splitlines() if line.startswith("data:") and line != "data:{}"]
    assert [item["seq"] for item in tail] == list(range(cursor + 1, cursor + len(tail) + 1))
    assert events() == prefix + tail
    if cancel:
        assert not any(item["type"] in ("MESSAGE_DELTA", "MESSAGE_DONE") for item in tail)
    else:
        text = "".join(e["payload"]["text"] for e in prefix + tail if e["type"] == "MESSAGE_DELTA")
        assert text == "第一段" + "资料已核对。" * 6 + "联系 138****5678，结束。"
        assert "13812345678" not in resumed and tail[-1]["type"] == "MESSAGE_DONE"


def verify_preferences(public, submit, wait, dbjob, captures):
    for command, expected in [("记住：风格=偏好甲", "偏好甲"), ("记住：风格=偏好乙", "偏好乙"), ("忘记：风格", None)]:
        start = len(captures)
        result = public.post("agent/chat", json={
            "requestId": uuid4().hex, "mode": "readonly", "message": command, "collab": False,
        }, timeout=20).raise_for_status().json()["data"]
        assert "已保存" in result["reply"] or "已忘记" in result["reply"]
        assert len(captures) == start
        job = submit("查询我的活动")
        wait(lambda job=job: dbjob(job["requestId"])["status"] == "SUCCESS")
        wire = json.dumps(captures[start:], ensure_ascii=False)
        for value in ("偏好甲", "偏好乙"):
            assert (value in wire) == (value == expected)


def verify_worker(public, sql, uid, tmp_path, submit, wait, dbjob, model_requests, unblock):
    sync_id = uuid4().hex
    sync_body = {"requestId": sync_id, "mode": "readonly", "message": "同步查询活动"}
    sync = public.post("agent/chat", json=sync_body, timeout=30).json()["data"]
    assert sync["requestId"] == sync_id and sync["provider"] == "python" and sync["messageId"]
    assert "137****5678" in sync["reply"] and sync["executionState"] == "SUCCESS"
    assert public.post("agent/chat", json=sync_body).json()["code"] == 409

    unblock.clear()
    count = len(model_requests)
    corrected = submit("普通对话补充夹具", mode="standard")["requestId"]
    try:
        wait(lambda: len(model_requests) >= count + 2, timeout=20)
        instruction = {"inputId": uuid4().hex, "text": "只需回答，不要创建活动 13812345678"}
        for _ in range(2):
            response = public.post(f"agent/requests/{corrected}/instructions", json=instruction)
            assert response.json()["data"]["position"] == 1
    finally:
        unblock.set()
    wait(lambda: dbjob(corrected)["status"] == "SUCCESS", timeout=25)
    state = public.get(f"agent/requests/{corrected}").json()["data"]
    assert state["instructionsConsumed"] == 1 and state["actions"] == []
    assert state["message"]["content"] == "已按补充要求回答"
    assert "13812345678" not in json.dumps(model_requests[count:])

    unblock.clear()
    try:
        body = {"message": "暂停模型夹具，创建活动", "mode": "standard", "collab": False,
                "requestId": uuid4().hex}
        pending = public.post("agent/chat", json=body, timeout=12).json()
        assert pending["code"] == 202 and pending["data"]["requestId"] == body["requestId"]
        assert public.post("agent/chat", json=body).json()["code"] == 409
    finally:
        unblock.set()
    request_id = body["requestId"]
    wait(lambda: dbjob(request_id)["status"] == "WAITING_CONFIRM", timeout=25)
    recovered = public.get(f"agent/requests/{request_id}").json()["data"]
    assert recovered["streamId"] == pending["data"]["streamId"]
    plan = recovered["message"]["plan"]
    for _ in range(2):
        confirmation = public.post(f"agent/tasks/{plan['planId']}/confirm", json={
            "mode": "standard", "confirmToken": plan["confirmToken"],
        }).raise_for_status().json()["data"]
        assert confirmation["status"] == "SUCCESS"
    assert sql("SELECT count(*) FROM pams.activity WHERE name = 'Python 确认活动'") == "1"
    wait(lambda: dbjob(confirmation["continuation"]["requestId"])["status"] == "SUCCESS")

    attachment = tmp_path / "uploads" / "ordinary.txt"
    attachment.parent.mkdir(exist_ok=True)
    attachment.write_text("合成材料" * 620 + "续读末页", encoding="utf-8")
    material = sql(f"""
        WITH source AS (
            INSERT INTO pams.file_record(filename,stored_name,path,biz_type,uploader_id,org_id)
            VALUES ('ordinary.txt','ordinary.txt','ordinary.txt','OTHER',{uid},1) RETURNING id
        )
        INSERT INTO pams.material(name,biz_type,file_id,uploader_id,org_id)
        SELECT '普通对话材料','OTHER',id,{uid},1 FROM source RETURNING id
        """)
    return material


def compare_engine(engine, public, submit, wait, dbjob, model_requests, unblock, material, worker_grpc):
    model_requests.clear()
    for question in ("同步查询活动", "瞬时超时夹具", f"附件续读夹具#{material}"):
        if question.startswith("附件") and not worker_grpc:
            continue
        accepted = submit(question)
        rid = accepted["requestId"]
        assert bool(dbjob(rid)) == (engine == "python")

        def finished(request_id=rid):
            snapshot = public.get(f"agent/requests/{request_id}").json()["data"]
            return snapshot if snapshot["status"] == "SUCCESS" else None

        answer = wait(finished, timeout=25)["message"]["content"]
        if question.startswith("附件"):
            wire = json.dumps(model_requests, ensure_ascii=False)
            assert "续读末页" in wire and "readMaterialDocument" in wire
        assert ("已核对续读末页" if question.startswith("附件") else "模型夹具完成") in answer
    unblock.clear()
    try:
        previous = len(model_requests)
        rid = submit("普通取消夹具")["requestId"]
        wait(lambda: len(model_requests) > previous)
        assert public.post(f"agent/requests/{rid}/abort").json()["data"]["aborted"]
    finally:
        unblock.set()
    wait(lambda: public.get(f"agent/requests/{rid}").json()["data"]["status"] == "CANCELLED")
    # Compare the preview only. The Worker test already committed the business action once.
    preview = submit("普通预览夹具，创建活动", mode="standard")["requestId"]
    assert bool(dbjob(preview)) == (engine == "python")
    plan = wait(lambda: (public.get(f"agent/requests/{preview}").json()["data"].get("message") or {}).get("plan"),
                timeout=15)
    assert plan["planId"] and plan["confirmToken"]

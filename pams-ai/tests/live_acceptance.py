"""Opt-in provider acceptance with a disposable organization and synthetic records."""

import json
from urllib.parse import urlsplit


def live_config(path):
    values = {}
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        key, _, value = line.partition("=")
        if key.strip().startswith("PAMS_AGENT_"):
            values[key.strip()] = value.strip().strip("\"'")
    fields = {"MODEL": "modelId", "PROTOCOL": "protocol", "API_KEY": "apiKey", "BASE_URL": "baseUrl"}
    missing = [key for key in fields if not values.get("PAMS_AGENT_" + key)]
    if missing:
        raise ValueError("Missing PAMS_AGENT_ settings: " + ", ".join(missing))
    config = {field: values["PAMS_AGENT_" + key] for key, field in fields.items()}
    endpoint = urlsplit(config["baseUrl"])
    if endpoint.scheme != "https" or not endpoint.hostname or endpoint.username or endpoint.query or endpoint.fragment:
        raise ValueError("Expected an HTTPS provider API root")
    if config["protocol"] not in {"openai_chat_completions", "openai_responses"}:
        raise ValueError("Unsupported PAMS_AGENT_PROTOCOL")
    return dict(config, displayName="Staging")


def verify_staging(public, sql, submit, wait, dbjob, config, advance):
    def post(path, payload):
        result = public.post("agent/providers" + path, json=payload, timeout=100).raise_for_status().json()
        if result["code"] != 200:
            raise AssertionError(f"Provider setup failed at {path}: {result['code']}")
        return result["data"]

    config = dict(config, summaryEnabled=False, contextWindowTokens=128000)
    test = post("/test", config)
    if not test["success"]:
        raise AssertionError("Provider failed connection, streaming or tool round trip")
    provider = post("", dict(config, testTicket=test["ticket"]))
    defaults = public.get("agent/providers").raise_for_status().json()["data"]
    post(f"/{provider['id']}/activate", {"version": provider["version"], "defaultVersion": defaults["defaultVersion"]})
    assert provider["modelId"] == config["modelId"] and provider["testStatus"] == "PASSED"
    sql("""
        INSERT INTO pams.activity(id,name,start_date,org_id) VALUES (51001,'预发样例活动','2026-09-14',1);
        INSERT INTO pams.kb_document(id,title,body,org_id) VALUES (101,'志愿时长','志愿时长补录的预发时限是七天。',1);
        INSERT INTO pams.kb_chunk(source_type,source_id,source_key,seq,content,org_id)
        VALUES ('manual',101,'manual:101',0,'志愿时长补录的预发时限是七天。',1)
        """)

    def check(accepted, expected="SUCCESS"):
        rid = accepted["requestId"]
        row = wait(lambda: (j := dbjob(rid)) and j["status"] not in ("QUEUED", "RUNNING") and j, timeout=150)
        assert row["status"] == expected and row["engine"] == "MODEL"
        assert 0 < row["model_calls"] <= 12 and row["tool_calls"] <= 8
        assert sql(f"""SELECT count(*) FROM pams.agent_python_job WHERE request_id='{rid}'
                       AND provider_id={provider['id']} AND provider_version={provider['version']}""") == "1"
        route = f"agent/streams/{row['stream_id']}"
        def finished_events():
            events = public.get(route).raise_for_status().json()["data"]["events"]
            return events if events and events[-1]["type"] == "MESSAGE_DONE" else None

        events = wait(finished_events, timeout=10)
        assert [item["seq"] for item in events] == list(range(1, len(events) + 1))
        replay = public.get(route + "/events", headers={"Last-Event-ID": str(events[0]["seq"])}).raise_for_status()
        tail = [json.loads(line[5:]) for line in replay.text.splitlines() if line.startswith("data:") and line != "data:{}"]
        assert tail == events[1:]
        return row

    read = check(submit("请调用 queryActivityOverview 查询活动概况，简要总结结果。",
                        refs=[{"type": "activity", "id": 51001}]))
    assert read["tool_calls"] > 0
    advance("KB")
    kb = check(submit("志愿时长补录的预发时限是几天？请用天数回答并标注来源。", mode="kb"))
    assert kb["tool_calls"] == 0
    answer = sql(f"""SELECT json_build_object(
                       'source', citations_json->0->>'sourceId',
                       'days', content ~ '(^|[^0-9.零一二三四五六七八九十百千万点])(七|7)[[:space:]]*天')
                   FROM pams.agent_message WHERE stream_id='{kb["stream_id"]}' AND role='ASSISTANT'""")
    evidence = json.loads(answer)
    assert evidence["source"] == "101", evidence
    assert evidence["days"], evidence

    advance("WRITE")
    preview = check(submit("请创建活动，活动名称为“Python 确认活动”，开始日期为 2030-12-10，请生成确认清单。",
                           mode="standard"), "WAITING_CONFIRM")
    count = "SELECT count(*) FROM pams.activity WHERE name='Python 确认活动'"
    assert sql(count) == "0"
    path = f"agent/tasks/{preview['action_id']}"
    plan = public.get(path).raise_for_status().json()["data"]["plan"]
    for _ in range(2):
        receipt = public.post(path + "/confirm", json={
            "mode": "standard", "confirmToken": plan["confirmToken"],
        }).raise_for_status().json()["data"]
        assert receipt["status"] == "SUCCESS"
    assert sql(count) == "1"
    assert sql("SELECT count(*) FROM pams.activity WHERE name='Python 确认活动' AND start_date='2030-12-10'") == "1"
    check(receipt["continuation"])

    advance("COLLAB")
    collab = submit(
        "预发联合演练（测试标签）：请查询已有活动“预发样例活动”（ID 51001，2026-09-14）的概况。"
        "参考查询结果，为30名学生在校内教室策划一场60分钟的志愿服务培训，预算为零。"
        "仅输出文字建议，未指定的细节可自行假设并标明，不创建或修改数据。",
        mode="standard", collab=True,
    )
    stream = collab["streamId"]
    assert not dbjob(collab["requestId"])
    status = wait(lambda: sql(f"""SELECT status FROM pams.agent_run WHERE stream_id='{stream}'
                                  AND (finished_at IS NOT NULL OR status IN ('WAITING_INPUT','WAITING_CONFIRM'))"""), timeout=180)
    assert status == "SUCCESS"
    assert sql(f"""SELECT blackboard_json->>'pythonScheduled' FROM pams.agent_run WHERE stream_id='{stream}'""") == "true"
    assert sql(f"""SELECT count(*) FROM pams.agent_provider_task_usage WHERE stream_id='{stream}'
                   AND config_id={provider['id']} AND config_version={provider['version']}""") == "1"
    assert sql("SELECT count(*) FROM pams.activity") == "2"
    return {
        "model": provider["modelId"], "protocol": provider["protocol"], "providerVersion": provider["version"],
        "connectionMs": test["durationMs"], "confirmedActivities": 1, "collaboration": status,
        "readToolCalls": read["tool_calls"], "knowledgeSource": 101,
    }

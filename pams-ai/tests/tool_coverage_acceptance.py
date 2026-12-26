"""Worker write coverage against a disposable tenant, never a live workspace."""

import json

from scheduling_acceptance import SPREADSHEET, workbook

PERMISSIONS = "'member:manage','seat:edit','article:create','schedule:generate','quality:activity_add','notice:publish'"


def verify_tools(public, sql, uid, submit, wait, dbjob, records):
    sql(f"""
        INSERT INTO pams.sys_department(id,name,org_id) VALUES (51001,'工具验收组',1);
        INSERT INTO pams.member_session(id,name,org_id) VALUES (51001,'工具验收届',1);
        INSERT INTO pams.activity(id,name,start_date,org_id) VALUES (51001,'工具验收活动','2026-09-14',1);
        INSERT INTO pams.seat_layout(id,name,rows,cols,is_template,org_id) VALUES (51001,'验收模板',2,3,1,1);
        UPDATE pams.sys_user SET dept_id=51001,real_name='志愿乙' WHERE id={uid};
        INSERT INTO pams.signin(activity_id,person_id,name,sign_time,org_id)
            VALUES (51001,{uid},'志愿乙',CURRENT_TIMESTAMP,1),(51001,NULL,'未核验',CURRENT_TIMESTAMP,1);
        DELETE FROM pams.schedule_config WHERE org_id=1;
        INSERT INTO pams.schedule_config(period,label,start_time,end_time,org_id) VALUES (1,'第一节','09:00','10:00',1);
    """)
    upload = public.post("course-schedules/import", data={"deptId": 51001, "semester": "2025-2026-2", "maxWeek": 4},
                         files={"files": ("志愿乙-班级课表.xlsx", workbook(""), SPREADSHEET)})
    assert upload.raise_for_status().json()["data"]["published"], upload.text
    cases = {
        "createMember": ({"name": "测试成员", "sessionId": 51001, "deptId": 51001, "studentNo": "WORKER-A"},
                         "member WHERE org_id=1 AND session_id=51001 AND student_no='WORKER-A'"),
        "createSeatLayout": ({"activityId": 51001, "templateId": 51001},
                             "seat_layout WHERE org_id=1 AND activity_id=51001 AND rows=2 AND cols=3"),
        "draftArticleFromActivity": ({"activityId": 51001},
                                     f"article WHERE org_id=1 AND activity_id=51001 AND author_id={uid} AND status='DRAFT'"),
        "generateActivitySchedule": ({"activityId": 51001, "deptIds": [51001], "semester": "2025-2026-2",
                                      "semesterStartDate": "2026-09-07", "startDate": "2026-09-14", "endDate": "2026-09-14", "startTime": "09:00",
                                      "endTime": "10:00", "peoplePerSlot": 1},
                                     "schedule WHERE org_id=1 AND activity_id=51001 AND status='DRAFT'"),
        "previewCreditBatch": ({"activityId": 51001, "credit": 0.5},
                               f"credit_record WHERE org_id=1 AND user_id={uid} AND activity_id=51001 AND credit=0.5"),
        "publishAnnouncement": ({"title": "验收公告", "content": "仅在隔离组织中发布。"},
                                f"announcement WHERE org_id=1 AND publisher_id={uid} AND title='验收公告'"),
    }

    def permissions(grant):
        role = f"(SELECT role_id FROM pams.sys_user WHERE id={uid})"
        if grant:
            sql(f"""INSERT INTO pams.role_grant(org_id,role_id,permission_id,scope_type)
                    SELECT 1,{role},id,'ORG' FROM pams.permission WHERE code IN ({PERMISSIONS})""")
        else:
            sql(f"""DELETE FROM pams.role_grant WHERE role_id={role}
                    AND permission_id IN (SELECT id FROM pams.permission WHERE code IN ({PERMISSIONS}))""")
        sql("UPDATE pams.organization SET authz_version=authz_version+1 WHERE id=1")

    def run(name, args, expected="WAITING_CONFIRM", mode="standard"):
        start = len(records)
        message = "工具覆盖夹具" + json.dumps([name, args], ensure_ascii=False)
        rid = submit(message, mode=mode)["requestId"]
        job = wait(lambda: (row := dbjob(rid))["status"] not in {"QUEUED", "RUNNING"} and row)
        calls = [body for _, body, _ in records[start:] if body.get("tools")]
        menu = {tool["name"] for tool in calls[0]["tools"]} if calls else set()
        assert job["status"] == expected, (name, job["status"], menu, calls[-1]["input"][-1] if calls else None)
        assert "supplyTaskInput" not in menu
        if expected == "SUCCESS":
            return menu
        action = job["action_id"]
        assert action and job["lease_until"] is None and name in menu
        plan = public.get(f"agent/tasks/{action}").raise_for_status().json()["data"]["plan"]
        return action, plan["confirmToken"]

    def confirm(pair):
        action, token = pair
        return public.post(f"agent/tasks/{action}/confirm", json={"mode": "standard", "confirmToken": token})

    permissions(False)
    denied = run("createMember", {}, "SUCCESS")
    assert denied and cases.keys().isdisjoint(denied)
    permissions(True)
    readonly = run("createMember", {}, "SUCCESS", "readonly")
    assert readonly and cases.keys().isdisjoint(readonly)
    pending = {name: run(name, args) for name, (args, _) in cases.items()}
    pending_form = submit("创建活动，缺日期，请准备表单", mode="standard")["requestId"]
    form = wait(lambda: (row := dbjob(pending_form))["status"] == "WAITING_INPUT" and row)
    permissions(False)
    denied_input = public.post(f"agent/tasks/{form['action_id']}/input", json={
        "mode": "standard", "values": {"startDate": "2026-12-10"},
    })
    assert denied_input.status_code == 403
    for name, pair in pending.items():
        assert confirm(pair).status_code == 403, name
        assert sql(f"SELECT count(*) FROM pams.{cases[name][1]}") == "0"
    permissions(True)
    for name, (args, table) in cases.items():
        pair = run(name, args)
        assert sql(f"SELECT count(*) FROM pams.{table}") == "0"
        response = confirm(pair)
        assert response.status_code == 200 and response.json().get("data"), (name, response.status_code, response.text)
        first = response.json()["data"]
        assert first["status"] == "SUCCESS", (name, first.get("result"))
        again = confirm(pair).raise_for_status().json()["data"]
        assert again["status"] == "SUCCESS" and first["continuation"] == again["continuation"]
        wait(lambda first=first: dbjob(first["continuation"]["requestId"])["status"] == "SUCCESS")
        assert sql(f"SELECT count(*) FROM pams.{table}") == "1", name
        assert sql(f"""SELECT count(*) FROM pams.agent_business_operation WHERE org_id=1 AND user_id={uid}
                       AND id='task-{pair[0]}' AND kind='{name}' AND result_json::jsonb->>'status'='SUCCESS'""") == "1"
    assert sql("SELECT count(*) FROM pams.credit_record WHERE activity_id=51001") == "1"
    assert sql("SELECT count(*) FROM pams.schedule WHERE activity_id=51001 AND status='PUBLISHED'") == "0"
    assert "previewCreditBatch" in run("previewCreditBatch", cases["previewCreditBatch"][0], "SUCCESS")
    assert "createMember" in run("createMember", cases["createMember"][0], "SUCCESS")
    assert "draftArticleFromActivity" in run("draftArticleFromActivity", {"activityId": 51001, "authorId": uid+1}, "SUCCESS")
    assert "createSeatLayout" in run("createSeatLayout", {"activityId": 51001, "templateId": 99999}, "SUCCESS")
    rid = submit("创建活动，缺日期，请准备表单", mode="standard")["requestId"]
    job = wait(lambda: (row := dbjob(rid))["status"] == "WAITING_INPUT" and row)
    action = job["action_id"]
    result = public.post(f"agent/tasks/{action}/input", json={
        "mode": "standard", "values": {"startDate": "2026-12-10"},
    }).raise_for_status().json()["data"]
    updated = dbjob(rid)
    assert updated["id"] == job["id"] and updated["action_id"] == action and updated["status"] == "WAITING_CONFIRM"
    pair = action, result["plan"]["confirmToken"]
    resume = confirm(pair).raise_for_status().json()["data"]["continuation"]
    assert confirm(pair).raise_for_status().json()["data"]["continuation"] == resume
    wait(lambda: dbjob(resume["requestId"])["status"] == "SUCCESS")
    assert sql("SELECT count(*) FROM pams.activity WHERE name='Python 确认活动'") == "1"

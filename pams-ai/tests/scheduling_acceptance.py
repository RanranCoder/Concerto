import io
import re
import zipfile
from concurrent.futures import ThreadPoolExecutor
from xml.sax.saxutils import escape

SPREADSHEET = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"


def workbook(lesson):
    """Minimal synthetic timetable containing the production worksheet headings."""
    schemas = "http://schemas.openxmlformats.org"
    frames = []
    for row, cells in enumerate([["节次", "周一", "周二", "周三", "周四", "周五"], ["1", lesson]], 1):
        formatted = "".join(f'<c r="{chr(65 + i)}{row}" t="inlineStr"><is><t>{escape(value)}</t></is></c>'
                            for i, value in enumerate(cells))
        frames.append(f'<row r="{row}">{formatted}</row>')
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w", compression=zipfile.ZIP_DEFLATED) as book:
        book.writestr("[Content_Types].xml", f'<Types xmlns="{schemas}/package/2006/content-types">'
                      '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
                      f'<Override PartName="/xl/workbook.xml" ContentType="{SPREADSHEET}.main+xml"/>'
                      '<Override PartName="/xl/worksheets/sheet1.xml" '
                      'ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>')
        book.writestr("_rels/.rels", f'<Relationships xmlns="{schemas}/package/2006/relationships">'
                      f'<Relationship Id="rId1" Type="{schemas}/officeDocument/2006/relationships/officeDocument" '
                      'Target="xl/workbook.xml"/></Relationships>')
        book.writestr("xl/workbook.xml", f'<workbook xmlns="{schemas}/spreadsheetml/2006/main" '
                      f'xmlns:r="{schemas}/officeDocument/2006/relationships"><sheets>'
                      '<sheet name="2025-2026-2" sheetId="1" r:id="rId1"/></sheets></workbook>')
        book.writestr("xl/_rels/workbook.xml.rels", f'<Relationships xmlns="{schemas}/package/2006/relationships">'
                      f'<Relationship Id="rId1" Type="{schemas}/officeDocument/2006/relationships/worksheet" '
                      'Target="worksheets/sheet1.xml"/></Relationships>')
        book.writestr("xl/worksheets/sheet1.xml", f'<worksheet xmlns="{schemas}/spreadsheetml/2006/main">'
                      f'<sheetData>{"".join(frames)}</sheetData></worksheet>')
    return data.getvalue()


def verify_scheduling(public, sql, actor, wait, gate, measure_preview, use_grpc):
    department = 51001
    activity = 51001
    sql(f"""
        INSERT INTO pams.sys_department(id,name,org_id) VALUES ({department},'排班验收组',1);
        INSERT INTO pams.activity(id,name,org_id) VALUES ({activity},'3E 阶段排班验收',1);
        INSERT INTO pams.sys_user(id, username, password, real_name, role_id, dept_id, org_id)
        SELECT v.id,v.username,'unused',v.name,u.role_id,{department},1
        FROM pams.sys_user u CROSS JOIN (VALUES
             (51001,'fixture_a','同名甲'), (51002,'fixture_b','同名甲'), (51003,'fixture_c','志愿乙')) v(id,username,name)
        WHERE u.id={actor};
        DELETE FROM pams.schedule_config WHERE org_id=1;
        INSERT INTO pams.schedule_config(period,label,start_time,end_time,org_id) VALUES
            (1,'时段一','09:00','10:00',1),(2,'时段二','09:30','11:00',1)
        """)
    upload = {"deptId": department, "semester": "2025-2026-2", "maxWeek": 4}
    files = [
        ("files", ("同名甲-班级课表.xlsx", workbook(""), SPREADSHEET)),
        ("files", ("志愿乙-班级课表.xlsx", workbook("合成课程(1-3 单)[1,2]"), SPREADSHEET)),
    ]
    import_route = "course-schedules/import"
    partial = public.post(import_route, data=upload, files=[*files, ("files", ("坏文件.txt", b"invalid"))])
    partial.raise_for_status()
    assert partial.json()["data"]["successCount"] == 2 and not partial.json()["data"]["published"]
    assert sql(f"SELECT count(*) FROM pams.no_class_schedule WHERE dept_id={department}") == "0"

    result = public.post(import_route, data=upload, files=files)
    result.raise_for_status()
    imported = result.json()["data"]
    assert imported["published"] and imported["successCount"] == 2
    assert gate.with_suffix(".availability").exists()
    week_cells = imported["rows"][0]["days"]["1"]
    assert {cell["name"]: cell["freeWeeks"] for cell in week_cells}["志愿乙"] == "2-4 双"
    assert sql(f"SELECT count(*) FROM pams.no_class_schedule WHERE dept_id={department}") == "1"
    assert public.post(import_route, data=upload, files=[files[0], ("files", ("坏文件.txt", b"invalid"))]).status_code == 200
    assert "志愿乙" in sql(f"SELECT grid_json FROM pams.no_class_schedule WHERE dept_id={department}")

    request = {"activityId": activity, "deptIds": [department], "startDate": "2026-09-14",
               "endDate": "2026-09-14", "startTime": "09:00", "endTime": "11:00", "peoplePerSlot": 1,
               "semester": upload["semester"], "semesterStartDate": "2026-09-07"}
    route = "activity-schedules/generate/"

    def preview(req):
        response = public.post(route + "preview", json=req)
        response.raise_for_status()
        return response.json()["data"]

    shown = preview(request)
    day = shown["days"][0]
    assert re.fullmatch(r"[a-f0-9]{64}", day["inputVersion"])
    assert shown["draftCount"] == 1
    assert gate.with_suffix(".activity").exists()
    assert day["slots"][0]["persons"] == [{"name": "志愿乙", "userId": 51003}]
    assert day["slots"][0]["unboundNames"] == ["同名甲"]
    assert day["slots"][1]["count"] == 0 and "EXISTING_SHIFT" in day["slots"][1]["unassignedReasons"]
    odd = preview(request | {"startDate": "2026-09-07", "endDate": "2026-09-07"})
    assert odd["days"][0]["slots"][0]["count"] == 0
    assert preview(request | {"startDate": "2026-09-19", "endDate": "2026-09-19"})["draftCount"] == 0
    assert public.post(route + "preview", json=request | {"semesterStartDate": "2026-09-08"}).status_code == 400
    if use_grpc:
        completed = gate.with_suffix(".activity")
        completed.unlink()
        gate.with_suffix(".retry").touch()
        assert preview(request) == shown and completed.exists()
        completed.unlink()
        timeout = gate.with_suffix(".timeout")
        timeout.touch()
        try:
            assert preview(request) == shown
            assert not completed.exists()
        finally:
            timeout.unlink()
    measure_preview(request)

    def confirm(data):
        return public.post(route + "confirm", json={"request": request, "fingerprint": data["fingerprint"]})

    gate.touch()
    with ThreadPoolExecutor(max_workers=2) as workers:
        try:
            pending = workers.submit(confirm, shown)
            wait(lambda: gate.with_suffix(".entered").exists(), timeout=5)
            # The organization row must be available while the calculation is in flight.
            sql("SELECT id FROM pams.organization WHERE id=1 FOR UPDATE NOWAIT")
            # Current calendars use the published batch ID as their revision, not created_at.
            replacement = public.post(import_route, data=upload, files=files).raise_for_status().json()["data"]
            assert replacement["published"] and replacement["batchId"] != imported["batchId"]
        finally:
            gate.unlink(missing_ok=True)
        assert pending.result().status_code == 409
        assert sql(f"SELECT count(*) FROM pams.schedule WHERE activity_id={activity}") == "0"
        updated = preview(request)
        assert updated["fingerprint"] != shown["fingerprint"]
        gate.with_suffix(".entered").unlink()
        gate.touch()
        try:
            revoked = workers.submit(confirm, updated)
            wait(lambda: gate.with_suffix(".entered").exists(), timeout=5)
            sql(f"UPDATE pams.sys_user SET status=0 WHERE id={actor}")
            gate.unlink()
            assert revoked.result().status_code == 403
        finally:
            gate.unlink(missing_ok=True)
            sql(f"UPDATE pams.sys_user SET status=1 WHERE id={actor}")
        assert sql(f"SELECT count(*) FROM pams.schedule WHERE activity_id={activity}") == "0"
        outcomes = [workers.submit(confirm, updated), workers.submit(confirm, updated)]
        assert sorted(outcome.result().status_code for outcome in outcomes) == [200, 409]

    shift = sql(f"SELECT id FROM pams.schedule WHERE activity_id={activity}")
    assert sql(f"SELECT user_id FROM pams.schedule_person WHERE schedule_id={shift}") == "51003"
    re_generated = public.post(f"activity-schedules/{shift}/re-generate")
    re_generated.raise_for_status()
    assert re_generated.json()["data"] == 1
    publish = f"activity-schedules/{shift}/publish"
    sql(f"UPDATE pams.no_class_schedule SET grid_json=replace(grid_json,'2-4 双','1-3 单') WHERE dept_id={department}")
    assert public.post(publish).status_code == 400
    assert sql(f"SELECT status FROM pams.schedule WHERE id={shift}") == "DRAFT"
    sql(f"UPDATE pams.no_class_schedule SET grid_json=replace(grid_json,'1-3 单','2-4 双') WHERE dept_id={department}")
    public.post(publish).raise_for_status()
    assert sql(f"SELECT status FROM pams.schedule WHERE id={shift}") == "PUBLISHED"
    assert sql(f"SELECT count(*) FROM pams.attendance WHERE schedule_id={shift} AND person_id=51003") == "1"
    sql("INSERT INTO pams.activity(id,name,org_id) VALUES (51002,'并行活动',1)")
    other = preview(request | {"activityId": 51002})
    assert other["draftCount"] == 0
    assert other["days"][0]["slots"][0]["conflictingNames"] == ["志愿乙"]

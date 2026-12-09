"""Attach downloadable text samples to the demo's existing archive records."""

import argparse
import getpass
import json
from urllib.parse import urlencode, urlsplit
from urllib.request import ProxyHandler, Request, build_opener
from uuid import NAMESPACE_URL, uuid4, uuid5


SAMPLES = (
    ("materials", "志愿服务活动总结", "OTHER",
     "志愿服务活动总结（演示）\n服务内容：校园清洁、便民服务和现场指引。\n"
     "复盘：提前确认各组到场时间，活动结束后汇总志愿时长和反馈。\n"),
    ("materials", "知识竞赛筹备资料", "OTHER",
     "知识竞赛筹备（演示）\n赛前确认：题库、计分规则、参赛名单、签到表。\n"
     "分工：组织部核对名单，宣传部完善预告，秘书处归档活动资料。\n"),
    ("templates", "活动策划书模板", "PLAN",
     "活动策划书（演示模板）\n一、背景与目标\n二、参与对象与地点\n三、活动议程与分工\n"
     "四、预算和物资清单\n五、应急预案\n"),
    ("templates", "会议签到模板", "SIGNIN",
     "会议签到（演示模板）\n会议名称：\n日期：\n地点：\n姓名　部门　到场时间　备注\n"),
)


def attach_samples(base_url, password):
    opener = build_opener(ProxyHandler({}))
    headers = {"Content-Type": "application/json"}

    def request(path, *, method="GET", data=None, content_type="application/json"):
        req = Request(f"{base_url}/api/{path}", data=data, method=method,
                      headers={**headers, "Content-Type": content_type})
        with opener.open(req, timeout=20) as response:
            return response.read()

    def api(path, *, method="GET", data=None):
        body = json.dumps(data).encode() if data is not None else None
        result = json.loads(request(path, method=method, data=body))
        if result["code"] != 200:
            raise RuntimeError(f"{path}: {result.get('message', result['code'])}")
        return result["data"]

    login = api("auth/login", method="POST", data={"username": "admin", "password": password})
    headers["Authorization"] = f"Bearer {login['token']}"
    org = api("orgs/current")
    if org["name"] != "协奏演示组织" or not login["user"].get("isOwner"):
        raise RuntimeError("当前会话须属于协奏演示组织的所有者")

    for collection, name, kind, contents in SAMPLES:
        is_material = collection == "materials"
        rows = api(f"materials?{urlencode({'keyword': name})}")["records"] if is_material else api("templates")
        matches = [row for row in rows if row["name"] == name]
        if len(matches) != 1:
            raise RuntimeError(f"预期恰好一条演示记录：{name}")
        row = matches[0]
        file_id = row.get("fileId")
        if file_id is None:
            boundary = uuid4().hex
            request_id = uuid5(NAMESPACE_URL, f"concerto.demo/{org['id']}/{collection}/{name}")
            prefix = (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{name}.txt"\r\n'
                      "Content-Type: text/plain\r\n\r\n")
            payload = prefix.encode() + contents.encode() + f"\r\n--{boundary}--\r\n".encode()
            query = urlencode({"bizType": kind if is_material else "TEMPLATE", "uploadRequestId": request_id})
            upload = json.loads(request(f"files/upload?{query}", method="POST", data=payload,
                                        content_type=f"multipart/form-data; boundary={boundary}"))
            if upload["code"] != 200:
                raise RuntimeError(f"{name}: {upload.get('message', upload['code'])}")
            file_id = upload["data"]["id"]
            fields = ("name", "bizType", "activityId", "deptId", "tag", "description") if is_material else (
                "name", "category", "description")
            data = {field: row.get(field) for field in fields}
            if is_material and data["description"] == "演示资料条目，尚未上传附件":
                data["description"] = "演示资料，含可下载的文本样例。"
            api(f"{collection}/{row['id']}", method="PUT", data={**data, "fileId": file_id})
            if request(f"files/{file_id}/download") != contents.encode():
                raise RuntimeError(f"{name}: 下载内容与上传内容不一致")
        elif not request(f"files/{file_id}/download"):
            raise RuntimeError(f"{name}: 现有附件为空")
        print(f"{name}：下载验证通过")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base_url", help="部署地址，例如 http://127.0.0.1:3000")
    args = parser.parse_args()
    url = urlsplit(args.base_url)
    if url.scheme not in {"http", "https"} or not url.hostname or url.username or url.query or url.fragment:
        parser.error("请提供 Concerto 站点 URL")
    attach_samples(args.base_url.rstrip("/"), getpass.getpass("演示组织 admin 密码："))

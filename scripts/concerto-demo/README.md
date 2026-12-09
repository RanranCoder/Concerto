# 协奏演示组织数据库

这套数据用于隔离的本地或内网演示，人员、联系方式与业务内容均为虚构。默认使用独立的 `pams_concerto_demo`。部门为主任、宣传部、组织部和秘书处。

演示账号包括 `admin`（主任及组织所有者）、`media`（宣传部负责人）、`org`（组织部负责人）、`secretary`（秘书处负责人）和其他成员 `media01`–`media04`、`org01`–`org04`、`sec01`–`sec04`。本地独立演示库的默认密码为 `123456`，仅限隔离的本地环境。

## 准备和启动 PostgreSQL 演示库

按 PostgreSQL 指引准备空库并执行 `empty-seed` 迁移。先用运行账号和 `postgresql` profile 启动一次后端，完成基础字典初始化，再停止后端。以迁移账号执行完整导入，随后用运行账号启动后端。 [PostgreSQL 迁移指引](../postgresql/README.md)

```bash
psql -X -U pams_migrator -d pams_concerto_demo -f scripts/concerto-demo/postgresql-full.sql
```

完整导入使用单个事务，要求数据库只包含尚未认领的默认组织和基础字典。若内网开发实例使用其他专用空库，先备份，再用 `--set=demo_database=<数据库名>` 显式指定它，并通过环境变量 `CONCERTO_DEMO_PASSWORD_HASH` 提供演示专用强口令的 bcrypt 散列。

已经存在对应演示组织时，用 `postgresql-coverage.sql` 补充数据。该脚本查验组织、所有者及示例活动，重复执行会跳过已有示例。同样可用 `--set=demo_database=<数据库名>` 指定预期的数据库。

演示覆盖活动策划与议程、甘特图、座位、评分和签到、常规与活动排班、考勤、课表与无课表、党务、团务、志愿服务、内容、档案、消息、知识库及灵思对话历史。日期以导入时为基准。灵思评估页的样本为虚构记录。用 `PAMS_AGENT_PROVIDER=stub` 启动后端可离线体验灵思。 [本地开发](../../README.md#本地开发)

后端和站点启动后，可以为两条材料和两条模板上传文本附件。脚本会提示输入演示组织管理员密码，并验证文件可下载。

```bash
python scripts/concerto-demo/attachments.py http://127.0.0.1:3000
```

## 配置内网演示入口

为独立演示组织创建只读体验账号后，将部署配置文件挂载到 Web 容器的 `/usr/share/nginx/html/demo-accounts.json`，以 `application/json` 提供给登录页。`orgName` 须与公开组织列表的全名一致。文件对访问登录页的用户可见，`password` 只填写这些只读体验账号的演示密码。

```json
{
  "orgName": "示例演示组织",
  "password": "替换为演示专用密码",
  "accounts": [
    { "username": "demo_reader", "name": "演示成员", "dept": "综合办公室", "position": "干事", "role": "只读体验" }
  ]
}
```

本地种子库仍可直接使用内置账号。登录页根据当前站点的公开组织列表显示对应的演示入口。

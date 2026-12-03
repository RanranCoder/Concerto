# 协奏演示组织数据库

这套数据用于本地演示，人员、联系方式与业务内容均为虚构。当前独立库为 `pams_concerto_demo`，不替换项目默认的 `pams_db`。部门为主任、宣传部、组织部和秘书处。

演示账号：`admin`（主任及组织所有者）、`media`（宣传部负责人）、`org`（组织部负责人）、`secretary`（秘书处负责人）；其他成员账号为 `media01`–`media04`、`org01`–`org04`、`sec01`–`sec04`。密码均为 `123456`。这是弱口令，仅限隔离的演示环境，禁止用于生产或开放到公网。

## 准备和启动 PostgreSQL 演示库

PostgreSQL 演示使用独立的 `pams_concerto_demo`。按 PostgreSQL 指引准备空库并执行 `empty-seed` 迁移。先用运行账号和 `postgresql` profile 启动一次后端，完成基础字典初始化，再停止后端。以迁移账号导入演示数据，然后用运行账号重新启动。 [PostgreSQL 迁移指引](../postgresql/README.md)

```bash
psql -X -U pams_migrator -d pams_concerto_demo -f scripts/concerto-demo/postgresql.sql
```

SQL 只适用于完成初始化的独立演示库。用指向演示库的 `PAMS_PG_URL` 和运行角色启动后端，设置 `PAMS_AGENT_PROVIDER=stub` 即可离线演示 Agent。前端可按仓库开发说明启动。材料和模板的示例记录只有元数据，演示预览或下载时需先上传附件。 [本地开发](../../README.md#本地开发)

活动、任务和排班的部分日期按导入当天生成，不会随时间自动滚动。可选字段按业务需要留空；系统运行日志、真实投递历史和外部 AI 服务等不会凭空生成，因此并非每张内部表和每个字段均有演示值。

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

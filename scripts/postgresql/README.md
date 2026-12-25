# PostgreSQL 迁移和候选验收

使用 PostgreSQL 18 和当前 Spring Boot 管理的 PostgreSQL JDBC 与 Flyway 模块。V74 建立业务基线，V75 添加中文检索索引，V76 增加存量导入和开写记录，V77 增加通知 RabbitMQ 派发账本，V78 增加 Python Agent 任务和派发表，V79 增加模型执行记录，V80 增加知识库索引重建记录，V81 增加 Agent Worker gRPC 操作回执，V82 为材料附件分级查找增加索引，V83 增加签到用途、身份核验标记和扫描记录唯一键。业务表位于 `pams`，Flyway 历史和初始化模式位于 `pams_flyway`。 [备份和恢复](recovery.md) · [通知 RabbitMQ](../notification-acceptance/rabbitmq.md) · [Python Agent](../../pams-ai/README.md)

V74 保留原平台的业务数据语义。业务数据使用标识列、`jsonb` 和适合字段语义的本地时间或带时区时间戳。文本唯一键使用 ICU 的大小写和重音不敏感比较。

## 准备隔离数据库和角色

用数据库管理员创建独立 UTF-8 空库并运行 `provision.sql`。数据库的 `LC_CTYPE` 须识别汉字。Linux 可用 `C.UTF-8`，Windows 使用本机可用的中文 locale，例如 `Chinese (Simplified)_China.936`。

```bash
psql -X -d concerto_acceptance -f scripts/postgresql/provision.sql
```

按环境分别配置三个登录角色。默认角色名为 `pams_migrator`、`pams_runtime`、`pams_candidate`，可分别用 `-v migrator=...`、`-v runtime=...`、`-v candidate=...` 指定。执行脚本的管理员提供所需的数据库及角色管理权限。使用 `psql` 的 `\password` 为每个角色设置独立密码，再通过环境凭据传给对应进程。

- 迁移角色拥有应用和迁移历史 schema，负责 Flyway 与参考数据初始化。
- 运行角色拥有业务 DML 和序列使用权限，迁移历史权限为只读。
- 候选角色只能读取业务表和迁移历史，并默认使用只读事务。

脚本将 `pg_trgm` 安装到 `pams`。从 1A 的 V74 库升级时，由数据库管理员先执行 `CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA pams`。V75 通过 `show_trgm('组织排班')` 验证字符分类。索引覆盖可见标题及 T1 正文。一至两个汉字在组织、层级和可见性谓词内做子串匹配。 [PostgreSQL pg_trgm](https://www.postgresql.org/docs/18/pgtrgm.html)

在 PostgreSQL 18.3 的五组织、25,000 条合成材料中，清理 GIN 待合并条目后，四字查询「组织排班」使用标题和正文的 GIN 位图扫描，单次 SQL 执行约 0.15 ms。「排班」使用组织索引限定后做子串匹配，单次约 11.1 ms。测试也验证了单字命中、跨组织过滤、权限过滤及 T2 的仅标题匹配。批次 0 的固定查询集和性能基线仍需用于正式的 Recall@5 与延迟对比。

## 执行一次性迁移

在 Linux 部署节点设置 `PAMS_BACKEND_IMAGE` 为候选镜像引用，`PAMS_PG_NETWORK` 为数据库所在的容器网络。向迁移进程注入 `PAMS_PG_MIGRATION_URL`、`PAMS_PG_MIGRATION_USER` 和 `PAMS_PG_MIGRATION_PASSWORD`。迁移入口发送的凭据属于迁移角色。部署任务共用 `PAMS_DEPLOY_LOCK_FILE`，默认路径为 `/var/lock/concerto-deploy.lock`。

```bash
bash scripts/postgresql/migrate.sh
```

验收环境也可以打包后直接调用同一个入口。此方式用于隔离验证，部署节点使用上面的锁定入口。

```bash
mvn -B -pl pams-backend -DskipTests package
java -jar pams-backend/target/pams-backend-1.0.0.jar migrate-postgresql
```

首次迁移在空库写入默认组织、权限和座位模板等参考数据。后续运行升级现有库并保留初始化记录。显式传入 `empty-seed` 时只接受新库和此前按该模式初始化的库。迁移任务持有数据库会话锁，直到 Flyway 校验及首次初始化完成。

## 验证运行角色和只读候选

在隔离验收库中以运行角色执行下列检查。验证写入在一个回滚事务中完成。

```bash
psql -X -U pams_runtime -d concerto_acceptance -f scripts/postgresql/verify-v74.sql
```

向候选进程注入 `PAMS_PG_URL`、`PAMS_PG_USER` 和 `PAMS_PG_PASSWORD`，其中用户为候选只读角色。用独立端口启动候选。

```bash
java -jar pams-backend/target/pams-backend-1.0.0.jar \
  --spring.profiles.active=postgresql-candidate --server.address=127.0.0.1 --server.port=18074
```

在另一个终端检查存活与就绪。

```bash
curl --fail http://127.0.0.1:18074/api/ping
curl --fail http://127.0.0.1:18074/api/ready
```

候选启动时验证只读权限、初始化模式和成功迁移版本。当前发布要求 PostgreSQL 结构 V91，新增专项办理记录、外部回填批次与明细。V90 新增交接批次、推优办理结果、公告催办与待办索引。V89 新增签到用途、课表批次、换班、异议及志愿结算。升级后旧无课表标为未知，须重新导入核对账号后再自动排班。升级前暂停写入、备份，旧版本不可混跑写入。先运行一次性迁移，再启动候选或读写应用。版本检查由 `pams.postgresql.min-schema-version` 和 `pams.postgresql.max-schema-version` 配置。候选关闭 Flyway、业务种子、启动租约续期、后台恢复和定时任务。默认读写运行使用 `postgresql` profile 与运行角色。Windows 开发可填入本机可访问的 `PAMS_PG_URL`、运行角色密码 `PAMS_PG_PASSWORD` 和自定义的 `PAMS_PG_USER`（如有），然后执行 `start.bat`。

## 独立 Compose 环境

配置 `.env.example` 中的 PostgreSQL 项和 JWT 密钥。使用独立项目名启动数据库。

```bash
docker compose -p concerto-pg -f docker-compose.postgresql.yml up -d --wait postgresql
docker compose -p concerto-pg -f docker-compose.postgresql.yml exec -T postgresql \
  psql -X -U postgres -d pams_db < scripts/postgresql/provision.sql
```

设置三个角色密码后，为迁移入口配置 `PAMS_PG_NETWORK=concerto-pg_default` 和已构建的后端镜像。运行一次性迁移，再用 `docker compose -p concerto-pg -f docker-compose.postgresql.yml up -d backend web` 启动读写验证。要在独立项目启动只读候选，在项目环境里设置 `PAMS_PG_PROFILE=postgresql-candidate`、`PAMS_PG_USER=pams_candidate` 和对应的 `PAMS_PG_PASSWORD`。

材料附件分级核对可以使用只读账号运行 [audit-file-sensitivity.sql](audit-file-sensitivity.sql)。脚本列出归档关系与文件分级不符的记录、跨组织引用和孤儿引用。对象 ID 可用于逐条回查，输出不含附件正文、路径或文件名。V82 只创建索引，历史关系由应用在读取时核验。已有库升级前应按上文建立恢复点，并在预发测量索引创建耗时。

## 数据完整性盘点

在 V83 或后续版本的 PostgreSQL 18 快照上，以候选只读角色和一致性快照运行盘点。报告包含表结构的租户默认值、核心表的空或未知归属、业务关系的孤儿与跨组织计数、常见业务键重复组及已删除活动残留班次。脚本只输出元数据和计数。

```bash
PGSERVICE=concerto-audit psql -X -f scripts/postgresql/audit-data-integrity.sql
```

报告中的组织 1 行数用于核对默认值影响。先明确数据来源、真实归属、软删除状态和审计引用，再逐类决定保留、修正或隔离。已删除父记录的历史引用单独保留。匿名签到及未绑定账号的考勤缺少稳定身份键，需人工确认。保留盘点结果、审核决定和恢复点后，再评估按组织的组合外键、必需归属的非空约束，以及有账号的班次成员、考勤复合唯一键。迁移前按相同规则重新核对重复、孤儿和跨租户关系。

## 历史 MySQL V74 数据

使用固定的旧版维护 JAR 将 V74 快照导入独立 PostgreSQL V76 库，再用当前发布升级。完整流程包含版本核对、重跑对账、开写顺序和恢复边界。 [历史导入流程](historical-cutover.md)

### 闭环核对与撤销开关

使用只读候选执行 `psql -XAt -f scripts/postgresql/audit-closure.sql`。默认按组织汇总，仅显式 `-v details=1` 输出风险明细。项目代码为空表示历史项目未知。停用责任人按未完任务、开放班次和未归档未取消活动的策划负责人去重，完整交接仍须核对管理待办。

关联回填参数见 [S0 与 S1 验收记录](../../docs/Concerto-S0-S1验收记录.md)。closure-links.sql 不传 undo 或传 0 时执行回填，只有 1 才撤销，其他值拒绝。回归脚本会写入合成数据，仅在本机将 V86 样本升级至 V91 后新建一次性克隆，配置迁移与只读账号的本地连接凭据，再执行以下命令。

```bash
PGHOST=127.0.0.1 PGDATABASE=pams_acceptance_closure_flags bash scripts/postgresql/test-closure.sh
```

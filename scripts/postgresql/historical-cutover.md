# MySQL V74 历史数据导入

旧版导入器支持 MySQL Flyway V74 到 PostgreSQL V76。用固定的 Git 历史版本构建一次性维护 JAR。当前发布负责将完成导入的 PostgreSQL 库从 V76 升级至当前版本。

## 预检

- 用一致性快照恢复独立的 MySQL V74 源库，保留源服务器标识、停写时间、备份编号、附件快照和 AI 加密密钥版本。确认业务表使用 InnoDB，源账号只有读取数据和元数据的权限。预发优先使用合成或脱敏源库。
- 准备独立 UTF-8 PostgreSQL 18 空库和三种角色。在应用停机时使用迁移角色创建目标结构。源库和目标库使用不同凭据。按部署流程和迁移共用部署锁。 [数据库与角色准备](README.md)
- 用 JDK 21、Maven 和包含历史提交的 Git 检出构建旧版工具。构建目录放在仓库外，报告保存在受控目录。构建输出记录源提交和兼容补丁摘要。补丁根据源库列的真实自增属性识别尚无起步值的列，保留源端已分配的起步值。

```bash
bash scripts/postgresql/build-legacy-import.sh /var/tmp/concerto-legacy-import
legacy_jar=/var/tmp/concerto-legacy-import/pams-backend/target/pams-backend-1.0.0.jar
```

## 导入与复核

向工具进程注入 `PAMS_MYSQL_IMPORT_URL`、`PAMS_MYSQL_IMPORT_USER`、`PAMS_MYSQL_IMPORT_PASSWORD` 和 `PAMS_PG_MIGRATION_URL`、`PAMS_PG_MIGRATION_USER`、`PAMS_PG_MIGRATION_PASSWORD`。一次导入和后续复核使用相同的快照 ID、源库和目标库，报告路径各自独立。下例假定已持有部署锁。

```bash
java -jar "$legacy_jar" migrate-postgresql historical-import
java -jar "$legacy_jar" import-mysql-history "$SNAPSHOT_ID" "$IMPORT_REPORT"
java -jar "$legacy_jar" import-mysql-history "$SNAPSHOT_ID" "$VERIFY_REPORT"
```

两份报告均须为 `PASS`。首次操作为 `IMPORT`，复跑为 `VERIFY`，逐表摘要和 `reconciliationSha256` 一致。检查逐表与分组织的行数、关键状态、延迟和序列起步值。导入器校验两端表、列和主键，在一个 PostgreSQL 事务中提交业务行和导入记录。失败时记录拒绝原因并回滚，修正经审核的源快照后再按报告重试。导入另一个快照时新建目标库。

隔离演练可以从全新 MySQL 库开始。先在回环监听的独立实例建 UTF-8 `concerto_history_fixture` 空库，并设置该库的 `PAMS_MYSQL_FIXTURE_URL`、`PAMS_MYSQL_FIXTURE_USER` 和 `PAMS_MYSQL_FIXTURE_PASSWORD`。在当前仓库根目录运行以下命令。Windows Java 的类路径分隔符使用 `;`。

```bash
repo_root=$PWD
(
  cd /var/tmp/concerto-legacy-import
  jar xf "$legacy_jar" BOOT-INF/lib
  java -cp 'pams-backend/target/classes:BOOT-INF/lib/*' \
    "$repo_root/scripts/postgresql/fixtures/PrepareLegacyMySqlFixture.java"
)
mysql --host=127.0.0.1 --port="$FIXTURE_MYSQL_PORT" --database=concerto_history_fixture \
  --default-character-set=utf8mb4 < scripts/postgresql/fixtures/historical-import-mysql-v74.sql
```

合成数据覆盖两个组织、账号、活动、班次、签到、人工考勤和任务依赖。对账后核对同组织班次关联、签到时间、人工审计及活动与模板的自增起步值。

## 升级、开写与回退

1. 先在导入结果的隔离副本上，用当前发布的迁移入口升级至当前版本。使用候选角色检查实际版本、历史导入状态、组织业务数据、附件和 AI 配置。在这里运行数据完整性盘点。记录验证结果，按备份手册登记数据库、附件与密钥的恢复点。 [备份和恢复](recovery.md)
2. 正式切换时保持应用停机。在目标仍处于 V76 时，使用与对账报告一致的 SHA-256 登记开写。旧版工具的开写校验限定 V76。随后用当前发布的迁移入口升级同一个目标，检查 `historical_import_state.opened_at`、兼容版本及业务关联。通过预发和生产只读验证后，才启动读写应用和后台任务。

   ```bash
   java -jar "$legacy_jar" open-postgresql-writes "$SNAPSHOT_ID" "$RECONCILIATION_SHA256"
   java -jar "$CURRENT_BACKEND_JAR" migrate-postgresql
   ```

3. PostgreSQL 接收业务写入之前，可以停止候选并按已验证的原发布恢复原 MySQL。接收业务写入后，以 PostgreSQL 为权威。应用问题按兼容发布回退，数据问题按已演练的恢复点恢复并对账。切回 MySQL 前，先完成增量回灌和数据库、附件及密钥对账。

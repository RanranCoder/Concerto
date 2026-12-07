# PostgreSQL 备份和恢复

## 基础备份和 WAL

备用主机使用 PostgreSQL 18 客户端，连接使用环境级凭据和 TLS。将基础备份、WAL 和恢复记录放在主机故障后仍可访问的加密存储上。WAL 归档目录按集群分开并提供 POSIX 原子硬链接和持久化语义。

数据库启用 `wal_level=replica`、`archive_mode=on` 和符合 RPO 的 `archive_timeout`。将下例的目录替换为实际归档位置。检查 `pg_stat_archiver`，监控最近成功归档时间、失败数和未归档积压。 [PostgreSQL 连续归档](https://www.postgresql.org/docs/18/continuous-archiving.html)

```conf
archive_command = 'bash /opt/concerto/scripts/postgresql/archive-wal.sh "%p" "%f" "/mnt/concerto-backup/cluster-a/wal"'
```

从备用主机运行基础备份脚本。脚本用 SHA-256 生成 PostgreSQL 备份清单，验证通过后发布目录。 [pg_basebackup](https://www.postgresql.org/docs/18/app-pgbasebackup.html) · [pg_verifybackup](https://www.postgresql.org/docs/18/app-pgverifybackup.html)

```bash
PGSERVICE=concerto-backup bash scripts/postgresql/base-backup.sh base-20261127 /mnt/concerto-backup/cluster-a/base
```

应用暂停写入后，将附件快照及其文件摘要、AI 密钥的恢复版本和本次发布清单登记为工件。基础备份完成后以具备权限的连接建立数据库恢复点，并等待输出的 WAL 段在异机归档中可用。

```bash
PGSERVICE=concerto-maintenance bash scripts/postgresql/create-recovery-point.sh concerto-cutover-20261127 > artifacts/point.json
python scripts/postgresql/record-recovery.py \
  --point artifacts/point.json \
  --backup-manifest /mnt/concerto-backup/cluster-a/base/base-20261127/backup_manifest \
  --archived-segment "$ARCHIVED_RESTORE_POINT_SEGMENT" \
  --attachments-snapshot-id "$ATTACHMENTS_SNAPSHOT_ID" \
  --attachments-manifest artifacts/attachments.json \
  --ai-key-version "$AI_KEY_VERSION" \
  --release-manifest artifacts/release.json \
  --output artifacts/recovery.json
```

已有切换对账报告可通过 `--reconciliation` 关联，并校验报告与同一恢复点的数据库和快照标识。

只记录密钥版本，密钥内容通过原有密钥系统独立保留。将恢复清单保存在受控存储中，演练时使用同一次备份登记的附件快照和密钥版本。

## 备用环境演练

1. 从备用存储取回同一个恢复点的工件。参照上面的记录命令，把 `--point … --output …` 换成 `--verify artifacts/recovery.json`，用恢复环境持有的附件快照编号、密钥版本、发布清单、基础备份清单和 WAL 文件核对。随后运行 `pg_verifybackup` 检查备份内容，再复制到备用实例的空数据目录。附件文件按各自清单核对内容，WAL 连续性以实际回放为准。
2. 保持备用实例应用流量隔离。配置独立监听地址、端口、`restore_command`、恢复清单中的 `recovery_target_name` 以及对应时间线，创建 `recovery.signal` 后启动 PostgreSQL。首轮使用 `recovery_target_action=pause`，核对归档已回放到指定恢复点。 [恢复目标配置](https://www.postgresql.org/docs/18/runtime-config-wal.html)
3. 核对数据、顺序值、最近已提交的业务写入、附件与密钥。用恢复后的应用镜像和配置验证内网 HTTPS、登录、只读业务、附件访问和密钥解密，再验证后台任务恢复。
4. 用故障时间减最近可完整恢复的业务恢复点计算 RPO，用故障时间到核心业务恢复读写计算 RTO。预发目标为 RPO ≤ 15 分钟及 RTO ≤ 2 小时。记录实际数据量、归档等待、恢复耗时和验收结果。

## 迁移失败和交接

发布前在环境的值班记录登记发布、迁移、数据库与附件备份、密钥取回和事故指挥的负责人及替补。备份负责人提供工件位置、保留期、恢复点和清单校验结果。密钥负责人提供可取回的版本编号与访问渠道。发布负责人记录发布包的提交、镜像摘要和当前数据库版本。交接记录只写编号与保管位置。

迁移命令或就绪检查失败时，维持停写和流量隔离，保留原数据库、失败日志、当前 Flyway 版本和发布清单。事故指挥协调迁移人与发布人核对数据库状态，确认上一发布包是否支持该状态及在途消息。应用回退的前置检查见 [发布包说明](../release/README.md)。需要恢复数据库时，先按上述步骤在备用环境恢复并验证，由业务负责人确认恢复点之后可能丢失的写入和附件，再决定是否切换流量。

交接验收由未参与本次迁移的人在隔离环境执行。记录使用的发布清单、恢复点、附件快照和密钥版本，保存验证结果、实测 RPO/RTO、失败阶段与重新开写批准。

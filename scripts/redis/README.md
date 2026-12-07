# 批次 2B Redis 限流与缓存

登录失败按来源与账号的组合共享计数。窗口从首次失败起计五分钟，同一组合累计五次失败后暂停验证，可等到窗口期满或从其他来源正常登录。成功登录结束当前组合的失败窗口。每个来源另外在一分钟内最多提交 120 次登录，超过时返回 HTTP 429。这项预算在账号查询和密码校验前扣减。组织注册按请求来源限额，每分钟最多 20 次进入注册，每小时最多 5 次创建成功。Redis 原子更新计数和过期时间，并预留在途注册名额。只有数据库提交才计入成功额度，回滚释放预留。注册事务限时 60 秒，预留名额 120 秒后过期。

Redis 断连、命令超时或内存拒写时，各 Java 实例继续使用已观察的计数和自己的 Caffeine 窗口。恢复后按已有窗口同步计数，同一实例的本地锁定持续到窗口到期。Redis 中断期间各实例独立计数。若进程在数据库提交和确认预留之间退出，该次成功可能只占用临时名额，随预留一并过期。

PostgreSQL 的 `GET /api/orgs/current` 使用按组织、数据版本和授权版本隔离的展示缓存。请求仍走现有 PostgreSQL 鉴权。提交后的组织或权限变更会使旧版本键失效，Redis 上的旧键在 120 秒内过期。Redis 不可用时复用有效的本地展示数据，缓存缺失时回源，单实例默认允许 8 个并发组织读操作。超出上限返回 HTTP 503。

## 启用和回退

1. 核对 Redis 维护负责人、备份位置和基础设施容量。为每个独立部署环境设置 `PAMS_REDIS_NAMESPACE`、专用 ACL 账号和密码。
2. 使用 Compose 时按 `.env.example` 配置 Redis。服务使用独立持久卷、ACL、内存上限与 `noeviction`，并绑定在 Compose 网络内。外部 Redis 按相同键空间和命令配置 ACL，需要 TLS 时设置 `PAMS_REDIS_TLS=true` 并提供受信证书链。

   ```bash
   docker compose -p concerto-pg -f docker-compose.postgresql.yml --profile redis up -d --wait redis
   ```

3. 在 PostgreSQL 读写实例上设置 `PAMS_REDIS_ENABLED=true`。数据库和 RabbitMQ 保持现有发布的兼容版本。只读候选关闭 Redis 业务接入。
4. 经实际 HTTPS 入口验证注册、登录、组织读取和品牌变更。核对可信代理的来源识别与不同客户端的登录隔离。暂停 Redis 后继续验证核心 API、失败计数和回源限制。恢复 Redis 后核对本地锁定与新组织版本。 [HTTPS 验收](../notification-acceptance/README.md)
5. 回退时以同一发布关闭 `PAMS_REDIS_ENABLED`，重启应用恢复本地限流和 PostgreSQL 读取。应用重启会清除本地限流状态。若恢复了较早的 PostgreSQL 快照，为组织查询重新发布时使用新的 Redis 命名空间，避免旧缓存与恢复后的版本重合。

关注 Redis used_memory、内存拒写、过期键、命中率和应用的 `Redis degraded`、`Redis recovered` 日志。开启 `com.pams.module.org.service.OrgDisplayCache` 的 DEBUG 日志可查看本地缓存命中和缺失数。生产容量指标用独立监控身份采集。

## 隔离验收

使用绑定到回环地址的独立 Redis 7.4 和 PostgreSQL 18。Redis 验收实例使用专用测试容器，不加载生产 ACL，测试会暂停 Redis 命令并临时调低内存上限。PostgreSQL 使用 `pams_acceptance_` 开头的数据库，执行 `empty-seed` 后以运行角色连接。设置 `PAMS_PG_ACCEPTANCE_URL`、`PAMS_PG_ACCEPTANCE_USER`、`PAMS_PG_ACCEPTANCE_PASSWORD` 和 `PAMS_REDIS_ACCEPTANCE_PORT`。

```bash
PAMS_REDIS_ACCEPTANCE=1 mvn -B -pl pams-backend -Dtest=RedisBatchAcceptanceTest test
```

CI 使用独立容器运行同一套验收，覆盖跨实例并发计数、注册失败、满载、超时、恢复、冷缓存回源上限和组织隔离。

# PostgreSQL 通知验收

创建并迁移独立的 PostgreSQL 18 数据库 `pams_acceptance_*`。使用运行账号，设置 `PAMS_PG_ACCEPTANCE_URL` 为纯回环 JDBC URL，例如 `jdbc:postgresql://127.0.0.1:5432/pams_acceptance_notifications`，再注入 `PAMS_PG_ACCEPTANCE_USER` 和 `PAMS_PG_ACCEPTANCE_PASSWORD`。测试覆盖通知策略、SSE、重放、待办、PostgreSQL 租约和考勤并发。 [数据库准备](../postgresql/README.md)

```bash
node scripts/notification-acceptance/run.mjs
```

启用 RabbitMQ 的故障与恢复验收按专项手册执行。 [RabbitMQ 验收](rabbitmq.md)

浏览器用例使用独立 PostgreSQL 演示库和合成的 `teacher`、`staff` 账号。用 `dev` profile 启动刚完成迁移的新库，将 Nginx Web 服务映射到 `127.0.0.1:18086`，并确认该地址的 `/api/ready` 返回 `ready`。在 `pams-web` 目录运行：

```bash
PAMS_NOTIFICATION_ACCEPTANCE_LIVE=1 npm run test:e2e -- e2e/notification-live.spec.ts
```

`concerto-domain.conf` 是部署节点的 HTTPS 反向代理示例。将代理端口与目标环境的 `PAMS_WEB_PORT` 保持一致。 [发布流程](../release/README.md)

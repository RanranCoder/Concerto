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

`concerto-domain.conf` 是部署节点的 HTTPS 反向代理示例。将代理端口与目标环境的 `PAMS_WEB_PORT` 保持一致，并只通过受控入口或本机访问容器 Web 端口。入口用客户端地址、实际协议和原始 Host（含显式端口）重写 `X-Forwarded-For`、`X-Forwarded-Proto`、`X-Forwarded-Host`，清空客户端提供的 `Forwarded` 和其他转发头。核对所有入口均执行这些规则后，在部署环境启用 `PAMS_TRUST_PROXY_HEADERS=true`，并为 HTTPS 部署设置 `PAMS_COOKIE_SECURE=true`。 [发布流程](../release/README.md)

浏览器 REST API 和 SockJS 默认同源。确需额外来源时，在 `PAMS_CORS_ORIGINS` 填写逗号分隔的完整来源（协议、主机和必要的端口），例如 `https://admin.example.org`。上线验证应经过实际 HTTPS 入口，覆盖同源及授权来源、拒绝未授权来源、登录和退出的 Secure Cookie、文件直链、通知与 Agent SSE、SockJS 及登出后的 JWT 吊销。同时从不同客户端来源验证单一来源的登录限制不会影响其他来源同一账号，检查共享出口下的正常登录容量。

# 批次 2A 通知 RabbitMQ 运维与验收

RabbitMQ 派发通知入箱任务。通知事实、冻结受众和派发记录在同一 PostgreSQL 事务中提交。入箱处理继续使用现有收件人可见性检查和唯一键。客户端的 SSE 变更信号继续由 `notification_delivery` 投递账本处理。

## 启动与切换

1. 确认 PostgreSQL 已通过批次 1C 的切库验收。登记中间件维护负责人、备份位置及本次发布清单的镜像 digest、数据库 V77 和消息契约 v1。
2. 在部署锁内执行现有 PostgreSQL 迁移入口。使用 `postgresql-candidate` 和只读角色验证 V77 候选。候选 profile 关闭 RabbitMQ 通知工作进程。
3. 在隔离环境设置 `.env.example` 中的 RabbitMQ 用户、密码和 vhost，执行以下命令。RabbitMQ 使用持久卷。外部 broker 由运维提供 vhost、应用凭据和受信 TLS 配置。

   ```bash
   docker compose -p concerto-pg -f docker-compose.postgresql.yml \
     --profile notification-rabbit up -d --wait rabbitmq
   ```

4. 切换时停止旧应用和通知后台，确认在途入箱已提交或旧租约可回收。使用 PostgreSQL 运行角色启动候选发布的读写应用，并设置 `PAMS_NOTIFICATION_RABBIT_ENABLED=true`。新应用直接登记 RabbitMQ 派发，到期的旧 Outbox 记录会归并到 RabbitMQ，尚在有效租约内的记录等到租约结束后再归并。所有读写实例使用相同开关。
5. 验证登录、组织切换、通知提交、入箱、在线变更信号与运营审计。核对 RabbitMQ 工作队列有活动消费者，再恢复正常流量。

交换机为 `concerto.notification.v1`，工作队列与死信队列后缀分别为 `.work` 和 `.dead`。消息仅携带事件、任务、租户、派发版本、消息类型、契约版本和追踪标识。发布器以事件 ID 关联持久消息的确认与不可路由退回。对未确认消息按 5 秒起、5 分钟封顶退避重投。每轮最多处理 50 个发布，消费者预取 1 条。超过 120 秒的发布或领取积压每分钟记一次告警。

消费者在数据库原子领取任务，入箱事务最长 30 秒，租约 60 秒。数据库提交完成、失败计划或终态后确认队列投递。失败最多重试三次，间隔 30 秒、2 分钟和 10 分钟。超过次数的任务由同一事务登记死信发布。过期版本和租约的完成或失败写入会被拒绝。

## 故障操作

- Broker 断连或消息不可路由时检查日志以及 `notification_dispatch.last_error`、`next_publish_at`。恢复连接和绑定后由发布器补投。已确认但尚未领取的派发会进入积压告警。
- 确认工作队列数据丢失后，在当前组织使用同时具有 `org:audit:view` 和 `org:manage` 的账号，调用 `POST /api/notifications/operations/outbox/{id}/redispatch` 重新派发账本中已确认但未领取的任务。
- 死信使用相同权限调用 `POST /api/notifications/operations/outbox/{id}/retry`。两种操作都将任务的派发版本加一，保留原通知业务键并写入运营审计。按原任务 ID 核对入箱和投递记录。
- 回到数据库轮询时优先暂停通知写入并排空队列，再停掉 RabbitMQ 通知进程。如果 broker 故障无法排空，先停止全部通知写入和消费者，备份 PostgreSQL。在部署锁内以事务将 Outbox 的 `QUEUED`、`LEASED` 转回 `PENDING` 并清空 `lease_token`、`lease_until`。核对改动行数后以同一 V77 兼容发布关闭通知 RabbitMQ 启动。保留派发版本、重试时间、死信和审计历史。重新启用时归并记录会生成新版本。

  ```sql
  BEGIN;
  UPDATE pams.notification_outbox
  SET status = 'PENDING', lease_token = NULL, lease_until = NULL
  WHERE status IN ('QUEUED', 'LEASED');
  COMMIT;
  ```

## 隔离故障验收

使用单独的 PostgreSQL 18 空库，数据库名以 `pams_acceptance_` 开头。以批次迁移入口执行 `empty-seed`，并使用运行角色。使用单独的 RabbitMQ 4.2 实例、`concerto_test` vhost 和可声明测试拓扑的账号，将两个服务绑定到回环地址。设置 `PAMS_PG_ACCEPTANCE_URL`、`PAMS_PG_ACCEPTANCE_USER`、`PAMS_PG_ACCEPTANCE_PASSWORD`、`PAMS_RABBIT_ACCEPTANCE_PORT`、`PAMS_RABBIT_ACCEPTANCE_USER` 和 `PAMS_RABBIT_ACCEPTANCE_PASSWORD`，运行以下命令。

```bash
PAMS_RABBIT_ACCEPTANCE=1 mvn -B -pl pams-backend -Dtest=NotificationRabbitAcceptanceTest test
```

用例覆盖回滚、旧记录归并、broker 连接失败、不可路由退回、重复投递、消费者领到租约后退出、迟到回写、死信和版本化重放。记录执行结果、镜像版本以及实际预发 HTTPS 的冒烟和回切演练结果。

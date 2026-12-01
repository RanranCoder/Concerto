# Concerto 平台升级批次 9 · 兼容层清理

批次 8 仍待内网预发放行。清理发布在生产切换、兼容窗口结束和旧任务核对后进行。当前可验证发布配置与盘点查询，切换和回退沿用批次 8 的操作流程。 [批次 8 验收记录](Concerto-平台升级-批次8.md) · [平台技术升级方案](Concerto-平台技术升级方案.md#7-实施顺序与交付物)

## 清理前核对

使用待核对环境的实际 Compose 项目、发布包和配置目录。以下命令读取渲染配置并直接传给现有发布预检，输出 PostgreSQL 版本范围或尚在使用 HTTPS 的链路。渲染配置含密钥，避免保存或打印原始 JSON。

```bash
set -o pipefail
compose=(docker compose --project-directory "$PWD" --env-file "$PWD/.env" -p "$project"
  -f "$release_dir/docker-compose.postgresql.yml"
  -f "$release_dir/docker-compose.agent-python.yml"
  -f "$release_dir/images.compose.json")
"${compose[@]}" config --format json |
  python3 "$bundle_tool" deployment-check "$release_dir" --require-grpc
```

预检核对同步计算、Agent Worker 及启用时的索引 Worker。它使用部署节点生效的 profile，另沿用现有模型消费者、知识库、协作服务及服务身份校验。核对运行中的实例、健康状态和业务回执，确认实际部署与配置一致。 [发布包与部署入口](../scripts/release/README.md)

用已批准的只读 PostgreSQL 连接运行盘点，`since` 取本轮兼容窗口起点，包含时区偏移。Agent 明细包含模式和派发版本。索引明细包含派发版本、发布状态、下次派发检查时间和租约，早于观察窗口的在途任务也会列出。

```bash
psql -X -v since="$window_start" -f scripts/postgresql/batch4-rollout-status.sql
```

结合 RabbitMQ 消费者、待投递和死信记录，核对排队、执行中、人工补参、待确认和待核对任务的回执及续跑。任务记录支持两种内部传输，通过实际调用方配置和现有运行证据确认旧协议使用情况。 [在途任务处置](Concerto-批次4生产放量操作手册.md#暂停及处置在途任务)

## 清理范围

| 兼容入口 | 现有实现及清理后的验收 |
| --- | --- |
| Java → Python 内部计算 HTTPS | `PythonComputeTransport` 对接 FastAPI 的 `8443`。退役该入口及专用配置，验证排班和知识库 gRPC 健康、计算结果和超时降级。 |
| Python → Java Worker HTTPS 回调 | Agent 和索引 Worker 的 HTTP 客户端对应 Java `/internal/agent-python/**` 与 `8444`。退役旧客户端、监听和对应的安全配置，验证两种 Worker 的 gRPC 权限、任务恢复及回执。 |
| 临时组织路由和发布配置 | 待全量接入后清理迁移名单和双协议配置。回归组织模型资格、人工确认、附件回源、资料问答、协作和 Java 排班降级。发布包同步记录 gRPC 传输兼容范围。 |

清理候选使用独立的发布包。复验 gRPC 跨服务流程、浏览器 HTTPS 与 SSE、组织权限、历史会话、待办及兼容镜像回退。RabbitMQ 消息契约、任务状态及持久回执继续供在途任务恢复。 [批次 3 Worker 契约](Concerto-平台升级-批次3.md) · [全量验收标准](Concerto-平台技术升级方案.md#8-全量验收标准)

## 本地验证

使用批次 8 候选包渲染 Compose。gRPC 配置通过清理前预检，兼容 HTTPS 配置通过常规部署预检，并在清理前预检中列出三条仍使用 HTTPS 的链路。PostgreSQL V81 隔离试库验证了早于观察窗口的排队和执行中索引任务，以及已完成任务的过滤。

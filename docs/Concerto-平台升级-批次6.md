# Concerto 平台升级批次 6 · 协作推理

[平台技术升级方案](Concerto-平台技术升级方案.md) · [批次 5 知识库问答推理](Concerto-平台升级-批次5.md)

协作专家、预览审查和受控规划通过 `CollaborationInferenceService/Infer` 调用 Python。Java 复用原有模型协议编解码，保留 Responses 的原生续轮状态和两种协议的工具调用标识。Python 负责向组织模型发出 HTTPS 请求，按 Java 审查过的地址连接并验证 TLS 主机名。gRPC 请求和响应各限 2 MiB，模型请求受调用方超时及 55 秒上限约束，取消请求时停止 Python 模型调用。协作监听端口有独立令牌和并发名额。

协作计划、专家上下文、工具权限、节点租约、预览确认、回执及 SSE 仍由 Java 管理。模型配置按组织和任务绑定到原服务商版本，Python 每轮取得该版本的凭据。期间若默认服务商或版本变更，当前轮之后的模型调用按失败处理，节点可在工作台核对。Python 推理不可用时，专家步骤返回失败，受控规划返回规则预览，预览审查标记为未核验。

## 启用与回退

1. 部署支持协作推理的 Java 和 Python 镜像。沿用 PostgreSQL V81 和现有 RabbitMQ 契约。设置 `PAMS_AI_COLLAB_GRPC_ENABLED=true`、`PAMS_AI_COLLAB_GRPC_TOKEN` 和 `PAMS_AGENT_PYTHON_EXPORT_CREDENTIALS=true`。协作服务随 `ai-api` 启动，Compose 就绪检查验证 `ai-api:8447`。
2. 将已有组织级 HTTPS 模型配置的试点组织加入 `PAMS_AGENT_PYTHON_COLLAB_ORG_IDS`。通过协作聊天和受控规划分别验证工具预览、审查及节点续跑。现有的协作及受控规划各自沿用原来的开关和名单。
3. 回退时清空协作组织名单，由 Java 模型传输处理后续推理。切换发布物前核对待补参、待确认和待核对的协作节点。已有节点和业务回执由原 Java 调度器恢复。 [Python 协作推理配置](../pams-ai/README.md#协作推理)

## 本地验收

使用 PostgreSQL 18、RabbitMQ 4.2 和合成 HTTPS 模型服务，分别验证 Responses 与 Chat Completions 的受控规划、协作检索续轮、待确认预览的 SSE 回放，以及重复确认下唯一的业务写入和后续节点执行。生产发布物的预发和回退演练继续按全量验收标准执行。 [全量验收标准](Concerto-平台技术升级方案.md#8-全量验收标准)

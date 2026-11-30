# Concerto 平台升级批次 5 · 知识库问答推理

[平台技术升级方案](Concerto-平台技术升级方案.md) · [批次 4 切换准备](Concerto-平台升级-批次4.md)

## 执行链路

已启用组织通过后台聊天入口提交资料问答。Java 绑定组织服务商和版本，使用独立的 RabbitMQ 工作队列派发任务。Python Worker 通过 gRPC 领取 Java 已审查的模型输入，调用组织配置的模型。每个证据版本只需一轮模型请求，工具目录为空。无依据时由 Java 返回统一答复，Worker 无须领取模型凭据。

Java 继续负责检索、出站裁剪和引用回填。执行检查点保存本轮审查通过的片段和补充指令位置，重试复用原片段。回写只接受对应租约与轮次的结果。模型请求期间收到新指令时，Java 丢弃待发布的答复并按最新要求重新检索。发布前再次校验来源权限，失权时丢弃模型文本及引用。最终答复和引用随任务状态提交，检索审计记录最终采用的检索版本。同步兼容入口、含附件引用的问答及长期记忆命令沿用 Java。

## 启用与回退

1. 部署支持该契约的后端和 Python 镜像，沿用 PostgreSQL V81 与 RabbitMQ Agent v2 消息。给 Agent 消费账号增加工作队列 `concerto.agent.python.knowledge.v1.work` 的消费权限，Java 发布账号沿用拓扑声明和发布职责。
2. 使用 gRPC 模型 Worker，设置 `PAMS_AI_KB_ANSWER_WORKER_ENABLED=true`。在确认 Worker 健康后把试点组织加入 `PAMS_AGENT_PYTHON_KB_ORG_IDS`，这些组织必须也在 `PAMS_AGENT_PYTHON_MODEL_ORG_IDS`。知识库索引 Worker 与问答 Worker 独立配置。 [Python Worker 配置](../pams-ai/README.md#知识库问答推理)
3. 清空问答组织名单可以让新问答恢复 Java 执行。保留问答 Worker、gRPC 和原服务商配置处理已受理请求。核对 `agent_python_job.mode = 'kb'` 的排队和运行任务以及对应死信后，再停用问答消费或回退到批次 4 镜像。

## 本地验收

使用 PostgreSQL 18、RabbitMQ 4.2 和合成模型服务，通过 HTTPS 兼容与 gRPC 业务联调。测试验证引用落库与 SSE 回放、出站脱敏、无依据零模型调用、推理期间撤销来源权限、补充指令后重做、过期租约恢复及错轮次回写拒绝。清空问答组织名单后，新问答通过 Java 兼容入口完成。

协作推理由批次 6 推进。逐工具回归、可恢复草稿及附件与引用回源的完整验收仍列入全量放行。 [批次 6 协作推理](Concerto-平台升级-批次6.md) · [全量验收标准](Concerto-平台技术升级方案.md#8-全量验收标准)

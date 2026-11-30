# Concerto 内部 Protobuf 契约

Java 和 Python 从 [proto](proto/) 生成一元 RPC 的消息和服务桩。按服务划分能力，包名的 `v1` 表示 gRPC 契约版本。

| 服务 | 调用方向 | 范围 |
| --- | --- | --- |
| [SchedulingService](proto/concerto/contracts/scheduling/v1/scheduling.proto) | Java → Python | 无课表周次掩码和活动排班候选 |
| [KnowledgeComputeService](proto/concerto/contracts/knowledge/v1/knowledge.proto) | Java → Python | 提取查询词、候选排序、引用选择、文档分块 |
| [AgentWorkerService](proto/concerto/contracts/agent/v1/agent.proto) | Python Agent Worker → Java | 任务领取、续租、进度、模型连接、工具目录、模型轮次、工具调用、回写 |
| [IndexWorkerService](proto/concerto/contracts/indexing/v1/indexing.proto) | Python 索引 Worker → Java | 重建领取、分片领取、暂存、完成与失败报告 |

RabbitMQ 继续使用版本化 JSON 派发消息。`dispatch_schema_version` 表示队列消息版本，Agent 的 `input_version` 表示任务输入结构版本，排班的 `input_version` 表示输入快照指纹，工具的 `schema_version` 对应注册表描述。 [RabbitMQ 派发契约](../pams-ai/contracts/)

## 构建与兼容检查

在仓库根目录执行以下命令。生成代码位于 `pams-backend/target/generated-sources/protobuf/` 和 `pams-ai/concerto/`。

```bash
mvn -B -pl pams-backend compile
uv run --project pams-ai --locked python pams-ai/generate_proto.py
buf lint contracts
```

后端和 Python 镜像都从仓库根目录取构建上下文。

```bash
docker build -f pams-backend/Dockerfile .
docker build -f pams-ai/Dockerfile .
```

已有契约的基线可用 `buf breaking contracts --against '.git#branch=main,subdir=contracts'` 检查。CI 同时比对主分支及 PR 目标提交或 push 前的提交已有的契约。兼容演进使用新字段号，废除字段时保留其名称和编号。需要破坏兼容的变更应新建版本包并覆盖并存窗口。

## 接入约定

- 计算接口由 Java 传入已筛选的数据。排班校验响应的输入版本、行数及候选范围，知识库引用由 Java 回源鉴权。计算输入缺项、超范围或日期无效时返回 `INVALID_ARGUMENT`。
- Worker 服务以 TLS 服务身份限制方法。Claim 按消息的任务 ID、组织及派发版本校验持久记录。后续 RPC 以任务和租约恢复有效身份，复核当下授权。`FAILED_PRECONDITION` 表示租约或输入状态已经失效。`PERMISSION_DENIED` 表示已认证的服务或用户缺少授权。
- Worker 只在获准的模型任务租约内读取模型连接。模型凭据、租约令牌和文档正文禁止出现在常规日志或追踪属性中。工具的参数和 Schema 使用 UTF-8 JSON，由 Java 根据工具版本校验。
- 调用方设置每次 RPC 的 deadline。读取和纯计算可对短暂不可用作有限重试，模型轮次、工具调用和任务完成须复用同一操作标识，由持久状态或回执决定重放结果。

当前批次提供上述契约及生成流程。计算服务接线和 Worker 服务接线分别在后续两个实施阶段完成。 [升级方案](../docs/Concerto-平台技术升级方案.md)

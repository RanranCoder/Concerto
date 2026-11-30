# Concerto 平台升级批次 3 · Worker gRPC 与工具链

[平台技术升级方案](Concerto-平台技术升级方案.md) · [批次 2 计算服务](Concerto-平台升级-批次2.md) · [Worker 运行配置](../pams-ai/README.md#worker-grpc)

## Worker 协议

| 服务 | gRPC 方法 | 持久状态 |
| --- | --- | --- |
| Agent Worker | `ClaimJob`、`RenewLease`、`ReportProgress`、`GetModelConnection`、`ListTools`、`PrepareModelTurn`、`InvokeTool`、`CompleteJob` | Java 从任务记录恢复组织与用户，复核当前权限、配置版本、租约和派发版本。V81 在操作所在的事务登记模型轮次、工具调用和完成回执。重放同一操作标识和请求可复用回执。 |
| 索引 Worker | `ClaimJob`、`NextDocument`、`StageDocument`、`CompleteJob`、`FailJob` | Java 校验暂存片段、来源修订和任务租约，完成时原子切换索引。计算失败按既有上限重新派发，输入拒绝结束任务。 |

Java 通过独立 TLS 端口提供 gRPC。两个 Worker 各使用独立服务令牌，同期支持旧 HTTPS Worker。RabbitMQ 消息与既有任务表继续兼容。回执保存请求摘要和必要的操作结果，模型凭据通过有效租约单独获取。

## 业务入口和能力范围

| 入口 | 本次落地 | 待验收 |
| --- | --- | --- |
| 标准、只读 | gRPC 使用 Java 注册表的版本化 Schema，并按当次模式、权限及出站规则筛选工具。提供对象范围已审查的读工具和具备持久回执的写工具预览，并保留创建活动。 | 全目录逐项回归，以及可恢复草稿在 Python 路径上的等价执行。 |
| 人工补参、确认与续跑 | 写工具经 Java TaskGate 创建补参或确认待办。相同调用重放复用待办。确认复核令牌和当前权限，确认后创建唯一续跑任务。 | 全写工具覆盖、结果不确定时的逐工具核对。 |
| 活动引用及材料 | 对话中选中的活动引用按当前权限重新读取，可用材料工具走 Java 原生授权和出站策略。 | 逐种附件和引用回源的完整验收。 |
| 知识库问答、协作 | 继续通过现有 Java 问答与协作入口。知识库索引 Worker 已可使用 gRPC。 | 将问答与协作推理迁入 Python，并验证引用、节点恢复和业务回执。 |

## 兼容切换

先应用 V81，再部署可同时接收 HTTPS 和 gRPC 的 Java 服务。分别为两个 Worker 启用 gRPC，观察消费、租约和任务回执。需要回退协议时，将对应 Worker 切回 HTTPS。应用版本回退涉及 PostgreSQL 就绪检查，V80 的发布物默认最高接受 V80，回退版本须通过 V81 兼容验证。

## 本地验收

2026-11-30 在 Windows 隔离环境中，HTTPS 与 gRPC 两条链路均通过 PostgreSQL 18、RabbitMQ 4.2 和实际 Java、Python 进程联调。覆盖服务令牌隔离、租约过期与 Worker 重启、兼容端点交叉处理、重复模型轮次和写预览、确认后唯一续跑、撤权、活动引用，以及索引失败后的重新派发和原子激活。

Java 测试共 1,016 项（34 项跳过，零失败）。Python 3.12 和 3.14 各通过 28 项单测。Python 运行镜像导入两类 gRPC Worker，通过 Compose 合并配置检查。

在仓库根目录打包 Java，再从 `pams-ai` 运行同一隔离联调。CI 的两个任务分别验证 HTTPS 和 gRPC。 [共享 Protobuf 契约](../contracts/README.md)

```bash
mvn -B -pl pams-backend -DskipTests package
cd pams-ai
uv run --locked --python 3.14 python generate_proto.py
PAMS_AI_INTEGRATION=1 PAMS_AI_TEST_COMPUTE_TRANSPORT=grpc PAMS_AI_TEST_WORKER_TRANSPORT=grpc \
  uv run --locked --python 3.14 pytest -q tests/test_integration.py
PAMS_AI_INTEGRATION=1 PAMS_AI_TEST_COMPUTE_TRANSPORT=https PAMS_AI_TEST_WORKER_TRANSPORT=https \
  uv run --locked --python 3.14 pytest -q tests/test_integration.py
```

# Concerto 平台升级批次 1 · 契约和基线

[平台技术升级方案](Concerto-平台技术升级方案.md) · [共享契约与生成命令](../contracts/README.md)

## 业务入口覆盖清单

| 范围 | 当前入口和行为 | 后续批次验收 |
| --- | --- | --- |
| 登录、组织、权限、业务工作台 | 登录与组织租户 REST API、活动及其任务、签到、座位、学分、成员、通知、策划书、稿件与扩展业务。详细路由见 [API 清单](API-inventory.md)。 | 使用相同账号、组织和数据快照复跑常用 API。覆盖切换组织、越权、撤权、应用重启及业务回执。 |
| 标准和只读对话 | `POST /api/agent/chat`，按 `mode` 路由。现有 Python 试点目录覆盖 `queryMyPendingWork`、`queryActivityOverview` 和 `createActivity`，其中写工具还有组织开关。 [入口](../pams-backend/src/main/java/com/pams/module/agent/controller/AgentController.java) · [试点目录](../pams-backend/src/main/java/com/pams/module/agent/python/PythonAgentJobs.java) | 按实际工具目录验证可见性、对象授权、结果裁剪与操作回执。只读请求屏蔽写工具。 |
| 资料问答、附件及引用 | 对话的 `mode=kb` 与 `refs` 路径由 Java 授权。知识库管理走 `/api/kb`，索引重建可走异步任务。 [知识库控制器](../pams-backend/src/main/java/com/pams/module/knowledge/controller/KnowledgeController.java) · [问答流程](../pams-backend/src/main/java/com/pams/module/agent/service/KbPipeline.java) | 验证中文检索、补充平面汉字、附件可读范围及引用回源复核。重建期间继续查询旧索引，校验完成后原子激活。 |
| 协作任务 | `/api/agent/team` 处理协作计划、执行、恢复、节点重试和修改。聊天也可请求协作。 [协作入口](../pams-backend/src/main/java/com/pams/module/agent/controller/AgentTeamController.java) | 验证任务及节点的授权范围、暂停和恢复、重复投递、结果核对。 |
| 会话、人工补参和确认 | `/api/agent/conversations`、`/api/agent/requests`、`/api/agent/tasks/{id}` 下的补参、确认、取消和核对，以及 `/api/agent/streams/{streamId}/events`。 [任务控制器](../pams-backend/src/main/java/com/pams/module/agent/controller/AgentRuntimeController.java) · [确认服务](../pams-backend/src/main/java/com/pams/module/agent/service/TaskGate.java) | 覆盖历史会话、SSE 游标恢复、待确认后撤权、重复确认、提交后回写中断及确认后唯一续跑。 |
| 组织模型服务 | `/api/agent/providers` 管理连接、测试与激活，支持按组织选择。 [服务商控制器](../pams-backend/src/main/java/com/pams/module/agent/provider/AgentProviderController.java) | 分别验收 Responses、Chat Completions、密钥轮换、未配置状态及请求受理后的配置版本绑定。 |
| 无课表与活动排班 | `/api/course-schedules` 处理课表导入及周次空闲。`/api/activity-schedules` 处理生成、预览、确认和发布。 [课表入口](../pams-backend/src/main/java/com/pams/module/schedule/controller/CourseScheduleController.java) · [排班入口](../pams-backend/src/main/java/com/pams/module/routine/controller/ActivityScheduleController.java) | 逐接口比较 HTTPS、gRPC 和 Java 降级结果，验证版本指纹、冲突复核与事务边界。 |

## 工具清单

`mvn -B -pl pams-backend -Dtest=ToolInventoryTest test` 从 Java 注册组件生成 `pams-backend/target/agent-tool-inventory.json`。CI 保存同一份 `agent-tool-inventory` 产物。清单逐工具记录 ID、Schema 版本、权限码和匹配方式、敏感级别、对象授权、结果范围、确认和重试策略，供后续编制回归矩阵。当前共 52 个工具。

- 名录中的读工具经 `ToolRegistry` 按模式和权限筛选，执行时复核当前授权。模型侧还需遵守出站策略和实际的工具范围。
- 写工具保留各自的预览、草稿和确认策略。覆盖时按描述核对任务状态、授权、持久回执和恢复路径。
- 补参工具 `supplyTaskInput` 恢复已有交互。会话绑定、权限和已消费的待办都需要在续跑验收中复核。

[注册表](../pams-backend/src/main/java/com/pams/module/agent/core/ToolRegistry.java) · [描述定义](../pams-backend/src/main/java/com/pams/module/agent/core/ToolDescriptor.java) · [出站复核](../pams-backend/src/main/java/com/pams/module/agent/core/PolicyGuard.java)

## 基线复现

2026-11-30 在 Windows 本地隔离联调中采集。Java 使用 JDK 21.0.9，Python 使用 3.14.10，数据库和消息代理使用 Docker 中的 PostgreSQL 18 与 RabbitMQ 4.2。采样期间暂停了其他测试和镜像构建。

| 指标 | 现有链路基线 |
| --- | ---: |
| 登录 P95 | 250.13 ms |
| 活动列表 P95 | 41.36 ms |
| 排班预览 P95 | 48.95 ms |
| 中文检索 Recall@5 · Java | 1.000 |
| 中文检索 Recall@5 · Python HTTPS | 1.000 |

固定负载指纹为 `4cc98929fe8f0f8334d8663d84c83de9aefa52796553bdb0e40eadc57eec70c9`。基线 JAR 的 SHA-256 为 `21f163f75b3a6f83e7a0b7752e823e336933e858ab8b71edeca7528902d7e95d`。

以 V80 及现有内部 HTTPS 路径为基准。在仓库根目录构建 JAR，再运行独立 Docker 联调。夹具建立专用 PostgreSQL 和 RabbitMQ 实例，用合成账号和数据测量。排班使用固定请求，登录、活动列表和排班预览各预热 3 次，再串行采集各 50 个样本。中文检索用固定的七个查询评估 Recall@5，并校验受限文档隔离。

```bash
mvn -B -pl pams-backend -DskipTests package
cd pams-ai
PYTHONUTF8=1 PAMS_AI_INTEGRATION=1 PAMS_AI_BENCHMARK_RELEASE=platform-v80-http-baseline \
  uv run --locked --python 3.14 pytest -q -s tests/test_integration.py
```

对照跑使用相同 JDK、Python、容器资源、测试夹具和串行负载，另按发布工具记录目标内网环境的实际预发基线。

[联调入口](../pams-ai/tests/test_integration.py) · [中文查询集](../pams-ai/tests/knowledge_acceptance.py) · [发布性能复测](../scripts/release/README.md#发布前后性能复测)

## 验证结果

- Buf lint 通过。兼容性检查接受相同契约，并拒绝排班字段编号变更。主分支首轮引入契约后即具备 Git 比对基线。
- Java 套件执行 1,016 项，失败与错误均为 0，跳过 34 项。`ToolInventoryTest` 生成 52 项工具的元数据。
- Python 3.12 和 3.14 分别通过 25 项单元测试。独立运行的 PostgreSQL、RabbitMQ、Java 和 Python 联调通过。
- 后端和 Python 镜像构建通过。Python 运行镜像内验证了跨包生成代码导入和可选字段的零值区分。CI 和镜像工作流通过本地 actionlint。

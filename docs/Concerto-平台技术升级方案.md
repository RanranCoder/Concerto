# Concerto 平台技术升级方案

2026-11-30

本次升级以平台全量交付为目标。Java 继续承载业务和 Agent 工具，Python 承载模型调用、推理编排和计算。Java 与 Python 的内部同步接口统一采用 gRPC 和 Protobuf，RabbitMQ 派发异步任务，PostgreSQL 保存业务数据、任务状态和执行回执，Redis 提供共享限流与可重建缓存。

交付覆盖全部组织和现有业务入口。各组织使用自己选定的模型服务、权限及预算。符合模型调用条件的请求默认进入 Python 执行，按权限开放 Java 工具。各实施阶段完成对应能力的完整实现，经同一发布清单通过预发验证后，在正式环境全量切换。

## 1. 升级基线

当前平台已使用 React、TypeScript 和 Nginx 提供工作台，通过 Spring Boot 执行业务，通过 PostgreSQL V80、RabbitMQ 和 Redis 提供数据、任务和缓存能力。浏览器通过 HTTP 操作，通过 SSE 接收 Agent 与通知事件，现有 STOMP 订阅处理任务状态及授权变化。内网部署采用 Docker Compose。 [项目入口](../README.md) · [当前 Compose](../docker-compose.postgresql.yml)

Python 已有独立的计算 API、Agent Worker 和知识库索引 Worker。计算接口由 FastAPI 提供，Worker 通过 HTTPS JSON 调用 Java 的任务接口。现有 Python 模型路径可见工具范围有限，并通过部署配置选择组织。全量升级需要补齐既有业务能力、迁移内部协议并验证已有任务可以继续处理。 [Python 服务和任务契约](../pams-ai/README.md) · [当前 Python Compose](../docker-compose.agent-python.yml)

## 2. 目标架构与职责

```mermaid
flowchart LR
    Web["React 工作台"] -->|"HTTPS · SSE · STOMP"| Java["Spring Boot 业务核心与工具执行"]
    Java --> PG[("PostgreSQL")]
    Java --> Redis[("Redis")]
    Java -->|"gRPC · 计算请求"| Calc["Python 计算服务"]
    Java -->|"gRPC · 协作推理"| Inference["Python 协作推理服务"]
    Java -->|"Outbox · AMQPS"| MQ["RabbitMQ"]
    MQ -->|"通知入箱"| Java
    MQ -->|"Agent 任务"| Agent["Python Agent Worker"]
    MQ -->|"索引重建"| Index["Python 索引 Worker"]
    Agent -->|"gRPC · 任务与工具"| Java
    Index -->|"gRPC · 索引任务"| Java
    Agent -->|"HTTPS"| Model["组织模型服务"]
    Inference -->|"HTTPS"| Model
```

| 组件 | 职责 |
| --- | --- |
| Web 与 Nginx | 提供工作台、身份会话入口、预览确认、进度与回执。浏览器访问 Java 的 HTTPS API 和实时事件入口。 |
| Java 业务核心 | 使用模块化单体组织活动、组织权限、通知、附件、排班与 Agent 状态。统一执行权限校验、业务工具、事务与审计，保存会话、任务、成果和回执。 |
| Python 计算服务 | 执行无课表、排班候选、知识库分块及检索计算。接收 Java 筛选后的输入并返回计算结果。 |
| Python Agent Worker | 调用模型，处理上下文、工具选择和推理编排，按任务版本向 Java 申请工具执行及回写。 |
| Python 协作推理服务 | 执行 Java 协作调度器授权的专家推理、预览审查及受控规划请求。 |
| Python 索引 Worker | 异步领取重建任务，分批提交分块结果。Java 校验并原子切换索引版本。 |
| PostgreSQL、RabbitMQ 和 Redis | PostgreSQL 保存业务事实及状态。RabbitMQ 承载通知、Agent 和索引任务。Redis 支持登录与组织注册限流、组织展示缓存。 |

## 3. 内部接口与协议迁移

Java 和 Python 的同步接口使用 gRPC。在仓库根目录建立 `contracts/proto/`，按服务定义版本化契约，由 Maven 构建和 Python 构建从同一份 `.proto` 生成代码。RabbitMQ 保持版本化 JSON 消息，消息记录任务标识、派发版本和追踪标识。 [Spring gRPC](https://docs.spring.io/spring-grpc/reference/) · [Python gRPC](https://grpc.io/docs/languages/python/basics/) · [Protobuf 契约演进](https://protobuf.dev/best-practices/dos-donts/)

| 调用方向 | 完整接口范围 |
| --- | --- |
| Java → Python 计算服务 | 无课表周次与空闲计算、活动排班候选、知识库查询词处理、候选排序、引用整理和文档分块。 |
| Java → Python 协作推理服务 | 专家、预览审查及受控规划的单轮模型推理。 |
| Python Agent Worker → Java | 领取、续租、进度、授权的模型配置与凭据领取、工具目录、模型轮次、工具调用和结果回写。 |
| Python 索引 Worker → Java | 领取重建任务、领取文档片段、提交暂存结果、完成或报告失败。 |

计算接口使用显式类型描述周次、时间窗、候选标识、输入版本和未分配原因。Agent 调用接口对任务 ID、租约、工具 ID、Schema 版本与调用 ID 建立类型约束。动态工具参数继续使用该工具的 JSON Schema，Java 解码并校验后再调用注册的工具。

内部端口采用 TLS 和独立服务身份。Java 按服务身份限制可访问的方法，并从已持久化的任务恢复组织、用户和授权上下文。调用配置明确的超时和错误语义。对可安全重试的读取或纯计算执行有限重试，业务写入及结果回写按操作标识和持久回执处理重复请求。 [gRPC 超时](https://grpc.io/docs/guides/deadlines/) · [gRPC 认证](https://grpc.io/docs/guides/auth/)

迁移期间，旧 HTTP 入口与新 gRPC 入口调用同一套应用服务。配套发布验证当前版和上一兼容版之间的请求、消息和在途任务。计算调用方及两类 Worker 切到 gRPC、兼容窗口结束后，移除 FastAPI HTTP 入口、Java Worker HTTP 回调及对应的连接配置。核心就绪检查和计算服务的健康状态分别验证。

## 4. Agent 模型与 Java 工具链

满足条件的组织新请求默认进入 Python 模型链路。Java 在受理时绑定引擎、服务商配置版本、任务契约和权限上下文。Worker 通过有效租约领取模型凭据，调用组织配置的 HTTPS 模型服务，兼容 Responses 和 Chat Completions。模型凭据独立保存，消息和常规日志仅记录版本或追踪标识。未配置可用服务商的组织在工作台获得明确状态，规则模式用于明示的离线执行和隔离验收。 [现有模型和密钥管理](design/ai-services/README.md) · [Python 模型执行](../pams-ai/README.md#3c-模型与人工确认)

全量范围覆盖标准模式、只读模式、资料问答、附件和引用、协作任务，以及现有人工补参和确认续跑。按现有工具和工作台入口建立能力清单，逐项标明工具权限、对象授权、数据出站条件和恢复方式。模型仅收到该次请求有权使用且允许出站的工具及参数描述。受限数据继续由 Java 在授权范围内处理，所有出站输入和工具结果由 Java 按现行策略复核、裁剪或脱敏。 [工具注册与授权](../pams-backend/src/main/java/com/pams/module/agent/core/ToolRegistry.java) · [出站策略](../pams-backend/src/main/java/com/pams/module/agent/core/PolicyGuard.java)

| 步骤 | 实现要求 |
| --- | --- |
| 工具发现 | Java 用 `ToolRegistry`、`ToolDescriptor` 和版本化 Schema 提供能力目录，根据组织、角色、任务模式和权限筛选。工具实现直接调用 Java 业务服务。 |
| 读工具 | Python 提交工具 ID、版本和参数。Java 复核租约、当前授权、对象范围与输入，计算型工具可调用 Python gRPC，返回经裁剪的结果及可访问的引用。 |
| 写工具 | Java 通过 `WriteAgentTool` 生成补参表单或变更清单并持久化，浏览器通过 SSE 获取待办。Worker 释放租约和并发名额。需确认的写操作由 `TaskGate` 复核确认令牌、权限、当前对象版本及操作范围后提交。现有可恢复草稿按已授权的草稿规则处理，并记录回执。 |
| 回执和续跑 | Java 用持久回执标识已提交的操作，确认回执和唯一续跑任务与业务写入保持事务一致。重复请求返回已有结果。结果不确定时进入核对流程，由持久回执和业务状态决定后续处理。 |

[当前写工具契约](../pams-backend/src/main/java/com/pams/module/agent/core/WriteAgentTool.java) · [确认和补参服务](../pams-backend/src/main/java/com/pams/module/agent/service/TaskGate.java) · [现有 Python 工具调用](../pams-backend/src/main/java/com/pams/module/agent/python/PythonAgentJobs.java)

## 5. 排班、知识库与任务恢复

- **排班。** Java 校验课表文件并提取周次数据，在持锁前调用 Python 计算。用户看到候选方案及未分配原因。保存或发布时 Java 在事务内复核当前权限、原输入版本、预览指纹和班次冲突。计算服务超时可使用已验证的 Java 计算路径，返回同一业务契约。
- **知识库。** PostgreSQL 在授权范围内召回候选，Python 负责查询词处理、排序和分块。Java 在返回引用前核对当前权限。重建时旧索引继续提供查询，新版本通过校验后原子生效。索引 Worker 按独立队列和并发预算运行。
- **任务恢复。** Java 在同一事务登记业务状态和 Outbox，发布器处理 broker 确认。Worker 持有效租约执行，持久化结果后确认消息。重复投递按任务 ID、派发版本和回执去重。租约失效后按状态恢复，超限进入死信处理。浏览器断线通过事件游标补拉，必要时从持久状态恢复。 [现有 RabbitMQ 通知管线](../scripts/notification-acceptance/rabbitmq.md) · [RabbitMQ 可靠交付](https://www.rabbitmq.com/docs/reliability)

## 6. 工程工具链与交付

| 环节 | 实现要求 |
| --- | --- |
| Java | Maven 管理 gRPC 代码生成、依赖和 JUnit。实际 PostgreSQL 覆盖权限、并发、事务、迁移和数据恢复。 |
| Python | `uv` 锁定运行和生成依赖，使用 `grpcio-tools` 生成代码，Ruff 与 pytest 覆盖计算、模型工具契约和 Worker。 |
| Web | npm 锁文件、TypeScript 和 Vitest 支撑构建与单测，Playwright 验证预览、确认、SSE 重连和访问权限变化。 |
| 契约与联调 | CI 执行 `buf lint` 和 `buf breaking`，比对主分支契约。用真实 PostgreSQL、RabbitMQ、Redis 及 Java 和 Python 镜像做跨服务测试，同时覆盖正常、超时、重复投递和版本并存。 |
| 镜像与发布 | GitHub Actions 构建后端、Web 和 Python 镜像，生成包含 Git SHA、镜像 digest、Compose 文件校验和、数据库与消息兼容范围的发布包。用内网 Compose 预发验证同一份包，通过后推广到正式环境。 |

[现有 CI](../.github/workflows/ci.yml) · [Buf 规范检查](https://buf.build/docs/lint/) · [Buf 兼容性检查](https://buf.build/docs/breaking/) · [发布包说明](../scripts/release/README.md)

## 7. 实施顺序与交付物

[批次 1 · 契约和基线](Concerto-平台升级-批次1.md) · [批次 2 · 完整计算服务](Concerto-平台升级-批次2.md) · [批次 3 · Worker gRPC 与工具链](Concerto-平台升级-批次3.md) · [批次 4 · 切换准备](Concerto-平台升级-批次4.md) · [批次 5 · 知识库问答推理](Concerto-平台升级-批次5.md) · [批次 6 · 协作推理](Concerto-平台升级-批次6.md) · [批次 7 · 工具、草稿与附件](Concerto-平台升级-批次7.md) · [批次 8 · 预发验收与生产切换](Concerto-平台升级-批次8.md) · [批次 9 · 兼容层清理](Concerto-平台升级-批次9.md)

| 工作阶段 | 交付物 |
| --- | --- |
| 契约和基线 | 业务入口与工具覆盖清单，共享 Protobuf 契约，双端代码生成和 CI 检查，同数据同负载的性能与中文检索基线。 |
| 完整计算服务 | 排班和知识库全部同步计算接口，Java 客户端、Python 服务及故障降级测试，旧 HTTP 与 gRPC 结果一致性报告。 |
| 完整 Agent 与索引流程 | Worker 全部 gRPC 接口，标准、只读、问答、附件和协作路径的能力清单及回归报告，Java 工具确认链路、重试和异常恢复证据。 |
| 全量切换和清理 | 正式环境的统一默认路由，版本化发布包，在途任务核对记录，切换及回退演练报告。兼容窗口结束后移除 FastAPI、旧 Worker HTTP 适配和临时组织路由配置。 |

发布前保存上一份兼容发布清单、数据库恢复点、附件快照和 AI 密钥版本。持有部署锁，先完成适用的 Flyway 扩展迁移，再部署兼容版本并核对待派发、执行中、待补参、待确认和待核对任务。完成全量切换后检查 HTTPS、核心 API、Worker 实际消费和业务回执。发布失败时用兼容清单恢复应用，依据数据库状态和回执核对已完成操作。缩减旧数据库结构安排在独立发布中。 [PostgreSQL 备份与恢复](../scripts/postgresql/recovery.md) · [现有放量与在途任务检查](Concerto-批次4生产放量操作手册.md)

部署先以当前单机 Compose 为基准。通过统一的请求 ID、任务 ID 和追踪 ID 关联 Java、Python、RabbitMQ 和 SSE。监测队列等待、死信、Worker 处理时长、gRPC 延迟及错误、SSE 首段延迟及重连、模型用量、数据库锁和 Redis 降级。队列等待或资源占用持续超出验收目标时，按任务类型扩展 Worker。增加 Java 实例前验证跨实例事件回放、定时任务互斥和共享附件访问。

## 8. 全量验收标准

| 验收项 | 通过条件 |
| --- | --- |
| 覆盖范围 | 按能力清单验证所有入口与工具。符合模型条件的组织统一使用新链路，普通用户的组织授权、工具权限、人工确认、历史会话和已有成果均可正常使用。 |
| 数据与授权 | 跨租户读写、撤权后继续执行和绕过业务确认的提交均为 **0**。验证现有可恢复草稿的授权和回执。持久任务、回执、附件和密钥恢复后可用。 |
| 重试与异常恢复 | 覆盖重复投递、进程关闭、租约过期、提交后回写中断、重复确认、取消和版本并存。重复业务写入为 **0**，结果不确定的任务可追踪并完成核对。 |
| 排班与知识库质量 | 排班硬约束违规为 **0**。同一固定中文查询集的 Recall@5 至少达到原基线的 **95%**，所有返回引用均通过当前权限校验。 |
| 性能与事件 | 在同配置、同数据、同负载下，登录、活动列表和排班预览的 P95 均在基线的 **1.2 倍以内**。SSE 在有效回放窗口内的缺漏和重复事件均为 **0**。 |
| 发布与灾备 | 同一发布包通过内网 HTTPS 预发和正式切换冒烟，完成一次兼容版本回退和一次异机恢复演练。恢复覆盖数据库、附件和密钥，沿用 **RPO ≤ 15 分钟、RTO ≤ 2 小时** 的目标。 |

[既有性能、质量与恢复指标](Concerto-项目技术框架PRD.md#7-可运维要求与验收标准) · [现有发布验收](Concerto-批次4生产放量操作手册.md#监测与清理)

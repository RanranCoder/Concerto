# Concerto Agent 智能层全面迁移到 Python

2026-12-25 制订 · 2026-12-26 更新第五阶段 · 初始代码基线 `feature@50623d1`

**当前实现**　离线规则模式的工具路由、普通对话和专家的轮次控制、协作升级判定、规划与节点调度、知识回答策略、检索词提取、候选排序、切块和引用编号整理已迁到 Python。未进入远程服务的请求使用后端随包的[单机模块](../pams-ai/README.md#单机编排)。Java 继续提供模型连接、权限、业务工具、持久化、人工确认与恢复。组织名单仍限制远程执行和凭据外发。取消远程名单后新请求使用本机 Python。存量任务按原记录恢复。

以下为迁移期间的历史基线和分批验收记录，文中的 Java 对照路径指清理前版本。

本文依据本地代码和仓库验收记录编写。未读取生产配置，线上流量占比、性能和切换状态待核实。

## 1. 迁移边界

沿用《Concerto-平台技术升级方案》的业务分工，并建议进一步把协作调度、记忆策略和上下文组装集中到 Python。这个扩展会改变协作节点的决策方，需要先约定恢复协议。

| 环节 | Python 决定 | Java 保证 |
| --- | --- | --- |
| 对话 | 如何理解目标、组织提示词、选模型和工具、结束本轮 | 身份、组织、可用模型范围、预算和数据外发限制 |
| 协作 | 如何拆分任务、安排专家、合并证据和处理失败 | 持久保存节点、租约与回执，拒绝过期或重复提交 |
| 记忆与知识库 | 召回哪些允许使用的上下文、如何排序和生成答案 | 存储、按权限取数、脱敏、引用回源和发布前复核 |
| 业务操作 | 提出操作、收集参数、说明预览和结果 | 执行工具、校验确认、提交事务、审计与对账 |
| 用户交互 | 生成文本增量、阶段进度和终态建议 | 对外 API、SSE 回放、取消状态与最终结果 |

**完成标准**是所有符合模型调用条件的对话和协作任务均由 Python 决定下一步。Java 继续执行受控业务操作。新增专家或调整推理策略时，只要工具和事件契约不变，就能独立修改 Python。

## 2. 当前请求实际走向

工作台在 `pams-web/src/api/agent.ts` 中提交后台请求。Java 入口位于 `AgentController.java`，具体分流由 `PythonAgentJobs.route()` 判断。

| 请求 | 当前行为 | 迁移时要验证的情况 |
| --- | --- | --- |
| 同步聊天 | 与后台共用分流逻辑。命中 Worker 时等待已提交的任务，其余沿用 Java 的 `chatSync` | 结果、待确认卡片及超时恢复 |
| 长期记忆命令 | 由 Java 直接处理，避免被普通模型请求截获 | 开关、查看、记住与忘记命令 |
| 后台只读 | 按组织选择 Worker，可能进入规则任务 | 区分规则任务与真实模型推理，分别统计 |
| 标准模式 | 需要开放写入、可用模型且未升级为协作 | 不满足条件时记录明确原因，避免静默进入另一套推理流程 |
| 含引用聊天 | 普通 Worker 需要 gRPC 和可用的组织模型 | 文件变化、失权及超长材料续读 |
| 知识库 | 专用名单、无附加引用、非记忆命令且模型可用时走 Python | 补充指令重新检索，带引用和记忆命令走明确路径 |
| 多 Agent 协作 | 试点组织绑定模型后由 Python 提交协作计划和调度批次，其余沿用 Java | Python 选择后续节点，重启后从已保存的进度继续 |

核查部署时分别记录 `PAMS_AGENT_PYTHON_ENABLED` 和同前缀的 `ORG_IDS`、`MODEL_ORG_IDS`、`WRITE_ORG_IDS`、`KB_ORG_IDS`、`COLLAB_ORG_IDS`。同时核对传输方式、模型可用性和实际消费记录。单看容器健康检查无法确定请求使用了哪条路径。

## 3. 实施顺序与验收

### 第一阶段 · 建立普通对话基线

- [x] 为每个请求记录实际引擎、分流原因、模式、首段文本耗时和终态。使用请求 ID 关联日志，避免记录提示词正文或凭据。
- [x] 用同一批脱敏用例比较两条路径。先覆盖只读问答、带附件续读、创建活动后确认、取消和模型超时。
- [x] 在 `pams-ai/concerto_ai/orchestration.py` 补齐普通对话的补充指令、预算、重试和停止条件。保留工具轮数上限，基于用例决定是否调整。当前 gRPC 最多三轮，每轮最多两次调用。
- [x] 让同步和后台入口复用同一执行流程。模拟超时后重连，核对原请求仍可查询，且不会再次创建活动。

**验收**　比较工具选择、授权范围、业务结果和终态。允许自然语言表述不同。对有副作用的操作只执行一次，另一条路径使用录制回执或隔离测试数据。

#### 第一阶段验证记录

2026-12-26 在隔离的 PostgreSQL 18、RabbitMQ 4.2 和模拟模型上运行 `test_ordinary_chat_contract`。以下为 Java 与 gRPC Worker 的实测结果。

| 场景 | 验证结果 |
| --- | --- |
| 只读查询 | 两条路径都返回模拟模型的活动查询结果 |
| 附件续读 | 两条路径均携带材料指纹读取第二页，返回末页标记。Java 侧已修复指纹中长数字被误遮罩的问题 |
| 瞬时模型超时 | 两条路径均在首次 HTTP 408 后重试成功 |
| 执行中取消 | 两条路径均进入取消终态 |
| 创建活动 | 两条路径都生成确认卡片。Worker 超时后恢复原请求，重复确认后仅有一条活动记录 |
| 补充要求 | Worker 收到重复提交的同一条指令只计一次，旧创建请求没有产生待办，模拟号码未传给模型 |

本地验证还通过了 34 项 Java 相关测试、34 项 Python 非集成测试、HTTPS Worker 普通对话兼容测试及 gRPC 全链路回归。HTTPS 兼容测试不含多轮附件续读。排班并发回归改用真实的课表重新发布触发批次号变化，保留了原有的 409 冲突校验。

#### 第一阶段交付说明

- **同步调用**　`POST /api/agent/chat` 建议携带稳定的 `requestId`。命中 Worker 时只提交一次，事务提交后才轮询。默认最多等待 25 秒，`PAMS_AGENT_PYTHON_SYNC_WAIT_MS` 可设为 0 至 120000 毫秒。实际值还应小于上游连接超时。
- **超时恢复**　等待到期或线程中断时响应体的业务码为 `202`，`data` 含 `accepted`、`requestId` 和 `streamId`。客户端用 `GET /api/agent/requests/{requestId}` 恢复，按需重连事件流。相同 ID 再提交会返回冲突，切勿改用新 ID 重放写操作。
- **补充要求**　普通模型任务通过 `POST /api/agent/requests/{requestId}/instructions` 接收 `inputId` 和 `text`。Java 脱敏后随专家轮发送。模型返回期间如有新指令，Java 在工具执行或提交成功答复前废止旧租约，沿用原任务重新派发。带补充要求的草稿需用户确认。
- **预算与重试**　普通模型每次领取任务的总时限为 120 秒。每轮校验序列化消息与工具目录合计不超过 256 KiB，每次领取累计申请的输出上限为 6450 token。瞬时模型错误仅就地重试一次，重新获取授权和工具目录，不重放已执行的工具。队列层继续受原有任务期限和调用计数约束。HTTPS 兼容路径仅一轮工具，gRPC 最多三轮，每轮最多两个。
- **观测**　按请求 ID 关联 `agent.route`（入口、模式及原因）、`agent.dispatch`（已提交的模型或规则任务）、`agent.finish`（首段正文毫秒数、总耗时和终态事件）。首段正文耗时按服务端事件计算。未输出正文时为空。事件计时保存在当前 Java 实例中，重启后以持久化请求状态核对结果。

#### 本地复测

在仓库根目录构建后端，再到 `pams-ai` 目录运行隔离测试。需要 JDK 21、Docker、OpenSSL 和 Python 环境。测试使用临时数据库与消息队列。

```bash
mvn -pl pams-backend -Dtest=OrdinaryChatRoutingTest,AgentEventPublisherTest,AgentOrchestratorTurnSensitivityTest,ToolInventoryTest,PolicyGuardEgressTest package
cd pams-ai
uv run --locked pytest -q tests/test_ordinary_turn.py
PAMS_AI_INTEGRATION=1 uv run --locked pytest -q tests/test_integration.py::test_ordinary_chat_contract
```

测试在同一隔离数据库切换两种引擎。读取、附件续读、瞬时 HTTP 408、取消和创建预览使用相同输入。实际创建只在 Worker 路径确认，检查重复确认后的业务记录数。模拟模型无法衡量真实模型的回答质量、成本和延迟。

### 第二阶段 · 迁移多 Agent 调度

- [x] 将任务拆分、专家选择、依赖判断、共享上下文更新、审查和汇总移入 Python。复用现有协作推理接口。
- [x] 约定每个节点的任务 ID、版本、租约、输入引用和回执 ID。Python 提交下一步计划，Java 校验版本并持久化。每个任务只允许一个调度方。
- [x] 遇到等待补参或确认时释放执行资源。恢复后先读取业务回执，遇到结果不明的写入先核对。

**验收**　用“查活动资料 → 生成预览 → 人工确认 → 汇总结果”测试并行读取、专家失败、Worker 重启和重复确认。已完成节点无需重做，业务只提交一次。

#### 调度协议和适用范围

普通协作沿用 Java 的入口升级判断、组织名单与模型绑定。进入协作后，Python 按脱敏目标和启用的专家拆分任务，返回指令、依赖和审查节点。Java 在本地加入原始目标和已授权引用。补充指令重排时沿用同一调度方。原有受控能力计划、未命中试点和存量无标记的任务继续使用 Java 调度。

- `Plan` 生成有序无环图。活动资料和本人待办可拆成两个读取节点。P1 串行，其他模式沿用 Java 并发上限。
- `Advance` 读取任务 ID、事件版本、调度租约和各节点的 ID、依赖键、修订号、尝试号、状态与动作 ID。Python 选择可执行批次和上游证据引用，审查专家结合业务回执汇总，返回的要点顺序优先展示审查结论。Java 负责从本地解析引用、脱敏、渲染状态和保存黑板。
- `agent_run.blackboard_json.pythonScheduled` 固定调度方。Java 加锁复核整份快照，拒绝重复节点、失效租约、越界输入或过期版本。并发结算改变版本时重新取快照。节点尝试的 `inputRefs` 以工作项 ID 为键，记录上游修订号、尝试号和动作 ID，后者为 0 表示没有业务动作。
- 等待期间释放调度租约。确认后使用动作 ID 读取持久化回执。结果不明的动作保留 `NEEDS_RECONCILE`，依赖节点不得抢跑。Python API 无需保存会话内存。服务不可用时不切换调度方，恢复后可从任务详情续跑。

#### 本地复测

使用 JDK 21、Docker、OpenSSL 和项目 Python 虚拟环境。隔离验收使用模拟模型和真实 PostgreSQL、RabbitMQ、Java 及 Python API。协作 RPC 由 Python API 承载，重启测试针对该进程。

```bash
mvn -pl pams-backend -Dtest=DagSchedulerTest,CollaborationRouterTest,MultiAgentBaseTest,SpecialistLoopTest,ControlledExecutionIntegrationTest package
cd pams-ai
python generate_proto.py
python -m pytest -q tests/test_collaboration.py
PAMS_AI_INTEGRATION=1 python -m pytest -q tests/test_integration.py::test_collaboration_contract
```

本次隔离验收中，Responses 与 Chat Completions 均通过查询、创建预览、重复确认与审查。每个协议分别创建一条活动记录，检索、策划和审查各执行一次，审查输入引用已确认的动作 ID。Responses 在等待确认时重启了 Python API。另一个 P3 场景使用双请求同步屏障验证并行读取活动与本人待办，写作专家请求越界工具后失败，审查节点保持排队且尝试次数为零。真实模型质量、延迟和生产切换未在此次验证范围内。

### 第三阶段 · 补齐工具覆盖

gRPC 最多提供 34 个读取工具和 17 个写预览工具。第 52 个工具 `supplyTaskInput` 保留在 Java 表单流程。实际可见范围取决于组织、模式和当前权限。HTTPS 兼容路径仍仅提供活动概览、本人待办和创建活动预览。

本阶段新增的六个写工具均需用户显式确认。Java 将业务操作和回执放在同一事务中，按组织、用户、工具和确认任务 ID 核对结果。同一任务重复确认复用已有的只读续跑请求。重新发起的任务拥有独立的确认令牌。

#### 隔离验收记录

| 工具 | 授权与预览 | 无权或只读 / 预览后撤权 | 重复确认与结果核对 |
| --- | --- | --- | --- |
| `createMember` | `member:manage`，本组织届别和部门，默认干事 | 不列出 / 403 | 一条成员记录，同届同学号再次提交未生成预览。脱敏号码须在成员管理补录 |
| `createSeatLayout` | `seat:edit`，复核活动，锁定本组织模板并校验版本 | 不列出 / 403 | 一份 2 行 3 列布局，无效模板未生成预览。行列各限 1–100，含过道，实际可用座位以编辑器为准 |
| `draftArticleFromActivity` | `article:create` 和 `activity:view`，普通 Worker 只允许本人负责 | 不列出 / 403 | 一份本人名下的 DRAFT，指定其他作者未生成预览。委派请使用稿件管理 |
| `generateActivitySchedule` | `schedule:generate`，按部门、无课表和教学周匹配，确认时复核候选指纹 | 不列出 / 403 | 一条草稿，已发布班次为零。发布另行确认 |
| `previewCreditBatch` | `quality:activity_add`，原生服务逐人复核签到和批次基线 | 不列出 / 403 | 已核验账号一条入账，未核验记录零入账，再次请求未生成重复预览 |
| `publishAnnouncement` | `notice:publish`，展示净化后的公告正文和当前组织全员范围 | 不列出 / 403 | 一条当前发布人名下的公告。投递和已读状态需在通知中心另行核查 |
| `supplyTaskInput` | 原任务的 `POST /api/agent/tasks/{id}/input` | 不进入模型目录 / 授权版本失效后补参返回 403 | 补参保留原任务和动作 ID，确认后只创建一条活动和一个续跑请求 |

隔离测试使用 Python Worker、gRPC、Java、RabbitMQ 和 PostgreSQL，模型使用本地 Responses 夹具。六个工具均核对了确认前后业务表、`agent_business_operation` 成功回执及续跑结果。未验证真实模型的工具选择准确率。升级前生成的座位表清单缺少模板版本，需重新预览。

```bash
mvn -pl pams-backend -Dtest=ToolInventoryTest,GenerateActivitySchedulePreviewTest,DagSchedulerTest,ControlledExecutionIntegrationTest,PolicyGuardEgressTest,OrdinaryChatRoutingTest package
cd pams-ai
python generate_proto.py
PAMS_AI_INTEGRATION=1 python -m pytest -q tests/test_integration.py::test_worker_tool_coverage
```

### 第四阶段 · 对齐记忆、知识库与流式体验

- [x] 记忆命令保留 Java 的用户身份与事务校验。普通 Worker 使用经授权的长期偏好、近期历史和带消息 ID 的早期要求节选。Python 根据上下文窗口压缩历史和工具描述，保留完整参数结构与本轮证据。
- [x] Python 知识库计算优先提取最新补充要求中的查询词，沿用候选分组排序。Worker 按来源编号组织回答。Java 在补充指令后重新检索，在生成前、引用映射前后回源核验权限和内容摘要。
- [x] Responses 和 Chat Completions 支持流式读取。gRPC 普通专家轮次通过 ReportProgress 传递累计正文，Java 按轮次去重并通过 SSE 发布。带附件、使用过工具及知识库回答只在核验后发布，协调摘要不会进入正文流。

**隔离验收（2026-12-26）**　使用本地模型夹具、PostgreSQL 和 RabbitMQ。跨会话新增、替换和忘记偏好后检查实际模型输入，Java 记忆测试另覆盖跨用户与跨组织隔离。两种协议都在首段正文后暂停生成，确认任务仍在运行，再用 Last-Event-ID 续读。回放序号连续，拼接正文与脱敏后的预期一致。取消后未收到后续正文和成功终态。

知识库固定查询集 Recall@5 在 Java 和 Python 均为 1.000。生成期间修改原文或撤销权限，旧回答均未发布。补充要求触发第二次检索，Worker 重启恢复后仅写入一条助手消息和一条检索日志。HTTPS 兼容路径仍在完成时发送全文。暂停 Python 路由时，Java 模型连接或协议报错并降级，本场景只确认新请求回到 Java 和在途任务正常结算。真实供应商模型、生产延迟与放量留到第五阶段验证。

### 第五阶段 · 分批切换与清理

1. **预发**　固定发布包、模型版本和测试数据。核对旧任务、待确认动作、队列、附件及恢复点。使用真实模型复测。
2. **放量**　先只读，再知识库、写预览和协作。每批记录实际引擎、失败率、延迟和回执差异。确认所有符合条件的请求都能进入 Python 后再调整默认路由。
3. **回退**　发现越权、重复写入或回执不一致时停止扩大范围，暂停受影响的写入。新请求切回已验证的兼容路径，在途任务按原引擎和版本结算。结果未知的操作禁止自动重放。
4. **清理**　兼容窗口结束后核对未完成任务和历史回执，确认旧路径无流量，再独立移除 Java 旧推理循环、临时名单和过渡协议。

#### 第五阶段进度（2026-12-26）

[发布预检、统计口径和回退步骤](../scripts/release/README.md#agent-第五阶段分批验收)已纳入发布工具。部署前检查写预览、知识问答名单与模型名单的包含关系。只读清单检查在途任务、附件记录、待确认动作、未投递消息和 Worker 回执。批次报告按组织区分 Java 入口、Worker 实际入队和协作调度。

本地 PostgreSQL、RabbitMQ 和模型夹具通过普通聊天、协作两项跨服务测试。合并两项通过用例的后端日志，共 25 个请求，其中 3 个由 Python 调度协作，2 个等待确认，1 个按预期在越界工具场景部分失败。确认后续跑单列 1 次。清空试点名单后，Java 接手 4 个只读请求和 1 个标准模式预览。原活动仅创建 1 次。清单未检出 Worker 回执关联异常。

#### 真实模型预发验证（2026-12-26，本机隔离环境）

在 `feature@4b01e5c` 上运行 [test_live_provider](../pams-ai/tests/test_integration.py)，1 项通过，用时 89.80 秒，包含临时环境启动和清理。使用 PostgreSQL 18、RabbitMQ 4.2、gRPC 和合成业务数据。通过组织服务接口测试并激活 DeepSeek 的 `deepseek-flash`（`openai_responses`），普通请求、流式工具调用及结果回传共耗时 1642 ms。组织配置版本为 0，供应商底层模型快照未固定。[模型验收记录与 JAR 摘要](audits/agent-live-20261226/staging.json) · [路由与耗时汇总](audits/agent-live-20261226/routing.json)

| 场景 | 首段 / 流结束（ms） | 验证结果 |
| --- | --- | --- |
| 带活动引用的只读查询 | 5635 / 5636 | Python Worker 调用 1 次工具，任务成功 |
| 知识问答 | 1397 / 1398 | 答案包含七天，首条引用对应文档 101，无工具调用 |
| 标准模式写预览 | 2987 / 2987 | 流在等待确认时结束，确认前无写入。重复确认两次只创建 1 条活动，日期正确 |
| 确认后续跑 | 3704 / 3705 | 原模型配置版本续跑成功，未发现 Worker 回执关联异常 |
| 多专家协作 | 22162 / 22162 | Python 调度检索、策划和审查，最终成功，活动总数未增加 |

4 条 Worker 流均通过模型绑定、调用上限、事件序号和 Last-Event-ID 回放校验。5 条流均有结束记录，未发现冲突、孤立请求或无效行。每种场景仅 1 个样本，不能据此判断线上 P95 或供应商稳定性。

候选发布包固定及目标节点预发复测已由项目方确认完成。上表仅为本机记录，目标节点的包摘要和复测报告未随本次更新归档。

#### 四批累计名单演练（2026-12-26，本机隔离环境）

同一后端 JAR、临时数据库及 Worker，先只开放只读模型，随后逐批增加名单并重启后端。每次扩围前检查业务断言和 Worker 回执差异。模拟演练耗时 119.66 秒，DeepSeek 真实模型通过轮耗时 163.22 秒。[逐批路由与模型记录](audits/agent-live-20261226/phased.json)

| 批次 | 流结束耗时（ms） | 核验结果 |
| --- | ---: | --- |
| 只读 | 6479 | Python 模型使用工具 2 次，成功结束 |
| 知识问答 | 3839 | 无工具调用，答案为七天，首条引用为文档 101 |
| 写预览 | 5421 | 等待确认，重复确认只创建一次，续跑 4165 ms 成功 |
| 多专家协作 | 29405 | Python 调度成功，未增加活动 |

早先轮次在知识答案格式和协作补充输入处停止。复测兼容数字与单位之间的空格，明确区分测试标签与实际活动，并提供策划约束。协作等待补充输入不计成功。每批仅一个主请求，尚未证明当前业务组织放量通过。

下一步先按组织核验[只读批次](../scripts/release/README.md#agent-第五阶段分批验收)，再依次推进知识问答、写预览和协作。仍需完成生产性能与异机恢复验证。取得兼容窗口内旧路径零流量及回执对账证据后再独立清理。

## 4. 发布验收记录

批次 8 记录了 2026-12-01 内网站点 V81 切换以及 Python 服务健康检查。下列项目需按本次候选版本补充证据。指标沿用平台技术升级方案第 8 节。

| 验收项目 | 通过条件 | 应留存证据 |
| --- | --- | --- |
| 路由与能力 | 符合条件的组织使用 Python，全部工具及交互入口有验证记录 | 按模式和组织汇总的路由表、工具测试报告 |
| 授权与事务 | 跨租户访问、撤权后执行、绕过确认、重复写入均为 0 | 权限回归、重复投递与确认测试、业务回执 |
| 质量与事件 | Recall@5 ≥ 原基线的 95%，排班硬约束违规为 0，SSE 回放缺漏和重复均为 0 | 固定查询集、排班校验和事件序列 |
| 性能 | 同环境登录、活动列表、排班预览 P95 ≤ 基线的 1.2 倍 | 压测报告，另列 Agent 首段文本和总耗时 |
| 恢复 | 完成兼容版本回退和异机恢复，RPO ≤ 15 分钟，RTO ≤ 2 小时 | 数据库、附件、密钥及在途任务恢复演练记录 |

## 5. 仓库核查入口

以下均为仓库相对路径。Java 类以 `pams-backend/src/main/java/com/pams/module/agent/` 为根目录。

| 用途 | 文件 |
| --- | --- |
| 路由与任务 | `controller/AgentController.java`、`python/PythonAgentJobs.java` |
| Java 编排与工具准入 | `service/AgentOrchestrator.java`、`core/ToolContractPolicy.java` |
| 协作 | `orchestration/CollaborationRouter.java`、`orchestration/Blackboard.java`、`provider/TaskProviderRegistry.java` |
| Python 执行 | `pams-ai/concerto_ai/` 下的 `worker.py`、`orchestration.py`、`model.py`、`collaboration_grpc.py` |
| 工具清单 | `pams-backend/src/test/java/com/pams/module/agent/core/ToolInventoryTest.java` |
| 方案与发布记录 | `docs/Concerto-平台技术升级方案.md`、`docs/Concerto-平台升级-批次5.md` 至 `批次9.md` |

# Concerto AI

Java 按组织、模式、引用和模型可用性选择聊天执行路径。受理时选择引擎和输入版本，提交文本经过 `PolicyGuard` 脱敏后经 TLS 发给成功领取任务的 Worker。Java 保存会话和终态，通过已有 SSE 向工作台发送进度及结果。Python API 和 Worker 复用同一镜像，分别设置 API 进程数和 Worker 的 AMQP 预取并发。

队列只携带派发引用，stub 使用 [v1](contracts/agent-dispatch-v1.schema.json)，模型任务使用 [v2](contracts/agent-dispatch-v2.schema.json) 和独立工作队列。Java 在回调时复核用户和组织、授权版本、取消状态、派发版本、尝试号和租约。HTTP 回写提交后 Worker 才确认消息。Worker 退出后数据库按租约恢复任务，重试使用新派发版本。超出重试上限写入死信派发记录。 [v1 内部接口](contracts/internal-v1.openapi.json) · [v2 模型接口](contracts/internal-model-v2.openapi.json)

## 单机编排

Maven 从 [local_runtime.py](concerto_ai/local_runtime.py)、[inference_policy.py](concerto_ai/inference_policy.py) 和 [knowledge_core.py](concerto_ai/knowledge_core.py) 打包单机编排、推理策略及知识库计算模块。更新任一模块后需要重新构建后端 JAR。测试和直接运行 JAR 需要 Python 3.12–3.14，可设置 `PAMS_AGENT_PYTHON_BIN`。后端 Docker 镜像自带解释器。

未启用远程 Worker 或请求不满足外发条件时，后端通过标准输入输出调用本机 Python。Python 决定离线规则模式的工具选择、普通对话的协作升级和专家调用轮次、补充指令后的续跑、知识问答策略和协作节点顺序。协作规划与调度和 gRPC 服务共用实现。Java 持有模型连接、执行授权工具、复核来源、落库并推送事件。显式记忆命令由 Java 直接处理。单机解释器启动失败时请求失败，不切到其他模型服务。

`agent.route` 中的 `python_local` 表示单机编排，`python` 表示远程队列入口。协作调度分别记录 `python_local_collab` 和 `python_collab`。原有组织名单控制远程服务及凭据外发范围。存量远程任务继续通过原服务恢复，已持久化的受控计划和无 Python 标记的历史任务保留原执行方式。

### 推理策略与执行边界

单机推理策略在 [inference_policy.py](concerto_ai/inference_policy.py) 中维护。它接收经授权的上下文、已固定版本的提示词和允许使用的工具，生成模型输入、上下文保留顺序、工具正文节选和失败处理指令。普通调用最多尝试两次，可退回离线规则。远程专家调用失败后直接报错。受控规划仅在输出校验不通过时允许一次修复。Java 独立校验模型、输出上限、消息顺序、工具权限、来源和业务回执。

单机模型请求由 Python 组装 Responses 或 Chat Completions 请求体。Java 持有服务地址和密钥，负责网络传输、协议解析、超时取消和 SSE 事件发布。请求体可能包含经授权的正文、工具结果和原生协议状态，只通过本机标准输入输出传递。禁止记录管道内容。远程 Worker 沿用独立的授权和凭据外发配置。

每个有状态的单机轮次独占解释器。无状态策略调用独占一次管道交互，最多保留 4 个空闲进程，未限制活跃进程数。交互失败或超过 5 秒时销毁对应进程。修改随包脚本后需重新构建并重启后端。并发隔离与失败恢复由 `LocalPythonPolicyTest` 验证。

## 3C 模型与人工确认

Python 协调 Agent 提炼用户目标，Java 复核模型摘要并再次脱敏，查询专家随后选用活动概览或本人待办工具。Java 用当前权限执行只读查询并裁剪、脱敏结果。模型任务的 Worker 使用租约领取指定组织和服务商版本的凭据，按 Java 审批的 IP 连接 HTTPS，并校验配置域名的证书。规则任务的旧版凭据接口只验证租约，成功返回空响应。支持 Responses 和 Chat Completions，模型请求使用有界历史，受限历史会在构建快照时剔除。模型摘要、工具事实与应答分别经过 Java 的出站或回写处理。

额外配置写操作试点组织后，标准模式可为创建活动生成补全表单或待确认清单。等待时 Java 保存待办并关闭当前 SSE 流，Worker 释放租约。确认时 Java 核验当前授权和确认令牌，在同一事务执行创建、保存业务回执和登记唯一续跑。原请求状态和确认回执都带有续跑请求与新流，工作台从持久会话恢复。知识问答和带附件引用的聊天分别按问答名单与 gRPC 条件分流，试点外的标准模式使用单机 Python 编排。

## 普通对话上下文与流式输出

记忆开关、查看、记住和忘记由 Java 在普通路由前处理。Worker 每次准备模型输入时只收到当前用户、当前组织允许使用的偏好。Java 过滤受限轮次、记忆命令、带来源的历史和知识问答，按配置提取早期要求。Python 按 UTF-8 字节估算消息和工具目录开销，预留输出空间，优先移除早期整轮历史，再缩短过长的工具描述。工具参数结构和当前证据不能截断，仍超限时停止生成。

Responses 与 Chat Completions 都请求流式响应，兼容直接返回完整 JSON 的服务。普通 gRPC 专家轮次允许提前发布时，Worker 使用同一轮次 ID 向 `ReportProgress` 提交累计文本。Java 复核租约、取消和权限，暂存末尾未结束的数字，按脱敏后前缀的长度和摘要去重。SSE 使用 `Last-Event-ID` 续读，跨轮次替换草稿，最终以 `MESSAGE_DONE` 为准。协调摘要不发布，附件、已执行工具的回答和知识问答等待最终核验。HTTPS 兼容路径仍在完成时发送正文。

更新共享 proto 后运行 `uv run --locked python generate_proto.py` 并重建两端。旧端未声明提前发布能力时沿用完成时回写。无需新增数据库迁移。

## 隔离验收

在仓库根目录构建 Java，再进入 `pams-ai`。交叉测试需要 Docker、OpenSSL、JDK 21，用随机端口、临时账号和本地证书启动真实 PostgreSQL、RabbitMQ、Java、Python API 和 Worker。

```bash
mvn -B -pl pams-backend -DskipTests package
cd pams-ai
uv sync --locked
uv run --locked python generate_proto.py
uv run --locked ruff check generate_proto.py concerto_ai tests
uv run --locked pytest -q
PAMS_AI_INTEGRATION=1 uv run --locked pytest -q tests/test_integration.py
PAMS_AI_INTEGRATION=1 PAMS_AI_TEST_COMPUTE_TRANSPORT=https uv run --locked pytest -q tests/test_integration.py
```

Python gRPC 桩由仓库级 Protobuf 契约生成。镜像构建从仓库根目录执行 `docker build -f pams-ai/Dockerfile .`。 [共享契约](../contracts/README.md)

## 预发配置

- 用现有 PostgreSQL 迁移入口更新到 V81。运行使用 `postgresql` profile 与运行角色。V78 的待处理 stub 任务保留 v1 兼容契约。
- 合并 `docker-compose.postgresql.yml` 和 `docker-compose.agent-python.yml`。通过 `PAMS_RABBIT_HOST` 和 `PAMS_RABBIT_PORT` 指定内部网络可达的 AMQPS Broker。Java 使用可发布与声明拓扑的账号和 PKCS#12 信任库，Worker 使用仅能消费工作队列的账号和 CA 文件。Java Worker 接口与 Python API 分别配置服务令牌，服务证书 SAN 覆盖实际 DNS 名。Python API 容器以 UID 10001 读取自己的证书文件，各内部 TLS 端口都只在服务网开放。
- 用 `PAMS_AGENT_PYTHON_ORG_IDS` 配置 stub 组织，用 `PAMS_AGENT_PYTHON_MODEL_ORG_IDS` 配置模型测试组织。模型路由需要 `PAMS_AGENT_PYTHON_EXPORT_CREDENTIALS=true`、`PAMS_AI_MODEL_WORKER_ENABLED=true` 及组织已选用的 HTTPS 服务商。Worker 的 RabbitMQ 账号需要能够消费 v2 工作队列，使用私有 CA 时可设置容器内的 `PAMS_AI_MODEL_CA_FILE`。模型测试组织没有默认服务商时，只读请求使用 stub。
- 共享模型 Worker 在任务运行时会收到服务商密钥。租约限制向 Java 领取凭据，服务商密钥的有效期和额度由服务商管理。预发配置按组织使用专用推理密钥，并在服务商支持时限制模型和用量。
- `PAMS_AGENT_PYTHON_WRITE_ORG_IDS` 必须是模型组织列表的子集，默认留空。HTTPS 标准模式可预览创建活动。gRPC 标准模式按能力清单开放更多写预览及明确授权的 Word 草稿保存，由 Java 核验权限与回执。确认后的续跑使用同一服务商版本及只读模式。 [批次 7 工具目录与草稿](../docs/Concerto-平台升级-批次7.md)
- gRPC 目录上限为 34 个读取工具和 17 个写预览工具。新增成员、创建座位表、本人推文草稿、活动排班草稿、批量加分及全员公告均需显式确认。按教学周排班时填写 `semesterStartDate`（第一教学周的周一）。补参沿用原任务表单，模型不可调用 `supplyTaskInput`。[第三阶段验收与兼容性说明](../docs/Concerto-Agent智能层全面迁移到Python.md#第三阶段--补齐工具覆盖)
- 清空 Agent stub、模型、写入和问答组织列表可停止新聊天进入 Python。保留 Worker、凭据导出和原服务商版本处理既有任务。退出 Worker 前同时检查 `QUEUED`、`RUNNING`、`WAITING_INPUT` 和 `WAITING_CONFIRM`，确认类任务仍可能登记续跑。

[Compose 配置](../docker-compose.agent-python.yml) · [数据库迁移](../scripts/postgresql/README.md) · [生产放量与在途任务处置](../docs/Concerto-批次4生产放量操作手册.md)

## 同步计算 gRPC

Compose 的 `ai-api` 通过内部 TLS 端口 `8445` 提供排班和知识库计算，通过 `8443` 兼容 HTTPS 客户端。升级 Python 镜像后，设置 `PAMS_AI_COMPUTE_GRPC_ENABLED=true` 并重新创建后端容器，即可为已启用 Python 计算的组织使用 gRPC。改回 `false` 并重新创建后端容器可恢复 HTTPS。

独立运行时，在 Python 设置 `PAMS_AI_GRPC_PORT`。在 Java 设置 `PAMS_AI_COMPUTE_GRPC_URL=https://<计算服务主机>:<端口>`、`PAMS_AI_COMPUTE_GRPC_CA` 和 `PAMS_AI_COMPUTE_GRPC_ENABLED=true`。两端使用专用的 `PAMS_AI_API_TOKEN`，证书 SAN 须匹配实际访问主机。gRPC 并发预算使用 `PAMS_AI_GRPC_WORKERS`，默认 4。

分别验证 Java 的 `/api/ready` 与 Python 的 gRPC 健康状态。Compose 已挂载 CA 时，可以从服务网络验证证书、身份和计算端口。

```bash
docker compose -f docker-compose.postgresql.yml -f docker-compose.agent-python.yml exec ai-api \
  python -m concerto_ai.compute_grpc ai-api:8445 /run/knowledge-ca/ca.crt
```

[批次 2 接口与验收](../docs/Concerto-平台升级-批次2.md)

## Worker gRPC

应用 PostgreSQL V81 后，使用 `PAMS_AI_WORKER_GRPC_ENABLED=true` 开启 Java 内网 TLS 端口 `8446`。为 Agent Worker 和索引 Worker 分别配置至少 32 个字符的 `PAMS_AI_AGENT_GRPC_TOKEN` 和 `PAMS_AI_INDEX_GRPC_TOKEN`。两者各自只能访问对应的 gRPC 服务。Worker 继续使用现有 Java CA，证书 SAN 须包含实际访问主机。

Compose 使用 `PAMS_AI_AGENT_TRANSPORT` 和 `PAMS_AI_INDEX_TRANSPORT` 分别选择 `https` 或 `grpc`，默认 `https`。独立运行时在每个 Worker 设置 `PAMS_AI_JAVA_TRANSPORT=grpc`、`PAMS_AI_JAVA_GRPC_URL=https://<Java 主机>:<端口>`、相应的服务令牌及 `PAMS_AI_CA_FILE`。可通过切回 HTTPS 并重建对应 Worker 回退协议。RabbitMQ 投递和任务状态由同一套 Java 服务维护。

[批次 3 接口、兼容配置与验收](../docs/Concerto-平台升级-批次3.md)

## 知识库问答推理

为 gRPC 模型 Worker 设置 `PAMS_AI_KB_ANSWER_WORKER_ENABLED=true`，再用 `PAMS_AGENT_PYTHON_KB_ORG_IDS` 选择已启用 Python 模型的组织。默认关闭。Java 按当前权限取数和回填引用。启用 Python 知识库计算的组织由 Python 改写检索词并排序，Worker 基于确定编号的证据生成回答。Java 在模型调用前记录原文摘要，在发布前重新读取来源并校验权限和摘要；原文变化或撤权时丢弃生成结果。执行中补充指令会触发重新检索。清空问答组织名单将新问答切回单机 Python 编排，停用 Worker 前先处理已经受理的任务。 [批次 5 配置与回退](../docs/Concerto-平台升级-批次5.md)

## 协作推理

`PAMS_AI_COLLAB_GRPC_ENABLED=true` 在 `ai-api:8447` 启用协作推理监听。配置独立的 `PAMS_AI_COLLAB_GRPC_TOKEN` 和 `PAMS_AGENT_PYTHON_EXPORT_CREDENTIALS=true`。`PAMS_AI_COLLAB_GRPC_WORKERS` 默认为 2。组织模型使用私有 CA 时，通过 `PAMS_AI_COLLAB_MODEL_CA_FILE` 指定 `ai-api` 容器可读取的 CA 文件。

`PAMS_AGENT_PYTHON_COLLAB_ORG_IDS` 启用有组织级模型的协作专家、预览审查和受控规划。普通多专家协作通过同一服务的 `Plan` 和 `Advance` 完成规划与分批调度，`Infer` 继续执行已授权的模型请求。Java 校验节点版本、保存进度、执行工具并处理确认与回执。受控能力计划保留原执行路径。 [批次 6 启用与回退](../docs/Concerto-平台升级-批次6.md)

升级时先部署包含两个新 RPC 的 Python API，再部署 Java。关闭组织名单仅影响新任务的调度选择。在途 Python 协作任务仍需要新版服务，请在回退服务前完成或取消这些任务。修改共享 proto 后在本目录运行 `python generate_proto.py`。构建后端 JAR 后，可用 `PAMS_AI_INTEGRATION=1 python -m pytest -q tests/test_integration.py::test_collaboration_contract` 单独验收协作链路。

## 知识库计算与重建

本机与远程 Python 使用同一份查询改写、分词、候选排序、引用筛选和文档分块算法。关闭远程服务或返回的计算结果未通过校验时，Java 使用本机 Python 计算。Java 负责 SQL 权限范围、校验候选序号与分块范围、引用回源及持久化。本机切块只传递保留句末标点与换行位置的等长掩码，原文由 Java 按 Unicode 码点截取。批量重建在每个知识源内复用解释器。

- 设置 `PAMS_AGENT_KB_PYTHON_ENABLED=true`，在 `PAMS_AGENT_KB_PYTHON_ORGS` 中填入试点组织 ID。Compose 增加 `--profile knowledge`，并将能验证 `ai-api` 的 CA 文件 `ca.crt` 放入 `PAMS_AI_KNOWLEDGE_CA_DIR`。
- 独立队列为 `concerto.knowledge.python.v1.work`，索引 Worker 默认并发 1。可通过 `PAMS_AI_INDEX_AMQP_URL` 配置该 Worker 的 AMQPS 消费账号，并用 `PAMS_AI_INDEX_WORKER_CONCURRENCY` 调整单进程预算。消息携带任务和派发标识，Worker 凭租约逐篇领取段落并提交分块位置。
- 灰度组织的每日全量重建自动入队。有 `kb:index:manage` 的用户也可以调用 `POST /api/kb/reindex/jobs`，通过 `GET /api/kb/reindex/jobs/latest` 查看任务与 `activeVersion`。当前分块在新版本完成校验并提交前保持可检索。租约失效或重建期间发生增量索引写入时，会重新领取并生成快照，最多尝试四次。
- 临时关闭 `PAMS_AGENT_KB_PYTHON_ENABLED` 可切换到本机 Python 计算和每日同步重建。需要立即补索引时，可调用 `POST /api/kb/reindex`。已启用索引仍由 Java 使用 PostgreSQL 继续服务。
- 交叉测试使用固定的合成中文问句和人工标注来源，在 PostgreSQL 上对比本机 Python 和远程 Python 的 Recall@5。同一测试覆盖暂存结果、过期租约、并发索引更新、跨租户隔离及引用回传前撤权。内网语料基线请在预发环境另行复测。

[内部 OpenAPI](contracts/internal-knowledge-v1.openapi.yaml) · [重建消息 Schema](contracts/knowledge-dispatch-v1.schema.json)

## 无课表与活动排班

- 设置 `PAMS_SCHEDULING_PYTHON_ENABLED=true`，并在 `PAMS_SCHEDULING_PYTHON_ORGS` 填入试点组织 ID。Compose 复用 `ai-api` 的令牌和 `PAMS_AI_KNOWLEDGE_CA_DIR`。独立运行 HTTPS 兼容模式时，设置 `PAMS_SCHEDULING_PYTHON_URL` 为内部 HTTPS 地址，路径以 `/internal/scheduling/v1/` 结尾，并配置 `PAMS_SCHEDULING_PYTHON_CA`。数据库继续使用 PostgreSQL V80。
- Java 读取并校验课表文件，向 Python 发送无姓名的周次位图或候选序号。内部调用限时两秒。服务不可用时由 Java 使用同一输入进行计算。
- 试点排班预览输出 `inputVersion` 和 `unassignedReasons`。计算完成后，Java 再加锁复核当前权限、输入和预览指纹。期间发生变化时，重新预览后才能保存。发布时复核重叠班次与候选账号，自动草稿还会校验当前无课表。
- 局部导入失败时可以下载本次成功文件的结果，排班仍使用上一次完整导入的无课表。关闭 `PAMS_SCHEDULING_PYTHON_ENABLED` 可恢复原 Java 路径。
- 跨服务测试覆盖周次、同部门同名账号、重叠班次、局部导入失败、并发保存和撤权。登录、活动列表和排班预览的正式 P95 验收依赖批次 0 的预发基线。

[内部 OpenAPI](contracts/internal-scheduling-v1.openapi.yaml)

## 第五阶段真实模型预发验证

使用当前候选后端 JAR 和 Python 源码，在本机创建一次性 PostgreSQL、RabbitMQ、测试组织和合成数据。先在仓库根目录构建 `mvn -f pams-backend/pom.xml -DskipTests package`。以下命令在 `pams-ai` 的 Python 虚拟环境中执行，要求 Docker、OpenSSL、Java 21 和 gRPC。

```bash
# 本地模拟，只验证验收流程
PAMS_AI_INTEGRATION=1 python -m pytest -q tests/test_integration.py::test_staging_rehearsal

# 明确启用供应商调用，会产生模型费用
PAMS_AI_INTEGRATION=1 PAMS_AI_LIVE=1 python -m pytest -q tests/test_integration.py::test_live_provider
```

真实调用从仓库根目录未跟踪的 `.env` 读取 `PAMS_AGENT_MODEL`、`PAMS_AGENT_PROTOCOL`、`PAMS_AGENT_BASE_URL` 和 `PAMS_AGENT_API_KEY`。也可用 `PAMS_AI_LIVE_ENV` 指向单独的本地配置文件。每行一个 `KEY=value`，不展开变量。使用可信的公网 HTTPS 服务，协议为 `openai_responses` 或 `openai_chat_completions`。不要启用 pytest 的局部变量输出或上传原始日志。

验收先调用组织服务的连接、流式工具往返、保存和激活接口。初始只开放模型只读查询，验证带活动引用的请求。随后依次加入知识问答、写预览和多专家协作名单，每批沿用同一数据库和 Worker，重启测试后端加载累计名单。任一批业务断言失败或清单出现回执差异即停止。依次验证知识库回源引用、创建活动预览、重复确认和续跑、Python 多专家调度，并复核 Worker 模型版本、调用上限和 SSE 回放。只向临时数据库写入测试业务数据。成功后在该用例的 pytest 临时目录生成 `staging.json`，记录来源、模型配置版本、后端 JAR 摘要和验收指标。只将 `source=live` 的通过记录作为真实模型证据，另用 [批次统计脚本](../scripts/release/README.md#agent-第五阶段分批验收) 分别统计同目录的 `java.log`、`java-kb.log`、`java-write.log`、`java-collab.log`。此项不覆盖目标部署节点的网络、容量、恢复及正式放量。

# Concerto 技术框架改造批次计划

依据 [Concerto 项目技术框架 PRD v0.4](Concerto-项目技术框架PRD.md)，将五个实施阶段拆成十二个修改批次。PRD 对应代码基线为 `feature@b6b1666`，本计划编制于 2026-11-27。

生产发布依次经过现有 MySQL 预发验证、独立切换 PostgreSQL、RabbitMQ 与 Redis 验收、Java Agent SSE，以及按组织接入 Python。一个批次可拆成多个 PR。每次推广使用已通过预发的发布清单，按批次核对验收证据和恢复路径。

## 批次 0 现有架构的 CI/CD 与基线

- **改动**：复用现有 Maven 测试、`npm ci`、Web 单测和生产构建，为 `feature` 推送和 PR 添加检查。扩展候选构建和内网部署入口，以提交 SHA、镜像 digest、Compose 配置及适用的数据库和消息兼容版本生成发布清单。沿用 `deploy.sh` 的部署职责，补部署互斥、存活、就绪、HTTPS 冒烟和恢复记录。
- **验收**：用现有 Java、Web 和 MySQL 连续两次完成自动预发部署及实际内网 HTTPS 冒烟，演练一次失败发布恢复。记录线上数据规模，以及固定数据和负载下的登录、活动列表、排班预览 P95 与中文查询质量基线。
- **实施入口**：[镜像工作流](../.github/workflows/build-push-images.yml) · [部署脚本](../deploy.sh) · [Compose](../docker-compose.yml)

## 批次 1A PostgreSQL 空库与迁移角色

- **改动**：添加 PostgreSQL JDBC、Flyway 模块和独立迁移目录 `db/migration-postgresql`。以 V74 等价结构初始化空库，后续版本自 V75 递增。区分空库种子和历史导入模式。由部署锁内的一次性任务迁移，Java 运行角色检查连接与兼容的结构版本。
- **验收**：使用真实 PostgreSQL 运行空库迁移并核对关键约束。验证迁移角色和运行角色的权限边界，验证只读候选能够启动，并关闭启动租约续期、业务初始化写入、定时任务和消费者。完整的只读业务冒烟在 1B 方言适配完成后执行。
- **实施入口**：[后端配置](../pams-backend/src/main/resources/application.yml) · [后端依赖](../pams-backend/pom.xml)

## 批次 1B PostgreSQL 方言与业务回归

- **改动**：移植通知、公告、Agent 租约、排班和签到等路径的原生 SQL，核对 upsert、行锁、软删、唯一性、空值、大小写、中文排序和时间语义。验证 `pg_trgm` 与一至两个汉字的限范围匹配，按查询结果选定上线索引。同步 Compose、环境变量示例、Windows 启动、演示种子、S5 和通知验收入口。
- **验收**：以真实 PostgreSQL 覆盖通知合并去重、Agent 租约竞争、排班发布和签到并发。通过登录、组织切换、附件、Agent 回执和跨租户回归。用批次 0 的固定中文查询集对比召回率与延迟。
- **实施入口**：[通知验收](../scripts/notification-acceptance/README.md) · [Agent S5 验收](../scripts/agent-s5/README.md) · [PostgreSQL 迁移要求](Concerto-项目技术框架PRD.md#41-数据模型与查询适配)

## 批次 1C 存量导入、灾备与生产切库

- **改动**：开发按稳定主键可重跑的导入与对账，检查源库 Flyway 版本、校准序列，记录数据转换、拒绝记录和耗时。将数据库恢复点与附件快照、AI 密钥版本、发布清单关联，验证异机基础备份和连续 WAL 归档。
- **预发验收**：用脱敏数据做全量导入，对账关键表行数、主键范围、规范化摘要和业务汇总，抽查附件与密钥解密。演练开写前回切、开写后恢复及异机恢复。暂定 RPO ≤ 15 分钟、RTO ≤ 2 小时。全量导入和对账超出维护窗口时，先验证增量同步。
- **生产切换**：停止 MySQL 写入和后台处理，排空或记录在途任务，备份并完成最终导入。只读冒烟和对账通过后登记 PostgreSQL 开写时间，再启用写入及后台处理。开写前可恢复原 MySQL 和原发布清单。开写后使用已验证的 PostgreSQL 兼容清单恢复应用。若首切只有候选版本支持 PostgreSQL，按预发已演练的流程停写、保全数据库并前滚修复。若需回切 MySQL，先完成增量回灌及数据库、附件、密钥对账。
- **实施依据**：[迁移演练与生产切换](Concerto-项目技术框架PRD.md#42-迁移演练与生产切换) · [备份与异机恢复](Concerto-项目技术框架PRD.md#43-备份与异机恢复)

## 批次 2A RabbitMQ 与通知投递

- **改动**：复用通知 Outbox 和投递账本。业务事务内记录任务和 Outbox，发布时关联 broker 确认与不可路由退回。实现任务原子领取、租约、派发版本、重试、死信及授权重放。切换通知入口前排空或归并待处理记录，确保每个任务只有一个处理入口。
- **验收**：注入 broker 断连、不可路由、重复投递和消费者中途退出。验证补投、积压告警、租约恢复及失效尝试的回写拒绝，重复业务写入为 0。
- **实施入口**：[通知 Outbox Worker](../pams-backend/src/main/java/com/pams/module/notification/service/NotificationOutboxWorker.java) · [异步任务要求](Concerto-项目技术框架PRD.md#51-异步任务)

## 批次 2B Redis 限流与缓存

- **改动**：先迁移登录和组织注册限流，再接入可回源的组织读缓存。Redis 原子更新计数和过期时间，Java 同步维护 Caffeine 本地计数和锁定窗口。缓存按组织及适用的授权版本隔离，业务提交后失效，故障时限制回源并发。
- **验收**：覆盖并发计数、Redis 断连、满载和冷缓存恢复。降级时已有计数及锁定窗口持续生效，核心 API 通过冒烟。恢复后继续检查本地锁定，直至窗口到期。
- **实施入口**：[登录限流](../pams-backend/src/main/java/com/pams/security/LoginRateLimiter.java) · [组织注册限流](../pams-backend/src/main/java/com/pams/module/org/service/OrgRegisterRateLimiter.java)

## 批次 3A Java Agent SSE

- **改动**：保留 Java 引擎，通过现有聊天受理返回 `streamId`，新增事件订阅接口。实现按序入队、回放与实时衔接、游标重连、快照恢复、心跳和撤权断流。复用通知流的请求方式，配置宿主机和容器 Nginx。保留 STOMP 上的任务状态和授权变更事件。
- **验收**：用 Java stub 经实际内网 HTTPS 验证首段输出、空闲心跳、并发产出和重连。有效回放窗口内缺漏和重复均为 0。覆盖缓存缺失、完成、失败、取消、人工等待、令牌失效和撤权。
- **实施入口**：[Agent 控制器](../pams-backend/src/main/java/com/pams/module/agent/controller/AgentController.java) · [Web 通知订阅](../pams-web/src/hooks/useNotificationStream.ts) · [容器 Nginx](../pams-web/nginx.conf)

## 批次 3B Python 服务与任务契约

- **改动**：建立 `pams-ai/`，API 与 Worker 共用镜像，分别配置并发。提交依赖锁文件、内部 OpenAPI 和队列 JSON Schema。使用 stub 串起 Java 受理、RabbitMQ 派发、Worker 领取和续租、Java 回写及 SSE。接入服务身份、TLS、最小任务数据、`PolicyGuard` 和按任务受限领取模型密钥的接口。
- **验收**：CI 覆盖 PRD 的 Python 最低版本和部署版本，执行锁定依赖安装、静态检查、pytest 及跨服务契约测试。验证 Worker 重启恢复、消息版本兼容、取消、过期租约和越权回写。检查队列和日志中的模型密钥及业务上下文边界。
- **实施入口**：[Agent 出站策略](../pams-backend/src/main/java/com/pams/module/agent/core/PolicyGuard.java) · [AI 与算法迁移要求](Concerto-项目技术框架PRD.md#3-ai-与算法迁移)

## 批次 3C Python 模型与 Agent 编排

- **改动**：接入 Responses 和 Chat Completions、上下文处理、工具选择和多 Agent 编排。按组织开启路由并为单次运行固定引擎和输入版本。Java 复核当前授权、确认内容和幂等键并执行业务写入。人工等待时保存续跑引用并释放 Worker，确认后登记唯一续跑任务和新的输出流。
- **验收**：在受控环境验证 stub 和真实模型、取消与重启。用测试模型核对实际发出的请求，覆盖敏感内容脱敏、受限内容拦截和 Python 生成摘要的出站复核。重复确认仅创建一次续跑，撤权后停止相关业务操作。

## 批次 3D Python 知识库计算

- **改动**：迁移文档分块、关键词处理、结果排序、引用组织和批量重建。复用 1B 的 PostgreSQL 授权召回，Java 管理文件、索引版本和可见范围。索引任务使用独立队列和并发预算。
- **验收**：在固定中文查询集上，Recall@5 达原基线的 95% 以上。引用来源均可由当前用户访问。覆盖索引版本切换、重建恢复，以及检索后撤权时的结果回传。

## 批次 3E Python 无课表与活动排班计算

- **改动**：通过限时内部 HTTP 调用迁移周次、空闲时段和班次候选生成。输入约束和候选数据带版本，输出记录输入版本及未分配原因。Java 在持锁事务前完成 Python 计算，在事务内复核输入版本、当前班次、权限和预览指纹后保存或发布。
- **验收**：硬约束违规为 0，覆盖同名成员、周次、重叠班次、部分导入失败和并发变更。按批次 0 的同配置、同数据和同负载复验，登录、活动列表和排班预览 P95 均在基线的 1.2 倍以内。
- **实施入口**：[无课表生成器](../pams-backend/src/main/java/com/pams/module/schedule/generator/NoClassScheduleGenerator.java) · [活动排班服务](../pams-backend/src/main/java/com/pams/module/routine/service/ActivityScheduleService.java)

## 批次 4 生产放量与旧实现清理

- **改动**：推广已在内网预发验收的发布清单，按组织逐步增加 Python 路由范围。跟踪模型用量、任务失败、SSE 重连和知识库、排班质量。稳定期结束后，单独提交旧 Java 算法和临时路由的清理 PR。
- **验收**：放量前验证关闭 Python 新任务入口后对运行中、等待中及结果不确定任务的处置路径。清理前核对旧引擎的待续跑任务，执行累计检查并复验发布、恢复和运维指引。
- **操作入口**：[生产放量操作手册](Concerto-批次4生产放量操作手册.md) · [按组织观察查询](../scripts/postgresql/batch4-rollout-status.sql)
- **实施依据**：[CI/CD 与上线门禁](Concerto-项目技术框架PRD.md#6-cicd-与上线门禁) · [可运维要求与验收标准](Concerto-项目技术框架PRD.md#7-可运维要求与验收标准)

## 批次依赖与开工条件

- **首个 PR**范围为批次 0 的 `feature` 推送与 PR 检查。复用现有 Maven、Web 单测和构建命令。后续 PR 接通发布清单、内网预发和恢复。
- **进入 PostgreSQL 阶段前**确认迁移账号、数据规模、维护窗口、备用恢复环境及回退期。1A 和 1B 是 1C 切库的前置验收。
- **进入中间件阶段前**确认维护负责人和备份位置。2A 与 2B 可并行开发，各自完成故障验收。
- **进入 Python 阶段前**确定模型出站策略、用量预算和灰度组织。3A 先验证 Java Agent SSE，3B 在同一契约上接通 Python。3C 和 3D 复用 3B 的任务链路。3E 的样例与 Java 事务边界梳理可提前，服务接入复用 3B 的 Python 基线。
- **每批发布记录**保存提交 SHA、镜像 digest、数据库和消息兼容范围、测试与内网冒烟结果，以及适用的恢复版本或操作记录。生产维护窗口和灰度范围按预发实测及评审结果确定。

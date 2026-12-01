# Concerto 平台升级批次 8 · 预发验收与生产切换

2026-12-01

[平台技术升级方案](Concerto-平台技术升级方案.md#8-全量验收标准) · [批次 7](Concerto-平台升级-批次7.md) · [生产放量操作手册](Concerto-批次4生产放量操作手册.md)

## 发布候选

候选源提交为 `9588eaefc33a220583c981b3c18c9f9cd2f43dcf`。累计 CI 八项检查全部通过，覆盖 Java、Web、Protobuf、Python 3.12 和 3.14、PostgreSQL 和 Redis，以及 Java/Python 的 gRPC 与兼容 HTTPS 联调。 [累计 CI](https://github.com/RanranCoder/Concerto/actions/runs/46481805396)

`feature` 的镜像工作流已生成 GHCR 和 ACR 发布包。两份包均通过 `bundle.py verify --candidate`，源提交、各镜像 digest 及兼容范围一致。完整部署要求 PostgreSQL V81，RabbitMQ 接受通知 v1、Agent v1/v2 和索引 v1。内网预发选用部署节点可访问的发布包，生产推广时沿用所验收的同一份包。 [候选包工作流](https://github.com/RanranCoder/Concerto/actions/runs/46482678100)

| 候选发布包 | `release.json` SHA-256 |
| --- | --- |
| GHCR | `76744479f380110a268c5b2573ced9aea7e40cad4235a5c44bdf14c37b8d443f` |
| ACR | `9964c8720fe44df6fb8929d1749becc2fedfb802e0bbee8fb48ce4632999314a` |

## 本地隔离证据

- 用 GHCR 候选包在隔离 Compose 项目执行两次 gRPC 部署。随后使用同一组镜像切回兼容 HTTPS，再恢复 gRPC。四次均通过 PostgreSQL V81 预检、受信任的本地 HTTPS 首页及 API 冒烟，以及计算服务、Agent Worker 和索引 Worker 的就绪检查。V81 试库可运行在途任务只读盘点。 [盘点查询](../scripts/postgresql/batch4-rollout-status.sql)
- 使用合成 HTTPS 模型、PostgreSQL 和 RabbitMQ 完成 gRPC 及兼容 HTTPS 业务联调。固定中文查询集的 Java 与 Python Recall@5 均为 **1.000**。用例验证排班约束和超时降级、受限文档与引用、SSE 回放、重复投递及人工确认。gRPC 用例还验证 Word 草稿回执。
- PostgreSQL 18.7 本地恢复演练使用仓库脚本验证基础备份及 WAL 归档。停止源容器后，独立恢复容器回放到命名恢复点。恢复点前的写入存在，之后的写入未回放，提升后可安全分配新主键并写入。恢复容器启动到写入成功耗时 **3.67 秒**。

性能使用与批次 1 相同的合成请求夹具，三项各采集 50 个样本。负载 SHA-256 为 `4cc98929fe8f0f8334d8663d84c83de9aefa52796553bdb0e40eadc57eec70c9`。以下为本地回归对照，内网预发仍需在同环境、同数据和同负载下重测。 [批次 1 本地基线](Concerto-平台升级-批次1.md#基线复现) · [发布性能复测](../scripts/release/README.md#发布前后性能复测)

| P95 | 批次 1 本地 HTTPS 基线 | 候选本地 HTTPS | 候选本地 gRPC | gRPC 基线倍数 |
| --- | ---: | ---: | ---: | ---: |
| 登录 | 250.13 ms | 254.59 ms | 263.34 ms | 1.05 |
| 活动列表 | 41.36 ms | 41.46 ms | 43.78 ms | 1.06 |
| 排班预览 | 48.95 ms | 54.38 ms | 46.91 ms | 0.96 |

## 内网预发放行项

| 放行项 | 需要保存的证据 |
| --- | --- |
| 内网预发 | 本轮内网测试环境使用 HTTP。用候选包连续两次部署并通过站点冒烟，记录发布包摘要及登录、活动、通知、附件、Agent、知识库和排班的结果。 |
| 真实模型及权限 | 指定测试组织验证标准、只读、资料问答和协作请求，核对组织模型版本、预算、工具范围、附件引用、SSE 回放及人工续跑。确认跨租户、撤权后执行和重复写入均为 0。 |
| 性能与质量 | 在部署节点通过本机回环地址运行带登录的性能复测，按同环境基线比较三项 P95，均须在 1.2 倍以内。验证 Recall@5 至少达到基线的 95%、排班硬约束违规为 0，且 SSE 回放无缺漏或重复。 |
| 在途任务与兼容回退 | 保存队列和数据库盘点，核对待派发、执行中、待补参、待确认和待核对任务。恢复上一份兼容发布包，复验历史请求、任务续跑、业务回执和索引可读。 |
| 异机恢复 | 在备用主机恢复同一记录关联的 PostgreSQL、附件和 AI 密钥。复验 HTTPS、附件、密钥解密、后台任务和核心业务读写，实测 RPO ≤ 15 分钟、RTO ≤ 2 小时。 |
| 生产切换 | 前述验收通过后，经受保护的部署入口推广预发核验过的同一份发布包。按组织记录放量前后的路由、队列、回执和模型用量，执行生产 HTTPS 冒烟。 |

暂停新请求时，按放量手册恢复 Agent 路由，并核对资料问答和协作推理各自的名单。已有资料问答保留 gRPC Worker 以完成结算，已有协作节点沿用 Java 调度器和原回执恢复。知识库问答名单与索引重建名单分别核对。 [问答回退](Concerto-平台升级-批次5.md#启用与回退) · [协作回退](Concerto-平台升级-批次6.md#启用与回退)

## 内网复查记录

2026-12-01 从验收工作站访问既有内网站点，HTTP 首页、`/api/ready` 和 `/api/ping` 均返回 200。`/api/ready` 返回 `ready`，`/api/ping` 返回 `pong`。两份候选包重新通过 `bundle.py verify --candidate`，清单摘要与上表一致。部署节点的 SSH 可以建立连接，原部署账号的公钥认证未通过。

当前待预发放行。既有站点的 HTTP 冒烟已通过，候选包部署与业务验收、兼容镜像回退、异机端到端恢复和生产切换仍待执行。 [发布包核验](../scripts/release/README.md) · [异机恢复手册](../scripts/postgresql/recovery.md)

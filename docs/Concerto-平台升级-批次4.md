# Concerto 平台升级批次 4 · 切换准备

[平台技术升级方案](Concerto-平台技术升级方案.md) · [批次 3 工具链验收](Concerto-平台升级-批次3.md) · [发布包与部署入口](../scripts/release/README.md)

## 发布预检

格式 2 发布包从后端配置和 Flyway 迁移读取 PostgreSQL 版本。当前后端支持 V76–V81，完整发布包要求 V81。包内按计算服务、Agent Worker 和索引 Worker 记录 HTTPS 与 gRPC 兼容范围，RabbitMQ 消息版本沿用通知 v1、Agent v1/v2、索引 v1。

部署持锁期间先校验实际生效的 Compose 配置，再从固定 digest 的后端镜像运行数据库预检。检查通过后才替换应用容器。后端在后台建立 RabbitMQ 连接并声明队列，空队列环境也能启动 Worker。Worker 完成订阅后向健康检查报告状态，健康检查还通过生效的 HTTPS 或 gRPC 客户端验证 Java 回调。已启用的计算服务通过对应协议验证 TLS 和服务令牌。站点冒烟前平滑重载 Nginx，让沿用的 Web 容器重新解析后端地址。随后检查公开站点的就绪、首页和 API。业务验收还需发起任务并核对实际消费与持久回执。

## 切换与回退

1. 保存当前兼容发布包、环境配置、数据库恢复点、附件和密钥版本。使用 V81 发布物执行迁移，然后用格式 2 发布包部署 HTTPS 兼容配置，核对现有任务。
2. 用同一发布包设置 `PAMS_AI_COMPUTE_GRPC_ENABLED=true`，验证已启用组织的知识库和排班。设置 `PAMS_AI_WORKER_GRPC_ENABLED=true` 及独立服务令牌，再分别把 `PAMS_AI_AGENT_TRANSPORT` 和 `PAMS_AI_INDEX_TRANSPORT` 改为 `grpc`。索引 Worker 同时启用 `knowledge` profile 和 `PAMS_AGENT_KB_PYTHON_ENABLED`。
3. 核对新任务和在途任务。至少验证一次模型任务与一次索引重建从队列到回执的完整链路，检查待确认、待补参和待核对状态。 [在途状态查询和处置](Concerto-批次4生产放量操作手册.md#暂停及处置在途任务)
4. 协议回退时使用同一 V81 发布包，恢复相应 HTTPS 配置后重跑部署检查。用 V80 应用回退前先确认数据库版本仍在该发布包范围内。

## 全量放行条件

批次 3 的待验收项仍需关闭，包括知识库问答和协作推理迁移、逐工具回归、可恢复草稿、附件与引用回源。正式环境切换还需同一发布包的内网 HTTPS 验收、在途核对、兼容回退和数据库、附件及密钥的异机恢复演练。组织名单与旧协议继续服务于兼容窗口，窗口结束后再清理。 [全量验收标准](Concerto-平台技术升级方案.md#8-全量验收标准)

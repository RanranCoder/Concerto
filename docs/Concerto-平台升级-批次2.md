# Concerto 平台升级批次 2 · 完整计算服务

[平台技术升级方案](Concerto-平台技术升级方案.md) · [批次 1 基线](Concerto-平台升级-批次1.md) · [运行与切换配置](../pams-ai/README.md#同步计算-grpc)

## 接口对照

Java 复用同一个 TLS gRPC 通道。两种协议调用同一套 Python 计算函数，结果进入 Java 原有的校验和降级路径。

| gRPC 方法 | 兼容 HTTPS 方法 | 一致性样本 |
| --- | --- | --- |
| `ComputeAvailability` | `POST /internal/scheduling/v1/availability` | 30 周位图、单双周、空窗、输入版本 |
| `PlanActivity` | `POST /internal/scheduling/v1/activity` | 候选编号 0、缺省和零周次位图、午夜时间、已有班次、未分配原因 |
| `ExtractTerms` | `POST /internal/knowledge/v1/terms` | 中文、补充平面汉字与拉丁数字混合查询 |
| `RankCandidates` | `POST /internal/knowledge/v1/rank` | 同源去重、标题权重、同分顺序 |
| `SelectCitations` | `POST /internal/knowledge/v1/citations` | 重复、负数、零和越界编号、首次出现顺序 |
| `ChunkSections` | `POST /internal/knowledge/v1/chunks` | 空段、分块上限长度、滑动重叠及 Unicode 码点偏移 |

排班继续在持有数据库锁前计算。保存或发布时，Java 复核权限、输入版本和冲突。知识库仍由 Java 限定 PostgreSQL 召回范围、检查文档出站条件，并在返回前重新核对引用授权。 [共享 Protobuf 契约](../contracts/README.md)

## 部署兼容性

先部署同时提供 HTTPS 和 gRPC 的 Python 镜像，验证独立的 gRPC 健康状态，再通过 `PAMS_AI_COMPUTE_GRPC_ENABLED=true` 为已启用 Python 计算的组织切换 Java 客户端。兼容模式默认为 HTTPS。gRPC 在同一两秒时限内只对 `UNAVAILABLE` 最多重试一次。远程计算失败时，Java 使用本地计算。核心 `/api/ready` 独立于 Python 计算状态。 [gRPC 重试](https://grpc.io/docs/guides/retry/) · [gRPC 健康检查](https://grpc.io/docs/guides/health-checking/)

## 本地验收

六个 HTTPS 和 gRPC 接口样本的业务结果逐字段一致。联调通过真实 PostgreSQL 与 RabbitMQ 覆盖 Java 调用、计算服务停机、瞬时失败重试、计算超时后的相同排班预览、计算期间撤权，以及预览后输入变化时拒绝提交。同步分块经日常文档编辑入口验证，额外覆盖补充平面汉字。固定中文查询集的 Recall@5 在 Java、HTTPS 和 gRPC 模式下均为 **1.000**。

2026-11-30 在 Windows 隔离联调中使用批次 1 的固定串行负载，每项采集 50 个样本。负载 SHA-256 为 `4cc98929fe8f0f8334d8663d84c83de9aefa52796553bdb0e40eadc57eec70c9`。

| P95 | 批次 1 HTTPS 基线 | 批次 2 gRPC | 基线倍数 |
| --- | ---: | ---: | ---: |
| 登录 | 250.13 ms | 264.21 ms | 1.06 |
| 活动列表 | 41.36 ms | 43.17 ms | 1.04 |
| 排班预览 | 48.95 ms | 51.44 ms | 1.05 |

内网预发使用同一发布包复测部署、负载和授权数据。以下命令可复跑本地协议对照及性能采样。

```bash
mvn -B -pl pams-backend -DskipTests package
cd pams-ai
uv run --locked --python 3.14 python generate_proto.py
uv run --locked --python 3.14 pytest -q tests/test_compute_grpc.py
PYTHONUTF8=1 PAMS_AI_INTEGRATION=1 PAMS_AI_TEST_COMPUTE_TRANSPORT=https \
  uv run --locked --python 3.14 pytest -q -s tests/test_integration.py
PYTHONUTF8=1 PAMS_AI_INTEGRATION=1 PAMS_AI_TEST_COMPUTE_TRANSPORT=grpc \
  PAMS_AI_BENCHMARK_RELEASE=platform-v80-grpc \
  uv run --locked --python 3.14 pytest -q -s tests/test_integration.py
```

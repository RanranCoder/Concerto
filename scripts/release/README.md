# Concerto PostgreSQL 发布包

[镜像工作流](../../.github/workflows/build-push-images.yml)从 `main` 分支发布。累计 CI 通过后构建后端、Web 和 Python 镜像，分别上传 GHCR 与阿里云 ACR 的发布包。按部署节点可达的镜像源选择对应工作流产物。每个包记录源提交 SHA、应用与中间件镜像 digest、Compose 文件校验和及 PostgreSQL 和 RabbitMQ 兼容版本。构建和运行基础镜像的 digest 可从该提交的 Dockerfile 核对。格式 2 同时记录计算服务和两个 Worker 支持的传输协议。Python API 和两个 Worker 共用同一个镜像。

新发布包中的 `provenance.json` 为该包 `release.json` 的 GitHub 构建来源证明，签名覆盖清单及其中记录的提交、镜像 digest 和 Compose 校验和。使用支持 artifact attestation 的 GitHub CLI 核验发布工作流、`refs/heads/main` 和单独获批的提交 SHA。 [GitHub 来源证明](https://docs.github.com/en/actions/how-tos/secure-your-work/use-artifact-attestations/use-artifact-attestations) · [验证命令](https://cli.github.com/manual/gh_attestation_verify)

## 核验和接入 Compose

通过受控通道取得目标提交的工作流产物，保留原包与校验记录。以下命令在部署配置目录执行，`bundle_tool` 指向部署节点上可信的 `bundle.py`，`release_dir` 指向解包目录，`project` 指向目标 Compose 项目。部署凭据和组织名单通过目标环境的 `.env` 提供。

```bash
python3 "$bundle_tool" verify "$release_dir" --candidate

compose=(docker compose --project-directory "$PWD" --env-file "$PWD/.env" -p "$project"
  -f "$release_dir/docker-compose.postgresql.yml"
  -f "$release_dir/docker-compose.agent-python.yml"
  -f "$release_dir/images.compose.json")
"${compose[@]}" --profile notification-rabbit --profile redis --profile knowledge config --images
```

保留镜像覆盖文件在末位。按现有环境配置 `COMPOSE_PROFILES`。例如已有知识库 Worker 的环境应包含 `knowledge`。数据库和应用依赖的中间件应先就绪。在现有项目的配置目录运行可信检出的 `deploy.sh`。从预发放行记录取得 `approved_commit` 的完整 SHA。

```bash
bash /opt/concerto/deploy.sh "$project" "$release_dir" "$site_url" "$approved_commit"
```

传入获批 SHA 时，脚本在调用 Docker 前核对清单中的提交并验证签名。脚本持有与迁移入口共用的部署锁。对格式 2 发布包，脚本先核对生效的 Compose 协议和 Worker 配置，再从目标后端镜像启动只读 SQL 预检，使用运行角色核对 Flyway 版本和初始化状态。预检通过后更新服务，并等待已启用的计算接口和 Worker 通过健康检查。脚本随后验证站点 `/api/ready`、首页 HTML 及 `/api/ping`。任一检查失败时部署命令返回失败。已执行服务更新时按交接流程决定是否恢复上一份兼容包。内网预发使用受信任的 HTTPS 地址，另按放量手册验证登录及真实业务任务消费和回执。

数据库迁移按独立批次的手册执行，迁移入口可用 `python3 "$bundle_tool" verify "$release_dir" --candidate --image backend` 取得固定后端引用。按预发放行记录保存生产环境配置版本。回退前校验上一个发布包仍支持当前数据库版本及在途消息，再用对应环境配置和上一发布包重新运行脚本。对仅有清单校验的历史发布包，保留三个参数的旧部署入口，按原放行记录核对来源。格式 1 发布包回退前按其清单单独核对数据库版本。V80 包只适用于 V80 范围内的数据库。

本地演练可以用 `bundle.py create` 和各镜像的 digest 生成不含提交 SHA 的发布包。生产核验的 `--candidate` 模式会拒绝此类包。包内校验和用于校验文件和镜像引用一致性，产物来源由受保护工作流与传输渠道核对。

## 发布前后性能复测

在同配置、同数据和同负载的内网预发环境运行 `measure.py`。固定一个具有查看活动和排班生成权限的验收账号、一份能返回有效排班预览的请求 JSON，以及相同的数据快照和样本数。账号凭据由环境以 `CONCERTO_BENCH_USER` 和 `CONCERTO_BENCH_PASSWORD` 提供。脚本串行测量登录、活动列表和排班预览，每项先预热 3 次，保存样本数、请求指纹和 P95。排班请求只调用预览入口。两次测量都应记录预发配置、数据快照和外部负载。

```bash
python3 scripts/release/measure.py --site "$staging_url" --release "$baseline_sha" \
  --fixture schedule-preview.json > baseline.json
python3 scripts/release/measure.py --site "$staging_url" --release "$candidate_sha" \
  --fixture schedule-preview.json --baseline baseline.json > candidate.json
```

候选报告逐项比较是否在基线的 1.2 倍以内。任一项超标时退出码为 1。

[批次 4 放量手册](../../docs/Concerto-批次4生产放量操作手册.md) · [PostgreSQL 迁移与候选验收](../postgresql/README.md)

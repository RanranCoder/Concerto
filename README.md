# 协奏 Concerto

**面向学生组织的活动与协作工作台**

协奏源于信息与智能工程学院党建办公室的党务管理需求。每个组织可以在自己的工作区管理活动、排班、成员和档案，用内置 AI 助手 Concerto Agent 查找资料、准备业务操作和跟进任务。工作台汇总一周的活动、排班与任务截止时间。

[快速开始](#快速开始) · [主要功能](#主要功能) · [Concerto Agent 与知识库](#concerto-agent-与知识库) · [本地开发](#本地开发) · [部署](#部署) · [文档](#文档) · [许可证](#许可证)

![协奏工作台的周历、活动概况和待办](docs/design/ui-v6-implementation/dashboard-light.png)

*工作台验收截图，使用示例数据。*

## 快速开始

使用 Docker 和 Compose v2.20.3 或以上版本运行 PostgreSQL、后端和 Web。Windows 可在 Git Bash 中执行以下命令。 [Compose include](https://docs.docker.com/compose/how-tos/multiple-compose-files/include/)

```bash
git clone https://github.com/RanranCoder/Concerto.git
cd Concerto
test -f .env || cp .env.example .env
```

在根目录的 `.env` 中填写 `PAMS_PG_ADMIN_PASSWORD`、`PAMS_PG_PASSWORD` 和 `PAMS_JWT_SECRET`。以下命令以默认数据库 `pams_db` 为例。首次启动时创建数据库角色，分别设置迁移密码和运行密码。运行密码与 `.env` 中的 `PAMS_PG_PASSWORD` 对应。

```bash
docker compose up -d --wait postgresql
docker compose exec -T postgresql psql -X -U postgres -d pams_db < scripts/postgresql/provision.sql
docker compose exec postgresql psql -X -U postgres -d pams_db \
  -c '\password pams_migrator' -c '\password pams_runtime'
docker compose build backend web

read -rs -p 'PostgreSQL 迁移密码：' PAMS_PG_MIGRATION_PASSWORD
export PAMS_PG_MIGRATION_PASSWORD
docker compose run --rm --no-deps \
  -e PAMS_PG_MIGRATION_URL=jdbc:postgresql://postgresql:5432/pams_db \
  -e PAMS_PG_MIGRATION_USER=pams_migrator -e PAMS_PG_MIGRATION_PASSWORD \
  backend migrate-postgresql empty-seed
unset PAMS_PG_MIGRATION_PASSWORD

docker compose up -d --no-build backend web
```

访问 <http://127.0.0.1:3000/api/ready> 确认后端返回 `ready`，再从首页进入「创建组织」。后端通过运行角色访问已迁移的数据库。模型、知识库计算和排班计算可以通过 Python 服务配置接入。 [环境变量示例](.env.example) · [PostgreSQL 迁移](scripts/postgresql/README.md) · [Python 服务配置](pams-ai/README.md)

## 主要功能

| 工作场景 | 可完成的操作 |
| --- | --- |
| 活动 | 立项、编辑 Word 策划书并送审、按甘特图分工、编排议程与座位、评分、核对应签名单和二维码签到 |
| 排班考勤 | 维护常规排班、导入 Excel 课表、查看共同空闲、预览或手动编排活动班次、发布排班并生成待签到记录 |
| 成员与权限 | 维护组织树、岗位、成员名册与届别，按名册批量开户并发放一次性设密凭证，发布角色权限并委派组织管理员 |
| 内容与档案 | 起草和审核推文、管理新闻稿，归档活动材料，管理模板、素拓加分、公告和群聊资料 |
| 通知中心 | 接收任务和审核消息、查看截止提醒、确认公告及配置个人通知偏好 |
| 组织扩展 | 按组织启用党建、团务和志愿服务。党建工作区包含成员发展历程、函调记录、组织关系转移和专项名册 |

策划书使用 SuperDoc 编辑原生 DOCX。可以导入 Word 文件、保存草稿、下载已保存文档，并以新版本发起修订。 [Word 编辑器接入说明](docs/design/PAMS-SuperDoc-接入与验收.md)

「课表导入」按部门和学期处理 Excel。文件全部解析成功时自动发布无课表。有文件解析失败时，可以修正后重试，或核对预览并确认「仅发布已解析文件」。之后可用空闲信息预览活动排班，按需调整草稿并发布。 [业务操作手册](docs/协奏PAMS-当前业务功能与使用流程说明.md)

各组织独立管理数据、品牌主题、功能开关和角色。业务主角色决定日常可操作的权限，所有者与受委派的组织管理员负责相应治理操作。权限配置经预览和发布后生效，当前可配置范围为 `ORG`（本组织）。 [角色权限与租户管理](docs/PAMS-角色权限与租户管理-首版落地记录.md) · [花名册批量开户](docs/PAMS-花名册批量开户流程.md)

## Concerto Agent 与知识库

打开 `/agent` 进入 Concerto Agent，在同一工作区查看对话、任务进度和成果版本。

| 模式 | 用途 |
| --- | --- |
| 标准模式 | 查询业务数据、准备策划书修订或排班等操作，核对待确认清单后执行 |
| 只读模式 | 查询权限内的业务信息 |
| 资料问答 | 检索制度、公告、策划书等组织资料，并给出可回查的引用来源 |

标准模式可按任务需要调度多 Agent 协作。缺少信息时在对话中补齐，确认前可查看内容差异和参考资料，执行结果通过回执记录。确认后生成排班草稿，可在「活动排班」核对并发布。任务和成果可从历史会话继续查看，个人长期记忆可在 Concerto Agent 中管理。 [Concerto Agent 操作手册](docs/协奏PAMS-当前业务功能与使用流程说明.md#16-concerto-agent-与自动协作) · [长期记忆](docs/design/PAMS-Agent长期记忆落地说明.md)

有 `org:manage` 权限的账号可在「系统设置 → AI 服务」测试连接并启用组织默认服务。未设置组织默认服务时，部署侧可以通过 `PAMS_AGENT_MODEL` 和 `PAMS_AGENT_API_KEY` 提供模型，并用 `PAMS_AGENT_PROTOCOL` 和 `PAMS_AGENT_BASE_URL` 选择协议及 API 根地址。默认协议是 `openai_responses`，兼容的 Chat Completions 服务可配置 `openai_chat_completions`。模型 ID 或密钥缺失时，部署默认服务使用内置规则模式（stub）。 [AI 服务设置](docs/design/ai-services/README.md)

Agent 的普通对话、协作、知识问答和知识库索引需要 Python。后端镜像已安装 Python，直接运行 JAR 时默认在 Windows 调用 `python`，其他系统调用 `python3`。可用 `PAMS_AGENT_PYTHON_BIN` 指定解释器的绝对路径。单机编排只使用标准库，无需启动消息队列。[运行方式](pams-ai/README.md#单机编排)

## 本地开发

准备 **JDK 21、Maven 3.9+、Python 3.12–3.14、Node.js 22.20+（22.x）和 PostgreSQL 18**。在仓库根目录运行以下命令安装前端依赖。

```bash
test -f .env || cp .env.example .env
npm --prefix pams-web ci
```

按 PostgreSQL 指引创建角色和迁移开发库。在根目录 `.env` 中配置本机可访问的 `PAMS_PG_URL`、运行密码 `PAMS_PG_PASSWORD` 和签名密钥 `PAMS_JWT_SECRET`。使用自定义运行角色时填写 `PAMS_PG_USER`。 [PostgreSQL 迁移](scripts/postgresql/README.md)

### 手动启动

启动已迁移的 PostgreSQL 开发库，在仓库根目录运行后端。

```bash
mvn -f pams-backend/pom.xml spring-boot:run -Dspring-boot.run.profiles=dev
```

在另一个终端从仓库根目录启动前端。

```bash
npm --prefix pams-web run dev
```

前端访问 <http://localhost:3000>。Vite 将 `/api`、`/uploads` 和 `/ws` 代理到 `http://localhost:8080`。如果 `3000` 已被占用，Vite 会报错退出。使用 IntelliJ IDEA 时可导入根 `pom.xml`，运行 `com.pams.PartyAffairsManagementSystemApplication`，并使用相同的数据库连接变量和 `dev` profile。 [Vite 配置](pams-web/vite.config.ts)

### Windows 启动脚本

安装前端依赖并配置已迁移的 PostgreSQL 开发库。在仓库根目录打开 PowerShell 启动前后端。

```powershell
.\start.bat
```

### 开发与演示账号

空库首次以 `dev` profile 初始化基础部门和角色时，可以用 `admin` / `123456` 登录默认组织进行本地验证，也可在登录页创建新组织。登录页的演示账号选择器对应独立的 `pams_concerto_demo` 演示库。 [演示库初始化](scripts/concerto-demo/README.md)

### 测试与构建

```bash
mvn -pl pams-backend test
npm --prefix pams-web test
npm --prefix pams-web run build
```

后端测试使用 H2 与 Flyway，前端单元测试使用 Vitest，构建命令会执行 TypeScript 检查和 Vite 打包。

`feature` 分支推送以及以 `feature` 或 `main` 为目标的 PR 会自动运行 `Backend tests` 和 `Web tests and build`。后者先使用 `npm ci` 按锁文件安装依赖。在 GitHub 仓库的分支规则中将这两个检查设为必需状态检查，可要求它们通过后才能合并。 [CI 工作流](.github/workflows/ci.yml)

运行完整 Playwright 测试前，先启动 PostgreSQL 开发库和 `dev` 后端。默认配置会在 `127.0.0.1:13000` 单独启动 Vite。部分 Windows 用例使用本机 Microsoft Edge。

```bash
cd pams-web
npx playwright install chromium
npm run test:e2e
```

## 部署

镜像工作流通过累计 CI 后发布后端、Web 和 Python 的 digest 清单。从已有 PostgreSQL Compose 项目的配置目录运行部署脚本，传入项目名、已通过预发的发布包和站点地址。

```bash
bash /opt/concerto/deploy.sh concerto /opt/releases/concerto-approved https://concerto.example.org "$approved_commit"
```

更新应用前，按批准的迁移批次完成数据库迁移和恢复演练。部署脚本核验发布包及获批提交 `approved_commit`、更新应用镜像并检查 `/api/ready`。宿主机 Nginx 示例的 `concerto_web` 上游与 `PAMS_WEB_PORT` 默认端口均为 3000，使用其他端口时同步调整。 [发布包与部署](scripts/release/README.md) · [宿主机 Nginx 配置](scripts/notification-acceptance/concerto-domain.conf)

- PostgreSQL 结构由一次性 Flyway 任务更新，当前发布要求 V86。V86 支持通过上传回执重试文件上传。已有数据库升级时沿用现有初始化记录。 [迁移与兼容范围](scripts/postgresql/README.md) · [备份和恢复](scripts/postgresql/recovery.md)
- PostgreSQL 数据、附件和自动生成的 AI 密钥保存在各自的 Compose 卷中。恢复时关联数据库恢复点、附件快照和加密密钥版本。 [Compose 配置](docker-compose.postgresql.yml)
- PostgreSQL Compose 服务默认轮转容器日志。Java 后端默认限制为 2 GiB 内存和 256 个进程及线程，可按预发实测调整。 [运维检查与预发验收](docs/Concerto-批次4生产放量操作手册.md#运维检查与预发验收)
- SuperDoc 许可证通过 `VITE_SUPERDOC_LICENSE_KEY` 在前端构建时注入。Compose 本地构建读取根 `.env`，Vite 开发服务可在 `pams-web/.env.local` 中配置。更新部署许可证后需要重新构建前端。 [前端 Dockerfile](pams-web/Dockerfile)

## 技术栈与目录

前后端模块沿用 PAMS 工程名。

| 路径 | 内容 |
| --- | --- |
| `pams-web/` | React 18、TypeScript 5.7、Vite 7、Ant Design 5、Zustand。使用 Vitest 和 Playwright 验证页面与交互 |
| `pams-backend/` | Java 21、Spring Boot 4、PostgreSQL 18 和 Flyway，负责业务规则、权限和事务 |
| `pams-ai/` | Python API 和 Worker，负责 Agent 任务、知识库与排班计算 |
| `scripts/` | PostgreSQL 迁移与发布、演示数据、Concerto Agent 和通知专项验收 |
| `docs/` | 业务操作、接口清单、设计和验收记录 |

通知中心和 Agent 流式输出使用 SSE，任务状态和权限刷新使用 WebSocket（STOMP / SockJS）。生产 Web 镜像由 Nginx 提供前端并转发后端请求。 [API 接口清单](docs/API-inventory.md)

## 文档

- [业务操作手册](docs/协奏PAMS-当前业务功能与使用流程说明.md) · [文档索引](docs/README.md)
- [AI 服务设置](docs/design/ai-services/README.md) · [Concerto Agent S5 验收](scripts/agent-s5/README.md)
- [演示库初始化](scripts/concerto-demo/README.md) · [通知管线验收](scripts/notification-acceptance/README.md)

## 许可证

Copyright (c) 2026 RanranCoder

协奏（Concerto / PAMS）的自有代码采用 PolyForm Strict License 1.0.0。源码公开，符合许可条款的个人和非商业用途可以免费使用。按许可部署原版时，可以使用系统内置的品牌、组织和流程设置。 [许可证全文](LICENSE)

商业使用、修改源码进行二次开发、制作衍生版本或再分发，超出许可证和适用法律允许的范围时，需要单独授权。二次开发和商业使用可向项目维护者申请付费授权。 [联系 RanranCoder](https://github.com/RanranCoder)

已按 MIT License 发布的历史版本继续适用当时的许可证。 [历史 MIT 许可证](https://github.com/RanranCoder/Concerto/blob/ab4382970c2c5241ca41bd38b0588d143d74c873/LICENSE)

第三方组件适用各自的许可证。SuperDoc 提供 AGPLv3 和商业授权，分发或部署包含 SuperDoc 的前端时应遵守适用条款。 [SuperDoc 许可说明](https://docs.superdoc.dev/resources/license/)

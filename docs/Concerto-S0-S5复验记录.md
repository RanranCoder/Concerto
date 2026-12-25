# S0 至 S5 复验记录

2026-12-25，feature 基线 a881a053，执行人 Codex。使用本机独立 PostgreSQL 18.3、合成组织、JDK 21 和 Edge。未操作生产数据。业务复核人待指定。

[任务清单](Concerto-开发任务清单.csv)末列记录全部 36 项的复查依据。原始场景和断言见 [S0 与 S1](Concerto-S0-S1验收记录.md)、[S2](Concerto-S2验收记录.md)、[S3](Concerto-S3验收记录.md)、[S4](Concerto-S4验收记录.md)、[S5](Concerto-S5验收记录.md)。清单中的 PG 指下表五个 PostgreSQL 测试类，方法名有时只列可搜索的前缀。

## 复验结论

| 范围 | 本轮实测 | 放行条件 |
|---|---|---|
| T00、T01 | V86 双组织样本连续两次只读扫描一致，升级到 V91 后输出仍一致。901、902 有效分分别为 1.00、2.00，冲突阶段未自动合并 | 六项业务选择和角色矩阵待业务负责人签认 |
| T02、T03 | 修复前发布包 7 项中 6 项失败或报错。配置从 V90 同步至 V91 后 7 项通过。空库执行并校验 18 个 Flyway 迁移，运行角色预检通过，只读候选 /api/ready 返回 ready，90–90 预检拒绝 V91 | 旧桥接脚本只覆盖 V86–87，未验证旧包在 V91 启动。保持维护窗口，禁止新旧混写 |
| T11–18、T19 | 归档、账务、履历、审核和阶段保护回归通过。合成关联批次 flagtest 重试无新增，撤销两次只增加一次修订 | 真实组织须分别核对存量、分数、分钟和未结责任，登记差异负责人及隔离结果 |
| T21–46 | 活动、排班、换届和待办通过隔离回归。归档遗留样本保留任务与班次各一条，均有负责人 | 真实试点受 T19 限制 |
| T51–55、T56 | 模拟协作恢复、知识撤权、贡献和专项办理通过。回填 3 行中成功 1 行、失败 2 行，差异 0。专项 2 行无缺失。逻辑备份恢复到独立库，三份只读输出逐字节相同 | 待普通组织和专项组织各完成一次活动周期，记录审计编号、异常及复核人结论后决定推广 |

## 复测入口与限制

- 根目录执行 `mvn -B -pl pams-backend test`，1124 项中通过 1061 项，条件跳过 63 项，无失败。配置修正后重新打包并验证启动。旧版自审失败沿用 S0 记录。
- 按 S5 记录设置独立数据库环境，运行 ActivityClosurePostgresqlTest、RoutinePostgresqlConcurrencyTest、PendingWorkTest、ExtensionWorkspacesTest、MemberAccountImportServiceTest，58 项通过，无跳过。与常规测试有重叠。恢复前后比较 audit-closure.sql、verify-closure.sql 和 docs/audits/s5/reconcile.sql。
- `python -m unittest discover -s scripts/release` 通过 8 项。Windows 缺少 Linux 部署环境，6 项跳过。未启动 Docker 或执行生产切换。
- Web 单元测试 264 项通过，类型检查和构建成功，有分包警告。按各阶段记录选取 Edge 用例，活动、角色、恢复和排班等 24 项，开户及专项 9 项，扫码与考勤 5 项，换届和公告等 4 项均通过。使用模拟接口，WebSocket 代理连接失败，未验证实时投递。
- Python 的 tests/test_scheduling.py 通过 11 项。跨服务 CA、真实模型、外部消息及独立进程恢复等条件用例未在本轮验证。物理备份恢复见 S5 原记录，本轮只重做逻辑恢复。

# S4 换届与统一待办验收记录

2026-12-25 · 执行人 Codex · feature · 基线 806a94a6 · PostgreSQL V90

对应[实施方案](Concerto-业务闭环优化实施方案.md)、[开发任务清单](Concerto-开发任务清单.csv)和[接口与权限](API-inventory.md)。以下结论来自隔离库合成数据和浏览器演练。T19 真实存量核对和试点组织放行仍待执行。

## 逐项验收

| 编号 | 输入与预期 | 实测结果与证据 |
| --- | --- | --- |
| T41 | 上届开户，同学号进入下一届。无权账号尝试查看，过期凭证重发后尝试激活 | 通过。下一届提示核对原账号，未开户候选为空。普通成员收到 403。过期后旧凭证失败，新凭证仅成功一次。见 retainedMemberIsReconciledWithoutAnotherAccount、onlyReplacementCanActivateAfterExpiry 和组织入口浏览器用例 |
| T42 | 两项在办任务、一项历史任务。第一项接收后撤销接收人的办理权限，再恢复。另验证审批中策划不可交给审核人 | 通过。第二项返回 403，已成功的第一项保留。恢复后接收完成，原历史责任人未变，接收人没有新增治理授权。见 turnoverKeepsHistoryAndRechecksEachDecision、PlanHandoffTest |
| T43 | 推优缺档先登记待核验，党建包关闭时尝试接收。开启后按学号补档，重复接收。另验证外部办结 | 通过。关包拒绝接收，补档后仅一份接收记录，政治面貌仍为入党申请人。缺回执返回 400，提供本组织本人上传的文件后仅登记外部结果，待办退出，重复办理返回 409。见 ExtensionWorkspacesTest |
| T44 | 对照组织、实时权限和业务状态，比较工作台、通知和 Agent 的结果 | 通过。另一组织查不到停用账号的责任，接收人撤权后相应待办退出，接收完成后管理队列清空。Agent 和工作台共用 PendingWorkService。见 PendingWorkTest、turnoverKeepsHistoryAndRechecksEachDecision 和 PendingWorkList.test.tsx |
| T45 | 公告标已读，单独确认后重要更正。同版同轮重复催办，再停用未确认账号 | 通过。已读不关闭待办，重要更正后旧版确认仍保留，新版需重新确认。同轮同人仅一条催办记录。浏览器用例中应确认 3 人，确认、未确认、失效各 1 人，只有未确认者可选。见 NotificationStageThreeTest、announcementRoundsAreFrozenAndVersioned 和 notification-governance.spec.ts |
| T46 | 双届演练，普通离任、紧急停用、管理队列、逐项交接和历史查询 | 通过。普通停用因责任未结返回 FAILED。紧急停用返回 UPDATED，原登录访问待办返回 401。管理队列从 2 项降到 0，批次 CLOSED，历史任务仍归原人。见 turnoverKeepsHistoryAndRechecksEachDecision 和 admin-v6.spec.ts 的 390 像素接收流程 |

## 验收范围和复测

- 本机 PostgreSQL 18.3，UTF-8 中文环境。在临时实例建立 pams 和 pams_flyway，安装 pg_trgm，按顺序执行 V74、空库参考数据及 V75 至 V90。复制为独立的 pams_acceptance_s4 数据库。共 56 项通过，含 S2 收尾及 S3 并发回归。未连接生产环境。
- H2 相关回归 53 项、前端单测 263 项和浏览器演练 5 项全部通过。TypeScript 检查及 Vite 生产构建通过，存在静态与动态导入混用及分包超过 500 kB 的提示。不同数据库的测试有重叠，分别计数。
- Spring Boot test profile 使用 MockMvc 调用真实控制器、授权服务与数据库。浏览器使用 Playwright、Edge 和模拟接口，验证页面交互。未执行生产通知投递或真实组织换届。
- 普通离任由用户管理页发送 emergency=false。旧客户端未传该字段时保留立即停用行为。未结责任以停用状态与业务表为准，每次管理待办查询重新扫描，扫描失败不回滚停用。排班和审核人需在原业务入口调整。
- 交接复用 org:manage，不新增角色授权。跨届只提示核对已有账号，不按姓名自动绑定。工作转交不迁移治理授权。上线前需核对具体组织的部门、授权、待激活账号和未结对象。

以下 PostgreSQL 命令需事先配置独立本机验收库的 PAMS_PG_ACCEPTANCE_URL、PAMS_PG_ACCEPTANCE_USER、PAMS_PG_ACCEPTANCE_PASSWORD。

```bash
PAMS_POSTGRESQL_ACCEPTANCE=1 mvn -B -pl pams-backend -Dtest='ActivityClosurePostgresqlTest,RoutinePostgresqlConcurrencyTest,PendingWorkTest,ExtensionWorkspacesTest,MemberAccountImportServiceTest' test
mvn -B -pl pams-backend -Dtest='UserServiceTest,PendingWorkTest,MemberAccountImportServiceTest,ExtensionWorkspacesTest,NotificationStageThreeTest,*PlanHandoff*Test,*TaskServiceTest' test
npm --prefix pams-web run test
npm --prefix pams-web run build
PAMS_E2E_CHROME_CHANNEL=msedge npm --prefix pams-web run test:e2e -- admin-v6.spec.ts org-structure.spec.ts notification-governance.spec.ts extension-workspaces.spec.ts -g 'S4|batch reports partial|youth and volunteer'
```

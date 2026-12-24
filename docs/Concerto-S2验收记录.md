# S2 活动与成果收尾验收记录

2026-12-24 · 开发分支 feature · PostgreSQL V88。对应[实施方案](Concerto-业务闭环优化实施方案.md)和[开发任务清单](Concerto-开发任务清单.csv)。接口和权限见 [API 清单](API-inventory.md)。

## 验收范围

本轮使用回环地址上的独立 PostgreSQL 实例和合成账号。迁移从 V74 顺序执行至 V88，载入空库参考数据，测试 profile 初始化组织账号。Web 端到端用例使用模拟 HTTP 响应，后端业务与并发用例使用真实数据库。没有写入生产库、发送真实外部消息或变更 T00、T19 放行状态。

## 按任务核对

| 编号 | 操作与实际结果 | 自动化证据 |
| --- | --- | --- |
| T21 | 必审活动未定稿时不能执行，过期修订号和待审稿均不能绑定。V2 待审期间执行仍引用已通过的 V1。停用审核人后，负责人可撤回原稿，保留旧审核状态，另建版本并改选有效审核人。 | approvedSnapshotAndIndependentDelivery、inactiveReviewerCanBeReplacedByWithdrawal |
| T22 | 缺少期限的必要任务阻止执行。直接更新、单改、批量预览和撤销都不能把验收任务写成 100%。提交人自验和无原因退回被拒。退回后责任账号不变，下一轮由他人验收后完成。普通任务可以直接完成。 | approvedSnapshotAndIndependentDelivery、simpleMeetingAndConcurrentArchive、activity-v6 的交付待办 |
| T23 | 执行中删除被拒。班次冲突使日期、任务、签到码和事件全部保持原状。成功改期使旧码失效。改期与取消重复确认后只产生两条变更事件和两条活动通知。取消与结算并发时开放责任撤销，已结束班次、人工请假与审核轨迹保留。 | rosterConflictRollsBackEntireChange、rescheduleAndCancelOnce、RoutinePostgresqlConcurrencyTest.cancellationWinsAgainstInFlightSettlementAndPreservesReviewedAttendance |
| T24 | 无宣传承诺的例会可归档。报道获准延期后，缺失的必交材料仍阻塞归档。补齐材料后归档，指定报道仍在待办及提醒来源中，能提交、审核、发布并自动结项。责任账号停用时进入管理待办，接管后退出。 | promisedMaterialBlocksAndDeferredArticleClosesFromSource、disabledOwnerAppearsInManagementQueue、移动端归档复核用例 |
| T25 | 常规、简化及改期后取消流程均有终态。并发新增任务与归档只有一方先成功，先创建时须完成任务后再归档。延期稿件发布与归档串行完成，过期改期请求被拒。核对归档事件、派发引用和 closure_owner_due 索引。 | simpleMeetingAndConcurrentArchive、archiveSerializesPublicationAndRejectsStaleReschedule，以及上述全流程用例 |

后端专项用例见 [ActivityClosurePostgresqlTest](../pams-backend/src/test/java/com/pams/module/activity/ActivityClosurePostgresqlTest.java)，前端见 [activity-v6](../pams-web/e2e/activity-v6.spec.ts)。旧并发用例的删除动作按 T23 改为先验证删除失败，再以取消与结算竞争，保留原考勤断言。

## 操作约定

- 创建活动时单独勾选必审、必交材料、承诺报道。每类承诺对应一个稳定清单项，已有活动不推断承诺。实际已产生的未完稿件、待审策划、未处置任务、班次和专项审核仍须处理。
- 改期按开始日差值移动选中事项，未选中事项保留。已发生考勤、历史班次及已发布公告不得平移。旧公告缺少活动关联时不猜测归属，已发布公告由经办人另发更正。
- 验收任务由负责人交付，任务管理人独立验收。任务选择编辑安排可改派，终止须说明原因。终止记录可查，不计入进度分母。
- 报道延期在 FINISHED 收尾期办理。选择本活动稿件，指定可撰写、提交、发布的责任人和未来期限，填写原因。归档后从待办、通知或归档复核打开指定稿件。草稿或退回稿可移交，审核中的稿件先退回。必交材料须关联已上传文件。
- 取消沿用原阶段，展示以 cancelledAt 为准。归档和取消禁止新增正常责任。旧应用不理解这些约束，迁移须安排维护窗口，停止旧写入并备份。新应用的 PostgreSQL 就绪范围为 V88，禁止直接混跑旧包或回退到旧写入路径。

## 复核命令

在隔离的 pams_acceptance_ 前缀数据库设置 PAMS_POSTGRESQL_ACCEPTANCE=1 和 PAMS_PG_ACCEPTANCE_URL、PAMS_PG_ACCEPTANCE_USER、PAMS_PG_ACCEPTANCE_PASSWORD 后执行专项测试。默认套件使用独立终端，不设置上述变量。

```bash
mvn -B -pl pams-backend -Dtest=ActivityClosurePostgresqlTest,RoutinePostgresqlConcurrencyTest,PostgresqlBusinessTest,UserSearchPostgresqlTest test
mvn -B -pl pams-backend -DforkCount=2 package
npm --prefix pams-web run test
npm --prefix pams-web run build
npm --prefix pams-web run test:e2e -- activity-v6.spec.ts closure-s1.spec.ts -g 'S2|加分入口|预览后新增班次'
```

## 本轮结果

- 后端打包共 1,101 个用例，失败 0，错误 0，环境条件跳过 55。单进程全量运行时有 3 个角色管理用例登录返回 429。TenantRoleManagementTest 单独运行 16 个全部通过，改用两个测试进程完整打包通过，未修改限流规则或断言。
- 另在新建的 V88 库执行上述 4 个 PostgreSQL 测试类，27 个全部通过，其中 S2 专项 8 个。按活动事件核对，归档 4 条、取消 2 条、改期 1 条、定稿 1 条、清单决定 3 条。交付有退回和验收通过各 1 条。隔离库已停机。
- Web 单元测试 40 个文件、262 个用例通过。Playwright 的 S2 五个用例和 S1 五个用例全部通过，覆盖 1440 和 390 像素视口。模拟 HTTP 测试未连接 WebSocket 后端。生产构建通过，存在大分块及混合导入提示。
- 此次未覆盖全量浏览器回归、生产数据升级、真实消息投递和组织试点。维护窗口、生产核对及签认沿用 [S0、S1 限制](Concerto-S0-S1验收记录.md)。

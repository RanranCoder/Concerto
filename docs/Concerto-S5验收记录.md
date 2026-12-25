# S5 智能协作与复盘验收记录

2026-12-25 · 执行人 Codex · feature · 基线 3a47e091 · PostgreSQL 18.3 · V91

对应[实施方案](Concerto-业务闭环优化实施方案.md)、[任务清单](Concerto-开发任务清单.csv)和[V91 接口说明](API-inventory.md)。本次使用隔离组织和合成记录。真实组织放行仍依赖 T19、完整活动周期观察和试点负责人签认。

## 逐项结果

| 任务 | 验收输入与预期 | 实测及证据 |
| --- | --- | --- |
| T51 Agent 多步恢复 | 创建活动后模拟确认结果丢失，核对后第二步失败再重试。另以收回创建权限的身份确认旧计划 | 通过。活动只新增一条，节点尝试次数为 1 和 2。撤权后未创建活动，后续节点尝试为 0。无成功凭据时保持待核对。见 DagSchedulerTest、AgentNotificationIntegrationTest 和 AgentTaskPlanIntegrationTest |
| T52 知识来源与时效 | 同一 v2 先作为执行定稿再换绑。模拟旧版索引重建异常、访问权限收回及实时计数变化 | 通过。标记随绑定变化，原文链接含 planId，记录来源更新时间。重建异常没有阻断第二版且组织上下文恢复。实时问题读取聚合业务源，历史问题保留快照。撤权时引用和答复被拦截。见 ActivityPlanSourceTest、KbPipelineAccessTest 和 ConversationCitationRevocationTest |
| T53 贡献与排班 | 同人两次签到、三笔各 2 分。另向移除加分查看权限的角色请求相同活动。排班使用同名异号、重复人员、缺时间与撤销班次 | 通过。签到 2 次，加分 6 分。受限角色响应无 credits、teams。90 分钟班次每个账号各计一次，缺时间另计。见 ExtensionWorkspacesTest 和 Workload.test.ts。指定周随页面筛选，长期视图按学期切换，无学期用年份 |
| T54 专项办理 | 手动认领函调和转移，模拟逾期、缺凭据、缺原因、重复结案和同部门文件访问 | 通过。待办显示逾期，不含家庭字段。缺回执、缺原因返回 400，重复办理 409。函调终止、转移收回均有留痕。见 ExtensionWorkspacesTest、FileDownloadAccessTest |
| T55 外部回填 | 三行含重复外部编号、错误账号。并发两次确认并再次提交。跨组织预览和无权确认 | 通过。登记 1 批 3 行，成功 1、失败 2，重放返回相同回执。跨组织 404，无权 403。手机端可提取失败行修正。见 contributionTotalsAndExternalReplayAreIsolated、[手机截图](audits/s5/external-receipt.png)和[对账 SQL](audits/s5/reconcile.sql) |
| T56 整体验收与推广 | 角色、手机、旧链接、恢复、并发、异步与迁移回退 | 隔离环境技术回归完成。未切换生产流量，业务试点尚未签认，不能据此扩大范围 |

## 数据库与恢复演练

- 使用本机临时实例与独立验收库。从 V74 空库及参考数据迁移到 V91，另以独立迁移角色先执行到 V86，再升级到 V91。候选角色默认只读，三张新表均可读、不可插入。运行角色具有查询和写入权限。
- 从已有合成数据的 V90 备份恢复到独立库，再执行 V91。按组织比较活动、班次、任务、用户状态、有效加分项目和已批志愿分钟，58 组一致。升级前后均为活动 37、班次 22、任务 14、账号 36、加分 1.00、志愿 480 分钟。
- 使用 pg_dump 与 pg_restore 在独立库回退到 V90，确认新表不存在。另恢复 V91 测试快照，活动 30、班次 22、任务 8、账号 19、加分 7.00、志愿 120 分钟，均与该快照备份前一致。不同测试库的总数分别比较。
- pg_basebackup 流式包含 WAL，SHA-256 清单通过 pg_verifybackup。在独立端口启动物理副本，30 组业务汇总与源库一致，核验后停止副本。未演练异机连续 WAL 归档、生产附件与密钥恢复。实际回退先关闭新入口并保留扩展表，禁止用旧库覆盖后续写入。
- 首次复用跑过排班用例的库时，既有冲突班次和课表批次影响两项断言。改用空库迁移后复制独立测试库，保留全部断言。默认 STAFF 含 quality:view，受限角色用例在独立组织明确撤销该权限后登录。
- [只读对账](audits/s5/reconcile.sql)核对回填汇总与明细、原账行匹配、专项记录及凭据。两个跟踪事项、一个回填批次均无差异。查询只输出组织级汇总。

## 上线边界

- 每个组织先执行知识索引重建。旧策划分块缺少截至时间时不参与新问答。执行定稿切换触发提交后重建，新旧来源分别处理，失败沿用事件记录、每日重建和管理员手动重建。实时分支仅刷新命中的授权聚合快照，不提供任意业务明细。
- 活动贡献只按已绑定账号归并，团队评分单独列示，未绑定记录留在原账。专项采用本人认领，期限按北京时间。函调和转移使用独立敏感附件类型。回填范围为已建批次的加分账，外部结果由人工提供，不自动对外写入。
- 待业务负责人选择普通组织和专项组织，核对 T19 存量、完成一个活动周期，登记复核人、日期及推广结论。出现跨组织可见、错账、重复写入或无法解释的总量差异立即停扩。

## 验证范围与复测

| 验证 | 结果 |
| --- | --- |
| 后端 test profile，H2 与单元测试 | 182 项通过，无跳过。包括编排恢复、权限、通知异步、任务计划、知识引用、附件下载和业务办理 |
| PostgreSQL 18.3，独立迁移库 | 58 项通过，无跳过。包括活动收尾、排班并发、待办、开户与跨组织办理。与 H2 重叠的用例分别计数 |
| Web | 264 项单测通过。TypeScript、Vite 生产构建通过，有既有的混合导入和大分包提示。补齐贡献标签初始化后再次执行 TypeScript 和浏览器检查 |
| Edge 与 Playwright | 分批 12 个不同用例通过。覆盖四种加分角色、手机回填、贡献与跨学期统计、专项待办直达、定稿分离、桌面和手机协作恢复、旧成果链接、排班编辑及手机考勤。使用模拟接口，未连接真实 WebSocket 服务 |

在根目录执行。PostgreSQL 专项需使用独立、迁移完成、未跑过用例的本机 pams_acceptance_* 库，并设置 PAMS_PG_ACCEPTANCE_URL、PAMS_PG_ACCEPTANCE_USER 和 PAMS_PG_ACCEPTANCE_PASSWORD。下列检查不包含真实模型调用或第三方投递。

```bash
mvn -B -pl pams-backend -Dtest='DagSchedulerTest,TaskGate*Test,KbPipelineAccessTest,SnapshotSpecRegistryTest,PendingWorkTest,ExtensionWorkspacesTest,NotificationStageThreeTest,*KnowledgeIndex*Test,ActivityPlanSourceTest,*PermissionResolver*Test,*Citation*Test,*PlanAccess*Test,*Agent*Action*Test,*Agent*Operation*Test,AgentEditorialIntegrationTest,AgentNotificationIntegrationTest,AgentTaskPlanIntegrationTest,PlanRevisionIntegrationTest,ScopedInternalWriteIntegrationTest,TaskProgressActionIntegrationTest,FileDownloadAccessTest,FileStorageServiceTest,FileUploadReplayTest' test
PAMS_POSTGRESQL_ACCEPTANCE=1 mvn -B -pl pams-backend -Dtest='ActivityClosurePostgresqlTest,RoutinePostgresqlConcurrencyTest,PendingWorkTest,ExtensionWorkspacesTest,MemberAccountImportServiceTest' test
npm --prefix pams-web run test
npm --prefix pams-web run build
cd pams-web
PAMS_E2E_CHROME_CHANNEL=msedge npx playwright test closure-s5 closure-s1 routine-v6 lingsi-v6 activity-v6 -g 'S5 手机|S5 贡献|加分入口|手机考勤|例行排班编辑|协作清单独立确认|成果深链接|待审编辑版'
```

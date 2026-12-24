# S3 排班与履职认定验收记录

2026-12-25 · feature · 基线 99e6cdd · PostgreSQL V89 · 执行人 Codex

对应[实施方案](Concerto-业务闭环优化实施方案.md)、[任务清单](Concerto-开发任务清单.csv)和[接口与权限](API-inventory.md)。本轮为技术验收，使用合成账号和独立数据库。T19 的真实存量核对及试点放行仍由试点组织完成。

## 逐项核对

| 编号 | 输入与实际结果 | 证据 |
| --- | --- | --- |
| T31 | 同一账号先履职再到场，两条不同回执只对应一个参与主体。改备注重试返回原到场记录。观众即使在其他班次有排班也能到场，指定他人班次被拒。已结束及取消班次不阻挡旧客户端到场。访客码不改变考勤。 | mixedParticipantAndVolunteerSettlement、attendIgnoresCancelledAndEndedAndShiftRequiresOwnSlot、explicitVisitorCodeCannotChangeScheduledAttendance、SigninRosterWorkflowTest |
| T32 | 预览和确认遇到两场同名活动均拒绝按名称写入。无课表时生成数为零，绑定导入后生成一班，仅更换来源批次便使原确认返回 409。Java 与 Python 均排除未绑定账号和不符合教学周的候选。 | duplicateNameRequiresExplicitTargetBeforePreviewOrConfirmation、sameCandidatesNewBatchInvalidatesPreview、GenerateActivitySchedulePreviewTest、ScheduleSelectionTest |
| T33 | 两次并发申请仅一条成功，申请人代替他人确认被拒。接受后新增重叠班次使审批回滚，原责任仍待签到。解除冲突后同号审批两次，仅新责任人待签到。请假通过后原人保留 LEAVE。 | competingRequestsAndConflictAtApproval、leaveAndIndependentAppeal、routine-v6 两个 S3 用例 |
| T34 | 只允许本人申诉，未决时不能再次申诉。当事人和上次修正人不能复核。驳回保留 LEAVE，更正到 NORMAL 留存审计。另将履职凭证标失效，只有引用该凭证的贡献进入复核，两条贡献合计仍为 2 分，考勤未改。 | leaveAndIndependentAppeal、mixedParticipantAndVolunteerSettlement |
| T35 | 相同学号的访客签到不能核定。有效凭证核定 90 分钟后修正至 60，重试不重复调整。导出与汇总增量均为 60。证据失效后标待复核，保留 60 分钟。撤销及未参加均不导出，活动取消后未结报名转 CANCELLED。 | mixedParticipantAndVolunteerSettlement、unapprovedVolunteerTerminalDecisionsDoNotEnterTotals、rescheduleAndCancelOnce、extension-workspaces |
| T36 | 开始前 30 分钟和开班时刻均正常，晚一秒迟到，结束时刻关闭。并发扫码仅一笔，扫码与换班竞争仅一人承担责任。结算与人工修正竞争后保持 MANUAL。390 像素下两账号分别选择到场、履职，第一次请求断网后按原用途重试成功。 | BusinessTimeTest、concurrentScansWriteOneSigninAndOneResult、concurrentSwapAndScanHaveOneResponsiblePerson、scanSettlementAndManualCorrectionKeepOneConsistentResult、auth-onboarding |

## 验收环境与边界

- 本机 PostgreSQL 18.3，UTF-8 中文排序环境，安装 pg_trgm。按版本依次执行 V74 至 V89 及空库参考数据，使用 test profile 初始化合成账号。唯一约束、审批回滚和竞争写入在真实 PostgreSQL 上验证。混合活动用例在事务内核账并回滚。
- 排班计算服务通过回环 HTTPS 连接，使用临时 CA 与独立测试令牌。Java 客户端两次提交相同输入，Python 均返回 200，选择与本地降级一致。Python 端另测鉴权、请求版本、时间重叠和教学周。此路径是同步计算，无异步回调。未做真实外网弱网、生产通知投递或试点周期演练。
- 浏览器使用 Edge 和模拟 HTTP 响应，覆盖账号登录、移动端断网重试、申请和确认、考勤权限、生成草稿及志愿工作区。没有连接实际 WebSocket 服务。业务提交另由 Spring 集成用例验证。
- 上线前停旧写入并备份。候选和应用要求 V89。历史课表未保存绑定，按未知处理，重新导入核对后再参与自动排班。同名或未匹配人员不参与自动分配。过期申请由负责人从申请列表转考勤中心人工核对。复核沿用 attendance:manage，审批沿用 schedule:publish，志愿记录终止及纠错沿用 volunteer:review，未自动扩权。
- 已核定服务在凭证失效时仍计入汇总，人工决定后才变更。新增角色授权、生产迁移、真实历史数据修复和扩大试点均未执行。

## 复核入口

仅在已初始化的本地 pams_acceptance_ 测试库设置 PAMS_POSTGRESQL_ACCEPTANCE=1、PAMS_PG_ACCEPTANCE_URL、PAMS_PG_ACCEPTANCE_USER、PAMS_PG_ACCEPTANCE_PASSWORD。启用 Python 联调时，在 127.0.0.1:55641 使用测试证书启动 concerto_ai.api:create_app，设置 PAMS_S3_LOCAL_CA 为 CA 文件路径、PAMS_AI_API_TOKEN 为该服务临时凭证。

```bash
mvn -B -pl pams-backend -Dtest='RoutinePostgresqlConcurrencyTest,ActivityClosurePostgresqlTest,SigninRosterWorkflowTest,BusinessTimeTest,ActivitySchedulePreviewTest,ScheduleSelectionTest,*Signin*Test,*Schedule*Test,*FreeSlot*Test,*Attendance*Test,*ActivityServiceTest,*TaskServiceTest,*CreditServiceTest,*PendingWorkTest,*ArticleServiceTest,*MemberServiceTest' test
(cd pams-ai && .venv/Scripts/python -m pytest -q tests/test_scheduling.py)
npm --prefix pams-web run test
npm --prefix pams-web run build
PAMS_E2E_CHROME_CHANNEL=msedge npm --prefix pams-web run test:e2e -- routine-v6.spec.ts auth-onboarding.spec.ts extension-workspaces.spec.ts -g 'S3|scheduled check-in|volunteer workspaces|手机考勤|生成草稿及|成员从我的'
```

## 最终结果

后端专项及前批回归 191 项，失败、错误、跳过均为 0。Python 排班 11 项、Web 单元 40 个文件共 262 项、Playwright 9 个不同场景全部通过。Web 生产构建成功，仍有大分块和混合导入提示。隔离库核对撤销、未参加、取消各 1 条，异议驳回、更正各 1 条。测试后已停止本地数据库和 Python 服务。

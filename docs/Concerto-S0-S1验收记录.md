# 业务闭环 S0、S1 验收记录

2026-12-24 · 基线 `8638565` / V86 → V87 · Windows、JDK 21、PostgreSQL 18.3、Edge

本次为隔离环境技术验收。没有接入生产库、执行生产回填或向真实成员发通知。业务签字及真实组织试点仍待完成。任务状态见[开发任务清单](Concerto-开发任务清单.csv)，接口见[接口清单](API-inventory.md)。下文编号与[实施方案](Concerto-业务闭环优化实施方案.md)对应。

## T00 评审基线

六项均采用推荐值进行开发，责任人尚未签认。

| 规则 | 试点口径 | 确认人 |
| --- | --- | --- |
| 策划 | 新活动显式选择，存量沿用原规则。绑定通过版按 T21 实施 | 活动负责人 |
| 归档 | 任务、班次、待审策划、未发稿件、志愿审核与未归档团务记录须先处理 | 组织管理员 |
| 加分 | 未配置多项目时同一账号同场一次，项目名只作说明 | 素拓经办人 |
| 独立审核 | 作者不得自审。申诉、权益复核等后续流程排除本人 | 审核负责人 |
| 到场与贡献 | 账号核验或授权人工核验才可进入资格判断。自报待核，签到不自动加分 | 考勤与志愿负责人 |
| 发展阶段 | 以唯一当前历程的中文映射为准，冲突先核对 | 党务负责人 |

| 操作入口 | 角色及最低能力 | 拒绝场景 |
| --- | --- | --- |
| 活动列表、详情 | 查看和推进活动。补结另需排班、考勤管理，任务接管另需任务管理 | 未结事项、旧预览、已有决定 |
| 成员详情、开户 | 查看名册、开户分别授权 | 同名不推断，未绑定返回未知 |
| 素拓台账、Agent | 单条 quality:add，批量 quality:activity_add，冲正 quality:reverse | 仅有删除权、旧文本清单、撤权 |
| 推文列表 | 持有审核权的其他审核人 | 作者、空退回原因、版本变化 |
| 党员发展详情 | party:manage 流转，纠正另需 party:stage_correct | 普通档案覆盖、多个 CURRENT |
| 设置中的存储与诊断 | org:manage 查看本组织计数 | 普通成员不可见 |

## 逐项核验

| 任务 | 已执行检查和实际结果 | 结论 |
| --- | --- | --- |
| T00 | 两个合成组织、同名异号、跨届、停用、无账号、归档遗留和双当前阶段均已构造 | 待六方签认 |
| T01 | 只读候选两次扫描输出一致。组织 901、902 同号分开，明细仅含组织、类型和内部编号。写事务由 READ ONLY 禁止 | 技术通过 |
| T02 | V86 旧包就绪，V86/V87 只读桥接均就绪，V87 候选及运行角色均就绪。旧版 86–86 预检拒绝 V87。空库、V86 克隆和含冲突样本的 V86 库均迁移成功 | 维护窗口模式通过 |
| T03 | 在旧源码适配四参签名后，作者自审断言失败，旧服务未抛错。新版 ArticleServiceTest 拒绝自审、过期版本和无原因退回。Playwright 覆盖四种授权，真实事务另测 | 技术通过 |
| T11 | 取消班次时允许预览，恢复开放班次后旧、新提交均返回冲突。浏览器收到 409 后展示新增班次并禁用确认；未完任务阻塞旧写入口 | 技术通过 |
| T12 | 历史库生成一条班次和一条任务复核项。过期归档班次自动作业后仍 PENDING，核实后才 ABSENT、ENDED。已有手工记录不参与自动结算 | 技术通过 |
| T13 | 同名未绑定者统计为空，已绑定者有本届班次，下一届不继承前届考勤。开户事务与回填重试均验证 | 技术通过 |
| T14 | 管理员、单条经办、批量经办、成员分别验证按钮和 HTTP 权限。Agent 无权拒绝，确认前撤权不写入 | 技术通过 |
| T15 | 同名凭证、同账号三条签到只入一笔。预览后改为自报触发冲突且零写入。两线程同号返回同一批号，未核实旧账单列 | 技术通过 |
| T16 | 两笔各 1 分，冲正一笔后剩 1 分，原经办人与冲正人仍可查。重复同号冲正只记录一次 | 技术通过 |
| T17 | 他人审核成功，两个并发决定仅一个生效。作者及旧版本被拒，退回意见必填。使用登录请求实时权限 | 技术通过 |
| T18 | 电话更新保留阶段，普通更新试图改身份被拒。并发推进一个成功。冲突库保留两条 CURRENT，未强加索引；干净库已有唯一索引 | 技术通过 |
| T19 | 隔离库备份恢复、升级前后对账、单组织关联回填、重复执行与撤销通过。未取得真实组织处置人清单、审计签字与完整活动周期观察记录 | 未放行 |

## 数据和恢复证据

使用 scripts/postgresql/fixtures/closure-v86.sql，限独立的 pams_acceptance_* 空样本库。通过 provision.sql 创建运行、迁移、候选三个角色。数据库字符分类须支持中文。克隆库另检查数据库级 CONNECT、TEMP 权限。使用候选角色运行以下只读检查，在同一静止快照上比对输出。

```bash
psql -XAt -f scripts/postgresql/audit-closure.sql
psql -XAt -v details=1 -f scripts/postgresql/audit-closure.sql
# 以下仅适用于 V87
psql -XAt -f scripts/postgresql/verify-closure.sql
```

明细仅在授权环境保留。组织 901 有遗留任务及班次各 1、同名行 3、账号待核 1、未核实账 1、阶段冲突及不符各 1。组织 902 有停用账号 1 和未核实账 1。不同风险可重叠。pg_dump 自定义格式备份经 pg_restore 恢复到新库，输出与 V86 原库一致。V87 升级后原账分别保持 1.00、2.00 分，两个 OPEN 项均保留原负责人 901。冲突清理前禁止强制建索引，核实后由迁移角色执行以下语句。

```sql
CREATE UNIQUE INDEX IF NOT EXISTS uq_stage_current ON pams.party_stage(org_id,member_id) WHERE status='CURRENT';
```

回填只接受人工核对后的内部编号和有效时段。由获授权且具备临时表权限的维护人员运行，先在克隆库核实，再按组织和批号分段。未明确起始时间、存在未核实旧账、编号不一致或时段重叠则不填。核对插入行数，零行须检查冲突或原批次。不要为运行账号扩大 TEMP 权限。

```bash
psql -X -v org=901 -v actor=901 -v batch=audit1 -v member=902 -v account=903 \
  -v start=2026-01-01 -v finish='' -f scripts/postgresql/closure-links.sql
psql -X -v org=901 -v actor=901 -v batch=audit1 -v undo=1 -f scripts/postgresql/closure-links.sql
```

合成批号 audit1 的首次写入、重试和撤销分别影响 1、0、1 行。原值为无关联，撤销后保留 void:O:audit1（原开放时段）或 void:C:（原封闭时段）以供审计。已变更或产生后续账目的批次须人工复查。账务只允许通过冲正记录纠正。

## 发布限制

暂停写入后备份，按 [PostgreSQL 操作说明](../scripts/postgresql/README.md) 升级。桥接命令为 `bash scripts/postgresql/closure-bridge.sh V86.jar`，使用候选角色和 postgresql-candidate 配置，仅监听回环地址，供维护人员检查就绪。旧包不理解冲正及新关联，不能接入用户流量、不能混跑写入或直接降级。故障时保持只读、保留扩展并前向修复。

真实放行前须补齐 T00 签认，核实角色差异、异常负责人、历史缺勤与阶段冲突。普通组织及启用专项包组织各试点一个活动周期。错人、重复入账、错误缺勤、静默归档、越权或不明差额任一出现即暂停扩量。此次未验证生产环境、外部消息投递、真实模型或全量浏览器套件。

## 自动化证据入口

- 后端执行 `mvn -B -pl pams-backend package`。共 1,093 个测试，失败及错误均为 0，47 个测试受环境条件限制跳过。未关闭断言。
- 在独立 PostgreSQL 18.3 实例设置 `PAMS_POSTGRESQL_ACCEPTANCE=1` 和 `PAMS_PG_ACCEPTANCE_URL/USER/PASSWORD`，URL 限回环地址和 pams_acceptance_ 前缀。单独执行 RoutinePostgresqlConcurrencyTest、PostgresqlBusinessTest、UserSearchPostgresqlTest 共 19 个用例，全部通过。这些用例包含在默认跳过项中。其余条件套件未全部执行。
- 单条和批量权限见 BusinessPermissionV2Test、PreviewCreditBatchToolTest，审核和名册见 ArticleServiceTest、PartyMemberServiceTest、MemberServiceTest、MemberAccountImportServiceTest。
- Web 执行 `npm --prefix pams-web run test`，40 个文件、262 个测试通过。`npm --prefix pams-web run test:e2e -- closure-s1.spec.ts` 的 5 个模拟接口用例通过，覆盖桌面及 390px 视口。构建执行 `npm --prefix pams-web run build`，存在大分块提示。
- 以上均为开发环境自动核验。生产签认人、真实业务审计编号、生产批号留待试点填写，不能使用合成样本编号代填。

### 重跑核对

在复用的隔离库，verify-closure.sql 发现跨届测试重复写入同一合成账号的有效时段。该用例改用事务回滚。在全新 V87 验收库执行上述 19 例，再单独重跑 13 例 RoutinePostgresqlConcurrencyTest，均通过。核对脚本未再报告重叠。两轮产生原账 6 笔共 6.00 分，4 笔冲正共 4.00 分，有效 2 笔共 2.00 分。归档复核有两条待核班次，均已分配。每条班次在同一轮两次作业后仅一条复核记录。最终候选及读写应用在含冲突样本的 V87 库均返回 ready。

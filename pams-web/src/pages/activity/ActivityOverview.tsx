import { Button } from 'antd'
import type { ActivityDetail } from '@/api/activity'
import type { MaterialVO } from '@/api/material'
import { ACTIVITY_TYPE_MAP } from '@/api/activityStatus'
import GlassCard from '@/components/glass/GlassCard'
import { useHasPerm } from '@/components/glass/RequireRole'
import { hasDependencyConflict, isOverdue, isScheduled, taskDateLabel, type GanttTask } from '@/components/gantt/gantt.utils'

export default function ActivityOverview({
  detail,
  materials,
  tasks,
  onTab,
  canViewTasks,
  onTaskPlan,
}: {
  detail: ActivityDetail
  materials: MaterialVO[]
  tasks: GanttTask[]
  onTab: (tab: string) => void
  canViewTasks: boolean
  onTaskPlan: (taskId?: number) => void
}) {
  const hasPerm = useHasPerm()
  const permissions: Record<string, string> = {
    plan: 'plan:view', agenda: 'agenda:view', seat: 'seat:view', materials: 'material:view',
    signin: 'checkin:view', articles: 'content:view',
  }
  const a = detail.activity,
    done = tasks.filter((t) => (t.progress ?? 0) >= 100).length
  const taskSummary = canViewTasks && <GlassCard>
    <header className="activity-panel-head">
      <h2>任务计划</h2>
      <Button type="link" onClick={() => onTaskPlan()}>管理任务计划</Button>
    </header>
    <div className="activity-task-summary">
      <div className="task-plan-completion"><strong>{done}<small> / {tasks.length} 项完成</small></strong><div className="task-mini-progress"><i style={{ width: `${tasks.length ? done / tasks.length * 100 : 0}%` }} /></div></div>
      <p className="activity-task-risk">{tasks.filter(t => isOverdue(t)).length} 项逾期 · {tasks.filter(t => hasDependencyConflict(t, tasks)).length} 项前置冲突 · {tasks.filter(t => !isScheduled(t)).length} 项未排期</p>
      <div className="activity-task-summary-list">
        {(tasks.some(t => (t.progress ?? 0) < 100) ? tasks.filter(t => (t.progress ?? 0) < 100) : tasks).slice(0, 3).map(t => <button key={t.id} onClick={() => onTaskPlan(t.id)}><span>{t.name}<small>{t.deptName || (t.deptId == null ? '未分配部门' : '部门信息待补充')} / {t.assignee || '待分配'} · {taskDateLabel(t)}</small></span><b>{t.progress ?? 0}%</b></button>)}
        {!tasks.length && <p>尚未安排任务，可在任务计划中创建第一项准备任务。</p>}
      </div>
      <small>任务完成不会自动推进活动阶段或完成策划审核。</small>
    </div>
  </GlassCard>
  return (
    <div className="activity-overview-v6">
      <div className="activity-stack">
        <GlassCard>
          <header className="activity-panel-head">
            <h2>活动信息</h2>
          </header>
          <dl className="activity-overview-info">
            {[
              ['活动类型', ACTIVITY_TYPE_MAP[a.type] || a.type],
              ['活动主题', a.theme],
              ['组织单位', a.organizer],
              ['负责人', a.leader],
              ['主持人', a.host],
              ['面向对象', a.targetAudience],
              ['开始日期', a.startDate],
              ['结束日期', a.endDate],
              ['活动地点', a.location],
            ].map(([label, value]) => (
              <div key={label}>
                <dt>{label}</dt>
                <dd>{value || '未填写'}</dd>
              </div>
            ))}
            <div className="wide">
              <dt>活动描述</dt>
              <dd>{a.description || '暂无活动描述'}</dd>
            </div>
          </dl>
        </GlassCard>
        {['plan', 'agenda', 'seat', 'materials'].some(tab => hasPerm(permissions[tab])) && <GlassCard>
          <header className="activity-panel-head">
            <div>
              <h2>执行准备</h2>
            </div>
          </header>
          <ul className="activity-preparation">
            {[
              [
                '活动策划书',
                !detail.plan?.currentHidden && detail.plan?.status === 'APPROVED',
                detail.plan?.currentHidden
                  ? '当前版本仅作者与所选审核人可见，可查阅历史版本'
                  : detail.plan?.latest
                  ? '策划状态：' +
                    {
                      DRAFT: '草稿',
                      PENDING: '待审核',
                      APPROVED: '已通过',
                      REJECTED: '已驳回',
                      WITHDRAWN: '已撤回',
                    }[detail.plan.latest.status]
                  : '尚未创建策划书',
                'plan',
              ],
              [
                '活动议程',
                detail.agendas.length > 0,
                `${detail.agendas.length} 个环节`,
                'agenda',
              ],
              [
                '座位安排',
                Object.values(detail.seatZones).flat().length > 0,
                `${Object.values(detail.seatZones).flat().length} 个座位`,
                'seat',
              ],
              [
                '活动材料',
                materials.length > 0,
                `${materials.length} 份材料`,
                'materials',
              ],
            ].filter(([, , , tab]) => hasPerm(permissions[String(tab)])).map(([label, complete, note, tab]) => (
              <li key={String(tab)}>
                <span className={complete ? 'complete' : ''} aria-hidden>
                  {complete ? '✓' : '!'}
                </span>
                <div>
                  <strong>{label}</strong>
                  <p>{note}</p>
                </div>
                <Button type="link" onClick={() => onTab(String(tab))}>
                  查看
                </Button>
              </li>
            ))}
          </ul>
        </GlassCard>}
        {taskSummary}
      </div>
      <aside className="activity-stack">
        <GlassCard>
          <header className="activity-panel-head">
            <h2>准备进度</h2>
          </header>
          <dl className="activity-info-list">
            {canViewTasks && <><dt>任务完成</dt><dd>{done} / {tasks.length} 项</dd></>}
            <dt>已签到</dt>
            <dd>{detail.signinCount} 人</dd>
          </dl>
        </GlassCard>
        {['signin', 'articles'].some(tab => hasPerm(permissions[tab])) && <GlassCard>
          <header className="activity-panel-head">
            <h2>工作入口</h2>
          </header>
          <div className="activity-shortcuts">
            {[
              ['signin', '查看签到与应签名单'],
              ['articles', '跟进预热与活动报道'],
            ].filter(([tab]) => hasPerm(permissions[tab])).map(([tab, text]) => (
              <Button block key={tab} onClick={() => onTab(tab)}>
                {text}
              </Button>
            ))}
          </div>
        </GlassCard>}
      </aside>
    </div>
  )
}

import { useEffect, useState } from 'react'
import { Button, Input, InputNumber, Popconfirm, Space } from 'antd'
import { useAuthStore } from '@/stores/auth'
import type { TaskVO } from '@/api/task'
import { get, post } from '@/api/http'

interface Delivery {
  id: number
  sequence: number
  submitted_by: number
  submission?: string
  material_id?: number
  decision: string
  comment?: string
}

export default function TaskDelivery({task, manage, progress, done}: {
  task: TaskVO; manage: boolean; progress: boolean; done: () => void
}) {
  const actor = useAuthStore(s => s.user?.id)
  const [history, setHistory] = useState<Delivery[]>([])
  const [comment, setComment] = useState('')
  const [materialId, setMaterial] = useState<number | null>(null)
  const [busy, setBusy] = useState(false)
  const path = '/tasks/' + task.id
  useEffect(() => {
    if (task.acceptanceState) void get<Delivery[]>(path + '/deliveries').then(setHistory).catch(() => {})
  }, [path, task.acceptanceState])
  async function act(action: string, approved?: boolean) {
    setBusy(true)
    try {
      await post(path + action, {revision: task.revision, materialId, comment, approved})
      done()
    } catch { /* HTTP 层提示错误，保留输入 */ }
    finally { setBusy(false) }
  }
  const pending = task.acceptanceState === 'PENDING'
  const submit = task.requiresAcceptance && !pending && progress && actor === task.assigneeUserId
  const review = manage && pending && history[0] && actor !== history[0].submitted_by
  const labels: Record<string,string> = {PENDING:'待验收', RETURNED:'已退回', ACCEPTED:'验收通过', TERMINATED:'已终止'}
  return <div className="task-context">
    <h3>{task.requiredForClosure ? '必要任务 · ' : ''}{labels[task.acceptanceState ?? ''] ?? (task.requiresAcceptance ? '待交付' : '普通任务')}</h3>
    {history.map(d => <p key={d.id}>第 {d.sequence} 次 · {labels[d.decision]} {d.material_id && '材料 #' + d.material_id} {d.submission} {d.comment}</p>)}
    {task.terminatedAt ? <p>终止原因 · {task.terminationReason}</p> : task.status !== 'DONE' && (manage || submit) &&
      <Space direction="vertical">
        {submit && <InputNumber style={{width:'100%'}} min={1} precision={0} placeholder="本活动材料编号（可选）" onChange={setMaterial} />}
        <Input.TextArea maxLength={500} value={comment} placeholder="交付说明、验收意见或终止原因" onChange={e => setComment(e.target.value)} />
        <Space wrap>
          {submit && <Button loading={busy} type="primary" onClick={() => act('/deliveries')}>提交交付</Button>}
          {review && <>
            <Button loading={busy} type="primary" onClick={() => act('/deliveries/' + history[0].id + '/review',true)}>验收通过</Button>
            <Button disabled={!comment.trim() || busy} onClick={() => act('/deliveries/' + history[0].id + '/review',false)}>退回负责人</Button>
          </>}
          {manage && <Popconfirm title="确认终止并保留执行记录？" onConfirm={() => act('/terminate')}>
            <Button danger disabled={!comment.trim() || busy}>终止任务</Button>
          </Popconfirm>}
        </Space>
      </Space>}
  </div>
}

import Commitment, { type CommitmentItem } from './Commitment'
import { useEffect, useState } from 'react'
import { Button, Input, Modal, Space, Spin } from 'antd'
import { Link } from 'react-router-dom'
import { useHasPerm } from '@/components/glass/RequireRole'
import { get, post, put } from '@/api/http'

interface Check {
  commitments?: CommitmentItem[]
  allowed: boolean
  baseline: number
  blockers: Record<string, number>
  items: { id: number; source_type: string; source_id: number; status: string; decision?: string }[]
}

export default function ClosurePanel({ id, onClose, refresh }: {
  id: number; onClose: () => void; refresh: () => void
}) {
  const can = useHasPerm()
  const [check, setCheck] = useState<Check>()
  const [busy, setBusy] = useState(false)
  const [reason, setReason] = useState('')
  const [operationId] = useState(() => crypto.randomUUID())
  const url = `/activities/${id}`
  const links: Record<string, [string, string]> = {
    任务: ['task:view', url + '?tab=gantt'],
    班次: ['schedule:view', '/routine/activity-schedules?activityId=' + id],
    策划: ['plan:view', url + '?tab=plan'],
    稿件: ['content:view', url + '?tab=articles'],
    志愿审核: ['volunteer:view', '/volunteer'],
    团务记录: ['youth:view', '/youth'],
  }
  const load = () => get<Check>(url + '/closure-check').then(setCheck)
  useEffect(() => { void load().catch(onClose) }, [id])
  async function submit(item?: number, decision?: string) {
    if (busy || !check) return
    setBusy(true)
    try {
      if (item) {
        await post(url + '/exceptions/' + item + '/resolve', { decision, reason })
        setReason('')
        await load()
      } else {
        await put(url + '/status', { status: 'ARCHIVED', expectedRevision: check.baseline, operationId })
        refresh()
        onClose()
      }
    } catch {
      await load().catch(onClose)
    } finally { setBusy(false) }
  }
  return <Modal open title="归档检查" onCancel={onClose} confirmLoading={busy}
    okText="确认归档" okButtonProps={{ disabled: !check?.allowed }} onOk={() => submit()}>
    {!check ? <Spin /> : <>
      {check.commitments?.map(item => <Commitment key={item.id + item.status} activityId={id} item={item} close={onClose} load={async () => { await load(); refresh() }} />)}
      {check.allowed && <p>未发现未结事项。归档后无法回退。</p>}
      {Object.entries(check.blockers).map(([key, count]) => <p key={key}>
        {key} · {count} 项未结　{links[key] && can(links[key][0]) &&
          <Link to={links[key][1]} onClick={onClose}>前往处理</Link>}
      </p>)}
      {check.items.some(i => i.status !== 'RESOLVED') && <Input.TextArea placeholder="核实依据（必填）" maxLength={500}
        value={reason} onChange={e => setReason(e.target.value)} />}
      {check.items.map(i => <p key={i.id}>{i.source_type === 'SHIFT' ? '班次' : '任务'} #{i.source_id} · {i.status === 'OPEN' ? '待核实' : i.status === 'TRANSFERRED' ? '已接管' : '已处置'}　
        {i.status === 'RESOLVED' ? ({ SETTLE: '已补结', CANCEL: '已取消', CLOSE: '已核实办结' }[i.decision ?? ''] ?? i.status) :
          <Space>{(i.source_type === 'SHIFT' ? (can('schedule:manage') && can('attendance:manage') ?
            [['SETTLE','确认发生并补结'], ['CANCEL','确认未发生']] : []) : !can('task:manage') ? [] : i.status === 'TRANSFERRED' ? [['CLOSE','核实办结']] : [['TRANSFER','接管跟进']]).map(([code,label]) =>
            <Button key={code} disabled={busy || !reason.trim()} onClick={() => submit(i.id,code)}>{label}</Button>)}</Space>}
      </p>)}
    </>}
  </Modal>
}

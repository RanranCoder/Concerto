import { useState } from 'react'
import { Button, DatePicker, Input, Modal, Radio, Space } from 'antd'
import dayjs from 'dayjs'
import { post } from '@/api/http'
import type { ActivityVO } from '@/api/activity'
import { createRequestId } from '@/utils/requestId'

interface Impact {
  id: number
  name?: string
  title?: string
  start_date?: string
  end_date?: string
  schedule_date?: string
  start_time?: string
  publish_time?: string
}
interface Preview {
  fingerprint: string
  days: number
  tasks: Impact[]
  shifts: Impact[]
  announcements: Impact[]
}

export default function ActivityChange({activity,refresh}: {activity: ActivityVO; refresh: () => void}) {
  const [action,setAction] = useState('')
  const [reason,setReason] = useState('')
  const [start,setStart] = useState(activity.startDate)
  const [end,setEnd] = useState(activity.endDate)
  const [preview,setPreview] = useState<Preview>()
  const [choices,setChoices] = useState<Record<string,boolean>>({})
  const [op,setOp] = useState('')
  const [busy,setBusy] = useState(false)
  const cancel = action === 'CANCEL'
  const url = '/activities/' + activity.id
  function open(next: string) {
    setAction(next)
    setStart(activity.startDate)
    setEnd(activity.endDate)
    setReason('')
    setPreview(undefined)
    setChoices({})
    setOp(createRequestId())
  }
  async function confirm() {
    setBusy(true)
    const data = {action,reason,startDate:start,endDate:end,operationId:op}
    try {
      if (!preview) {
        setChoices({})
        setPreview(await post<Preview>(url + '/change-preview',data))
      } else {
        await post(url + '/changes',{...data,choices,fingerprint:preview.fingerprint})
        setAction('')
        refresh()
      }
    } catch { /* 保留预览供重试 */ }
    finally { setBusy(false) }
  }
  const rows = preview ? [
    ...preview.tasks.map(t => ({key:'task:'+t.id,label:'任务 · '+(t.name ?? '#' + t.id),date:t.start_date,until:t.end_date})),
    ...preview.shifts.map(t => ({key:'shift:'+t.id,label:'班次 #'+t.id+' · '+(t.start_time ?? '时间未公开'),date:t.schedule_date,until:undefined})),
    ...preview.announcements.map(t => ({key:'notice:'+t.id,label:'公告 · '+(t.title ?? '#' + t.id),date:t.publish_time,until:undefined})),
  ] : []
  return <>
    <Button onClick={() => open('RESCHEDULE')}>改期</Button>
    <Button danger onClick={() => open('CANCEL')}>取消活动</Button>
    <Modal open={!!action} title={cancel ? '取消活动并保留历史' : '活动改期'} onCancel={() => setAction('')}
      onOk={confirm} confirmLoading={busy} okText={!preview ? '预览影响' : cancel ? '确认取消活动' : '确认改期'}
      okButtonProps={{danger:cancel,disabled:!reason.trim() || !cancel && (!start || rows.some(r => choices[r.key] == null))}}>
      <Space direction="vertical" style={{width:'100%'}}>
        {!cancel && <Space wrap>
          <DatePicker placeholder="新开始日期" disabled={!!preview} value={start ? dayjs(start) : null} onChange={d => setStart(d?.format('YYYY-MM-DD') ?? null)} />
          <DatePicker placeholder="新结束日期" disabled={!!preview} value={end ? dayjs(end) : null} onChange={d => setEnd(d?.format('YYYY-MM-DD') ?? null)} />
        </Space>}
        <Input.TextArea placeholder="变更原因（必填）" maxLength={500} disabled={!!preview} value={reason} onChange={e => setReason(e.target.value)} />
        {preview && <>
          <p>涉及 {preview.tasks.length} 项任务、{preview.shifts.length} 个班次、{preview.announcements.length} 条公告。</p>
          <p>原签到码将失效。{cancel ? '未完成任务终止，开放班次撤销，公告保留。' : '逐项选择保留原日期或随活动平移。已发布公告请另发更正。'}</p>
          {rows.map(r => <div key={r.key}>
            <strong>{r.label}</strong>
            <p>{r.date ?? '未排期'} {r.until} {!cancel && r.date && ' → ' + dayjs(r.date).add(preview.days,'day').format('YYYY-MM-DD') +
              (r.until ? ' 至 ' + dayjs(r.until).add(preview.days,'day').format('YYYY-MM-DD') : '')}</p>
            {!cancel && <Radio.Group value={choices[r.key]} onChange={e => setChoices({...choices,[r.key]:e.target.value})}>
              <Radio value={false}>保留</Radio><Radio value={true} disabled={!r.date}>调整</Radio>
            </Radio.Group>}
          </div>)}
          <Button onClick={() => setPreview(undefined)}>重新预览</Button>
        </>}
      </Space>
    </Modal>
  </>
}

import { useState } from 'react'
import { Button, DatePicker, Input, Modal, Space } from 'antd'
import { get, post } from '@/api/http'
import { downloadFile, uploadFile } from '@/api/file'
import dayjs from 'dayjs'

interface Progress {
  owner_id: number
  due_at: string
  status: 'OPEN' | 'RECEIVED' | 'STOPPED'
  reason?: string
  receipt_file_id?: number
}
export default function Followup({ kind, id }: { kind: string; id: number }) {
  const url = '/party/followups/' + kind + '/' + id
  const [data, setData] = useState<Progress[]>()
  const [busy, setBusy] = useState(false)
  const [dueAt, setDue] = useState('')
  const [reason, setReason] = useState('')
  const [file, setFile] = useState<File>()
  const progress = data?.[0]
  async function load() { setData(await get<Progress[]>(url)) }
  async function act(status: Progress['status']) {
    setBusy(true)
    try {
      const receiptFileId = status === 'RECEIVED' && file ? (await uploadFile(file, kind === 'investigation' ? 'PARTY_LETTER_RECEIPT' : 'PARTY_ENTRY_RECEIPT')).id : undefined
      await post(url, { status, dueAt: dueAt || undefined, receiptFileId, reason })
      await load()
    } finally { setBusy(false) }
  }
  return <>
    <Button type="link" size="small" onClick={load}>办理进度</Button>
    <Modal open={!!data} title="专项办理" footer={null} destroyOnHidden
      onCancel={() => { if (!busy) { setData(undefined); setFile(undefined); setReason(''); setDue('') } }}>
      {!progress ? <Space wrap>
        <DatePicker showTime placeholder="办理期限（北京时间）" onChange={v => setDue(v?.format('YYYY-MM-DDTHH:mm:ss') ?? '')} />
        <Button disabled={!dueAt || busy} onClick={() => act('OPEN')}>由我承办</Button>
      </Space> : <>
        <p>承办人 #{progress.owner_id} · 截止 {dayjs(progress.due_at).format('YYYY-MM-DD HH:mm')} ·
          {progress.status === 'OPEN' ? dayjs(progress.due_at).isBefore(dayjs()) ? '逾期' : '办理中' :
            progress.status === 'RECEIVED' ? '已收回 · 回执 #' + progress.receipt_file_id : '已终止 · ' + progress.reason}</p>
        {progress.receipt_file_id && <Button onClick={() => downloadFile(progress.receipt_file_id!, '办理回执')}>下载回执</Button>}
        {progress.status === 'OPEN' && <Space direction="vertical">
          <input type="file" aria-label="上传回执" onChange={e => setFile(e.target.files?.[0])} />
          <Button disabled={!file || busy} onClick={() => act('RECEIVED')}>登记收回</Button>
          <Input placeholder="终止原因" maxLength={500} value={reason} onChange={e => setReason(e.target.value)} />
          <Button danger disabled={!reason.trim() || busy} onClick={() => act('STOPPED')}>终止办理</Button>
        </Space>}
      </>}
    </Modal>
  </>
}

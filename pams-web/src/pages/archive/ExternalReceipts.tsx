import { useState } from 'react'
import { Button, Input, Space } from 'antd'
import { post } from '@/api/http'

interface Row { id: number; userId: number; externalRef: string; result: string; reason?: string }
interface Summary {
  id?: string
  succeeded: number
  failed: number
  lines: { line: number; id: number; result: string; reason?: string }[]
}

export default function ExternalReceipts({ batch }: { batch: string }) {
  const [source, setSource] = useState('')
  const [text, setText] = useState('')
  const [summary, setSummary] = useState<Summary>()
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  async function run(confirm: boolean) {
    setBusy(true)
    setError('')
    try {
      const input = JSON.parse(text)
      if (input.batch !== batch || !Array.isArray(input.rows)) throw new Error()
      const rows = input.rows.map(({ id, userId, externalRef, result, reason }: Row) =>
        ({ id, userId, externalRef, result, reason }))
      setSummary(await post<Summary>('/external-receipts/' + (confirm ? 'confirm' : 'preview'),
        { source: source.trim(), batch, rows }))
    } catch {
      setError('请检查批次、文件格式及权限。网络中断时可用同一文件重新预览。')
    } finally { setBusy(false) }
  }
  return <details>
    <summary>外部结果回填</summary>
    <p>在下载的 JSON 明细中逐行填写 externalRef、result（SUCCESS 或 FAILED）和失败原因 reason。仅登记结果。</p>
    <Space direction="vertical">
      <Input placeholder="来源系统" maxLength={60} disabled={busy} value={source}
        onChange={e => { setSource(e.target.value); setSummary(undefined) }} />
      <input type="file" aria-label="回填文件" accept=".json" disabled={busy} onChange={async e => {
        const file = e.target.files?.[0]
        setSummary(undefined)
        setText('')
        if (!file || file.size > 2000000) return setError('请选择不超过 2 MB 的 JSON 文件')
        setText(await file.text())
      }} />
      <Input.TextArea placeholder="也可粘贴或修正 JSON" value={text} disabled={busy}
        onChange={e => { setText(e.target.value); setSummary(undefined) }} />
      <Button disabled={busy || !source.trim() || !text} onClick={() => run(false)}>预览差异</Button>
      {error && <p role="alert">{error}</p>}
      {summary && <>
        <p>{summary.id ? '已登记 ' + summary.id : '预览'} · 成功 {summary.succeeded} · 失败 {summary.failed}</p>
        {summary.lines.filter(l => l.result === 'FAILED').map(l =>
          <p key={l.line}>第 {l.line} 行 #{l.id} · {l.reason}</p>)}
        {!summary.id && <Button disabled={busy} onClick={() => run(true)}>确认回填</Button>}
        {!!summary.failed && <Button disabled={busy} onClick={() => {
          const input = JSON.parse(text)
          input.rows = summary.lines.filter(l => l.result === 'FAILED').map(l => input.rows[l.line - 1])
          setText(JSON.stringify(input, null, 2))
          setSummary(undefined)
        }}>只保留失败行，修正后重试</Button>}
      </>}
    </Space>
  </details>
}

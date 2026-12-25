import { useState } from 'react'
import { Alert, Button, Checkbox, Space } from 'antd'
import { get, post } from '@/api/http'

interface Summary {
  version:number; total:number; confirmed:number; invalid:number; pending:number
  items:{user_id:number; real_name:string; confirmed_at?:string; invalid_reason?:string}[]
  history:{round_no:number; user_id:number; actor_id:number; created_at:string}[]
}

export default function ConfirmationSummary({id}:{id:number}) {
  const [data,setData] = useState<Summary>()
  const [selected,setSelected] = useState<number[]>([])
  const [busy,setBusy] = useState(false)
  const [failed,setFailed] = useState(false)
  const run = async (remind:boolean) => {
    setBusy(true)
    setFailed(false)
    try {
      const path = '/announcements/'+id
      setData(remind && data ? await post<Summary>(path+'/reminders',{
        version:data.version, round:(data.history[0]?.round_no ?? 0)+1, userIds:selected,
      }) : await get<Summary>(path+'/confirmation-summary'))
      setSelected([])
    } catch { setFailed(true) } finally { setBusy(false) }
  }
  return <section>
    <Button loading={busy} onClick={() => void run(false)}>{data?'刷新确认统计':'查看确认统计'}</Button>
    {failed && <Alert type="error" message="操作失败，请刷新确认统计并检查权限" />}
    {data && !failed && <>
      <p>第 {data.version} 版 · 应确认 {data.total} · 已确认 {data.confirmed} · 未确认 {data.pending} · 失效 {data.invalid}</p>
      <Space direction="vertical">
        {data.items.map(r=><Checkbox key={r.user_id} disabled={!!r.confirmed_at || !!r.invalid_reason || busy}
          checked={selected.includes(r.user_id)} onChange={e=>setSelected(e.target.checked ? [...selected,r.user_id] : selected.filter(v=>v!==r.user_id))}>
          {r.real_name} #{r.user_id} · {r.invalid_reason || (r.confirmed_at?'已确认':'未确认')}
        </Checkbox>)}
        <Button disabled={!selected.length} loading={busy} onClick={() => void run(true)}>催办所选 {selected.length} 人</Button>
        <details><summary>催办记录（{data.history.length}）</summary>{data.history.map(h=><p key={h.round_no+'-'+h.user_id}>第 {h.round_no} 轮 · #{h.actor_id} 提醒 #{h.user_id} · {h.created_at}</p>)}</details>
      </Space>
    </>}
  </section>
}

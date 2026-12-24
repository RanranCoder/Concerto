import { useEffect, useState } from 'react'
import { Button, DatePicker, Input, Select, Space } from 'antd'
import { Link } from 'react-router-dom'
import { listMaterials } from '@/api/material'
import { listArticles } from '@/api/article'
import { listUserOptions } from '@/api/user'
import { put } from '@/api/http'
import { useHasPerm } from '@/components/glass/RequireRole'

export interface CommitmentItem {
  id: number
  kind: string
  revision?: number
  source_id?: number
  owner_id?: number
  status: string
  title?: string
  material_name?: string
  due_at?: string
  reason?: string
}

export default function Commitment({item,activityId,close,load}: {
  item: CommitmentItem; activityId: number; close: () => void; load: () => Promise<void>
}) {
  const can = useHasPerm()
  const material = item.kind === 'MATERIAL'
  const deferred = item.status === 'DEFERRED'
  const [sourceId,setSource] = useState(item.source_id)
  const [ownerId,setOwner] = useState(item.owner_id)
  const [dueAt,setDue] = useState<string>()
  const [reason,setReason] = useState('')
  const [sources,setSources] = useState<{value:number;label:string}[]>([])
  const [owners,setOwners] = useState<{value:number;label:string}[]>([])
  const [saving,setSaving] = useState(false)
  const url = '/activities/' + activityId
  const manage = can('article:manage')
  const view = can(material ? 'material:view' : 'content:view')
  const complete = item.status === 'DONE' && !!(material ? item.material_name : item.title)
  useEffect(() => {
    if (!view || complete) return
    const params = {activityId,page:1,size:100}
    if (material) void listMaterials(params).then(p => setSources(p.records.map(m => ({value:m.id,label:m.name})))).catch(() => {})
    else {
      void listArticles(params).then(p => setSources(p.records.map(a => ({value:a.id,label:a.title})))).catch(() => {})
      if (manage) void listUserOptions().then(p => setOwners(p.map(u => ({value:u.id,label:u.realName})))).catch(() => {})
    }
  },[activityId,material,manage,view,complete])
  async function save(delay: boolean) {
    setSaving(true)
    try {
      await put(url + '/closure-items/' + item.id, {expectedRevision:item.revision,sourceId,...(delay ? {ownerId,dueAt,reason} : {})})
      await load()
    } catch { /* 保留输入 */ }
    finally { setSaving(false) }
  }
  return <Space direction="vertical" style={{width:'100%',marginBottom:16}}>
    <strong>{material ? '必交材料' : '承诺报道'} · {complete ? '已完成' : deferred ? '已延期' : '待办'}</strong>
    {view && <Link to={url + '?tab=' + (material ? 'materials' : item.source_id ? 'articles&articleId=' + item.source_id : 'articles')} onClick={close}>
      {item.title ?? item.material_name ?? (material ? '前往补交' : '前往办理')}
    </Link>}
    {deferred && <span>责任账号 #{item.owner_id} · 截止 {item.due_at} · {item.reason}</span>}
    {!complete && view && <>
      <Select style={{width:'100%'}} placeholder="选择本活动成果" options={sources} value={sourceId} disabled={deferred} onChange={setSource} />
      {!deferred && <Button disabled={!sourceId || saving} onClick={() => save(false)}>关联成果</Button>}
      {!material && manage && <>
        <Select style={{width:'100%'}} placeholder="延期责任人" options={owners} value={ownerId} onChange={setOwner} />
        <DatePicker showTime placeholder="补交截止时间" onChange={d => setDue(d?.format('YYYY-MM-DDTHH:mm:ss'))} />
        <Input placeholder="延期或移交原因" maxLength={500} value={reason} onChange={e => setReason(e.target.value)} />
        <Button loading={saving} disabled={!sourceId || !ownerId || !dueAt || !reason.trim()} onClick={() => save(true)}>
          {deferred ? '移交或调整期限' : '批准延期'}
        </Button>
      </>}
    </>}
  </Space>
}

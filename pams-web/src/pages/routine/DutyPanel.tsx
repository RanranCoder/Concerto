import { useEffect, useState } from 'react'
import { Button, Form, Input, Modal, Select, Space, Spin } from 'antd'
import { listUserOptions } from '@/api/user'
import { get, post } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import { ATTENDANCE_STATUS_MAP } from '@/api/attendance'

type Entry = {
  id: number; status: string; revision: number; reason: string; type?: string
  scheduleId?: number; requesterId?: number; requester?: string; replacementId?: number; replacement?: string
  points?: number; scheduleDate?: string; startTime?: string; endTime?: string
  expired?: boolean; expiresAt?: string; attendanceId?: number; actorId?: number
  originalStatus?: string; currentStatus?: string; decision?: string; evidenceId?: number
  evidenceStatus?: string; minutes?: number; credits?: number
}
type Target = { revision?: number; value: number; label: string }
const labels: Record<string,string> = {
  SWAP:'换班', LEAVE:'请假', APPEAL:'提出异议', ACCEPT:'接受替班', DECLINE:'拒绝替班', WITHDRAW:'撤回',
  APPROVE:'批准', REJECT:'驳回', CORRECT:'更正考勤', INVALIDATE:'标记证据失效', OFFERED:'待替班人确认',
  APPROVED:'已批准', REJECTED:'已驳回', PENDING:'待审批', DECLINED:'已拒绝', WITHDRAWN:'已撤回', EXPIRED:'超时，转人工复核',
}
export default function DutyPanel({ appeals = false, targets, refresh }: {
  appeals?: boolean; targets?: Target[]; refresh: () => void
}) {
  const user = useAuthStore(s=>s.user)
  const focus = appeals ? Number(new URLSearchParams(location.search).get('appeal')) : 0
  const [open,setOpen] = useState(!!focus)
  const [people,setPeople] = useState<Target[]>()
  const [items,setItems] = useState<Entry[]>()
  const [failed,setFailed] = useState(false)
  const [saving,setSaving] = useState(false)
  const [version,setVersion] = useState(0)
  const [edit,setEdit] = useState<{action:string; row?:Entry; operationId:string}>()
  const [form] = Form.useForm()
  const path = appeals ? '/attendance-appeals' : '/schedule-change-requests'
  const manager = user?.permissions.includes(appeals?'attendance:manage':'schedule:publish')
  useEffect(()=>{
    if (!open) return
    let current = true
    setFailed(false)
    setItems(undefined)
    get<Entry[]>(path).then(rows=>{ if (current) setItems(focus ? [...rows].sort((a,b)=>Number(b.id===focus)-Number(a.id===focus)) : rows) }).catch(()=>{ if (current) setFailed(true) })
    return ()=>{ current=false }
  },[open,version,path,user?.id,focus])
  useEffect(()=>{
    if (edit?.action!=='SWAP') return
    let current=true
    setPeople(undefined)
    listUserOptions().then(users=>{
      if (current) setPeople(users.filter(u=>u.id!==user?.id).map(u=>({
        value:u.id,label:[u.realName,u.deptName,'#'+u.id].filter(Boolean).join(' · '),
      })))
    }).catch(()=>{ if (current) setPeople([]) })
    return ()=>{ current=false }
  },[edit,user?.id])
  const button = (action:string,row?:Entry) => <Button key={action} onClick={()=>{
    form.resetFields()
    setEdit({action,row,operationId:crypto.randomUUID()})
  }}>{labels[action]}</Button>
  async function save() {
    if (!edit || saving) return
    const values = await form.validateFields()
    const {action,row,operationId} = edit
    const url = row ? path+'/'+row.id+(appeals?'/resolve':'/decisions') :
      appeals ? '/attendances/'+values.id+'/appeals' : '/schedules/'+values.id+'/change-requests'
    setSaving(true)
    try {
      await post(url,{action,operationId,reason:values.reason,replacementId:values.replacementId,
        revision:row?.revision ?? targets?.find(t=>t.value===values.id)?.revision,evidenceId:row?.evidenceId,newStatus:values.newStatus})
      setEdit(undefined)
      setVersion(v=>v+1)
      refresh()
    } catch {
      // HTTP errors are displayed by the shared client. Keep the form and operation ID for a network retry.
    } finally { setSaving(false) }
  }
  return <>
    <Button onClick={()=>setOpen(true)}>{appeals?'考勤异议与复核':'请假与换班'}</Button>
    <Modal open={open} title={appeals?'考勤异议与复核':'请假与换班'} footer={null} onCancel={()=>setOpen(false)}>
      {targets && <Space wrap>{appeals ? button('APPEAL') : <>{button('LEAVE')}{button('SWAP')}</>}</Space>}
      {!appeals && <p>审批通过前仍由原值班人负责。开班后未决申请转人工复核。</p>}
      {failed ? <Button onClick={()=>setVersion(v=>v+1)}>加载失败，重试</Button> : !items ? <Spin/> :
        !items.length ? <p>暂无申请</p> : items.map(r=><section key={r.id} style={{borderTop:'1px solid var(--border-strong)',padding:'12px 0'}}>
          <strong>{appeals ? '考勤 #'+r.attendanceId : labels[r.type!]+' · 班次 #'+r.scheduleId} · {labels[r.expired?'EXPIRED':r.status]}</strong>
          <p>{r.reason}</p>
          {appeals ? <p>原结论 {ATTENDANCE_STATUS_MAP[r.originalStatus!]} → 当前 {ATTENDANCE_STATUS_MAP[r.currentStatus!]} ·
            {r.evidenceId ? ' 凭证 #'+r.evidenceId+(r.evidenceStatus==='INVALID'?' 已失效':' 有效') : ' 无签到凭证'} · 关联 {r.minutes??0} 分钟、{r.credits??0} 条贡献（{r.points??0} 分）</p> :
            <p>{r.scheduleDate} {r.startTime}–{r.endTime} · {r.requester}{r.replacement && ' → '+r.replacement} · 截止 {r.expiresAt?.replace('T',' ')}</p>}
          {r.decision && <p>复核意见 · {r.decision}</p>}
          {!r.expired && <Space wrap>
            {r.requesterId===user?.id && !appeals && ['OFFERED','PENDING'].includes(r.status) && button('WITHDRAW',r)}
            {r.status==='OFFERED' && r.replacementId===user?.id && <>{button('ACCEPT',r)}{button('DECLINE',r)}</>}
            {manager && r.status==='PENDING' && ![r.requesterId,r.replacementId,r.actorId].includes(user?.id) &&
              <>{button(appeals?'CORRECT':'APPROVE',r)}{button('REJECT',r)}{r.evidenceId && button('INVALIDATE',r)}</>}
          </Space>}
        </section>)}
    </Modal>
    <Modal title={edit && labels[edit.action]} open={!!edit} onOk={save} confirmLoading={saving} onCancel={()=>!saving&&setEdit(undefined)}>
      <Form form={form} layout="vertical">
        {edit && !edit.row && <Form.Item name="id" label={appeals?'本人考勤':'本人班次'} rules={[{required:true}]}>
          <Select options={targets} notFoundContent="暂无可申请记录"/></Form.Item>}
        {edit?.action==='SWAP' && <Form.Item name="replacementId" label="替班人" rules={[{required:true}]}>
          <Select loading={!people} showSearch optionFilterProp="label" options={people} notFoundContent="暂无可选账号"/></Form.Item>}
        {edit?.action==='CORRECT' && <Form.Item name="newStatus" label="更正结论" rules={[{required:true}]}>
          <Select options={['NORMAL','LATE','LEAVE','ABSENT','EARLY_LEAVE'].map(value=>({value,label:ATTENDANCE_STATUS_MAP[value]}))}/></Form.Item>}
        <Form.Item name="reason" label="原因或意见" rules={[{required:true,whitespace:true}]}><Input.TextArea maxLength={255}/></Form.Item>
      </Form>
    </Modal>
  </>
}

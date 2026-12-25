import { useEffect, useState } from 'react'
import { Alert, Button, Empty, Modal, Select, Space, Spin } from 'antd'
import { get } from '@/api/http'
import { listAccountImportSessions, type MemberSessionVO } from '@/api/member'
import { useAuthStore } from '@/stores/auth'

interface Row { id:number; name:string; username?:string; state:string }

export default function Reconciliation({sessionId}: {sessionId?:number}) {
  const user = useAuthStore(s => s.user)
  const [open,setOpen] = useState(false)
  const [sessions,setSessions] = useState<MemberSessionVO[]>([])
  const [session,setSession] = useState(sessionId)
  const [rows,setRows] = useState<Row[]>()
  const [error,setError] = useState(false)
  const [reload,setReload] = useState(0)
  const allowed = ['member:import_account','user:manage','role:assign'].every(p => user?.managementCapabilities?.includes(p))
  useEffect(() => {
    if (!open || !allowed) return
    let active = true
    setRows(undefined)
    setError(false)
    void listAccountImportSessions().then(async list => {
      if (!active) return
      setSessions(list)
      const sessionId = session ?? list[0]?.id
      const result = sessionId ? await get<Row[]>('/members/account-reconciliation',{sessionId}) : []
      if (active) setRows(result)
    }).catch(() => { if (active) setError(true) })
    return () => { active = false }
  },[open,session,reload,allowed,user?.id])
  return allowed ? <>
    <Button onClick={() => {setSession(sessionId); setOpen(true)}}>按届核对账号</Button>
    <Modal title="名册与账号对照" open={open} onCancel={() => {setOpen(false); setRows(undefined)}} footer={null}>
      <Space wrap>
        <Select aria-label="对照届别" value={session ?? sessions[0]?.id} onChange={setSession} options={sessions.map(s=>({label:s.name,value:s.id}))} />
        <Button onClick={() => setReload(n=>n+1)}>重新核对</Button>
      </Space>
      <p>留任成员请先核对原账号。待激活或凭证过期可从原开户批次重新发放。</p>
      {error ? <Alert type="error" message="核对失败，请检查权限后重试" /> : !rows ? <Spin /> : !rows.length ? <Empty /> :
        <ul className="admin-result-list">{rows.map(r=><li key={r.id+'-'+r.username}><strong>{r.name} · {r.username || '无账号'}</strong><span>{r.state}</span></li>)}</ul>}
    </Modal>
  </> : null
}

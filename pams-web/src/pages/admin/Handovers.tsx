import { useCallback, useEffect, useState } from 'react'
import { Alert, Button, Empty, Input, Select, Space, Spin, Tag } from 'antd'
import { useSearchParams } from 'react-router-dom'
import { get, post } from '@/api/http'
import { listUsers, type UserVO } from '@/api/user'
import PageHeader from '@/components/glass/PageHeader'
import { useAuthStore } from '@/stores/auth'

interface Preview {
  allowed:boolean; baseline:string; warnings:string[]; blockers:string[]
  items:{type:string; id:number; title:string; revision:number}[]
}
interface Item {
  id:number; batch_id:number; object_type:string; object_id:number; from_user_id:number
  to_user_id:number; status:string; decision?:string
}
const names:Record<string,string> = {PLAN:'策划', TASK:'任务', EXCEPTION:'归档异常', ARTICLE:'稿件'}
const states:Record<string,string> = {PENDING:'待确认', ACCEPTED:'已接收', REJECTED:'已拒绝', SUPERSEDED:'已重新分配'}

export default function Handovers() {
  const [params] = useSearchParams()
  const from = Number(params.get('from'))
  const focus = Number(params.get('item'))
  const user = useAuthStore(s=>s.user)
  const manager = user?.managementCapabilities?.includes('org:manage')
  const [to,setTo] = useState<number>()
  const [keyword,setKeyword] = useState('')
  const [users,setUsers] = useState<UserVO[]>([])
  const [snapshot,setSnapshot] = useState<Preview>()
  const [operation,setOperation] = useState('')
  const [items,setItems] = useState<Item[]>()
  const [busy,setBusy] = useState(false)
  const [error,setError] = useState('')
  const [reasons,setReasons] = useState<Record<number,string>>({})
  const load = useCallback(async () => {
    setItems(await get<Item[]>('/handovers'))
  },[])
  useEffect(() => {
    setSnapshot(undefined)
    setItems(undefined)
    setTo(undefined)
    void load().catch(()=>setError('交接清单加载失败'))
  },[load,from,user?.id])
  useEffect(() => {
    if (!manager || !from) return
    let active = true
    const timer = setTimeout(() => {
      void listUsers({keyword,accountStatus:'ENABLED',size:100}).then(r=>{if(active) setUsers(r.records)})
        .catch(()=>{if(active) setError('接收人加载失败，请检查用户查看权限')})
    },200)
    return () => {active=false; clearTimeout(timer)}
  },[manager,from,keyword])
  async function run(action:()=>Promise<void>) {
    setBusy(true)
    setError('')
    try { await action() }
    catch (e) {setError(e instanceof Error ? e.message : '操作失败，请重新核对责任和权限')}
    finally {setBusy(false)}
  }
  function decide(row:Item,accept:boolean) {
    void run(async ()=>{
      await post('/handovers/'+row.batch_id+'/items/'+row.id+'/decisions',{accept,reason:reasons[row.id]})
      await load()
    })
  }
  const rows = items?.filter(i=>!from || i.from_user_id===from).sort((a,b)=>Number(b.id===focus)-Number(a.id===focus))
  return <>
    <PageHeader title="换届交接" extra={<Button loading={busy} onClick={()=>void run(load)}>刷新清单</Button>} />
    {error && <Alert type="error" message={error} />}
    {manager && !!from && <section className="glass-card">
      <h3>移交账号 #{from} 的未结工作</h3>
      <Space wrap>
        <Select aria-label="选择接收人" style={{width:230}} placeholder="选择接收人" showSearch filterOption={false} onSearch={setKeyword} value={to}
          disabled={busy} onChange={v=>{setTo(v);setSnapshot(undefined)}}
          options={users.filter(u=>u.id!==from).map(u=>({value:u.id,label:u.realName+' · '+u.username}))} />
        <Button loading={busy} disabled={!to} onClick={()=>void run(async ()=>{
          setSnapshot(undefined)
          setOperation(crypto.randomUUID())
          setSnapshot(await post<Preview>('/handovers/preview',{fromUserId:from,toUserId:to}))
        })}>预览交接</Button>
      </Space>
      {snapshot && <>
        <h4>待交接 {snapshot.items.length} 项</h4>
        {[...snapshot.blockers,...snapshot.warnings].map(s=><p key={s}>{s}</p>)}
        <ul className="admin-result-list">
          {snapshot.items.map(d => <li key={d.type + d.id}>
            <strong>{d.title}</strong> <small>{names[d.type]} #{d.id} · 版本 {d.revision}</small>
          </li>)}
        </ul>
        <Button type="primary" disabled={!snapshot.allowed} loading={busy} onClick={()=>void run(async ()=>{
          await post('/handovers',{fromUserId:from,toUserId:to,baseline:snapshot.baseline,operationId:operation})
          setSnapshot(undefined)
          await load()
        })}>发起交接并替换旧申请</Button>
      </>}
    </section>}
    {!rows ? !error && <Spin /> : !rows.length ? <Empty description="暂无交接记录" /> :
      <div className="workbench-tasks">{rows.map(r=><div className="workbench-task" key={r.id}>
        <div><strong>批次 #{r.batch_id} · {names[r.object_type]} #{r.object_id}</strong><Tag>{states[r.status]}</Tag></div>
        <small>账号 #{r.from_user_id} → #{r.to_user_id} {r.decision}</small>
        {r.to_user_id===user?.id && r.status==='PENDING' && <Space wrap>
          <Input aria-label="办理说明" placeholder="填写接收或拒绝原因" maxLength={500} value={reasons[r.id]}
            onChange={e=>setReasons({...reasons,[r.id]:e.target.value})} />
          <Button disabled={!reasons[r.id]?.trim()} loading={busy} onClick={()=>decide(r,true)}>确认接收</Button>
          <Button disabled={!reasons[r.id]?.trim()} loading={busy} onClick={()=>decide(r,false)}>拒绝</Button>
        </Space>}
      </div>)}</div>}
  </>
}

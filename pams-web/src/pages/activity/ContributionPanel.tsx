import { useEffect, useState } from 'react'
import { Empty, Spin } from 'antd'
import { get } from '@/api/http'

interface Summary {
  people: Record<string, string | number>[]
  teams?: { team_name: string; total: number }[]
}
const labels: Record<string,string> = { signins:'有效签到', credits:'有效加分', minutes:'已核准志愿分钟' }

export default function ContributionPanel({ id, active }: { id: number; active: boolean }) {
  const [data, setData] = useState<Summary>()
  const [error, setError] = useState(false)
  useEffect(() => {
    if (!active) return
    let current = true
    setData(undefined)
    setError(false)
    get<Summary>('/activities/' + id + '/contribution-summary')
      .then(value => { if (current) setData(value) })
      .catch(() => { if (current) setError(true) })
    return () => { current = false }
  }, [id, active])
  if (error) return <p role="alert">贡献数据加载失败，请重新打开核对。</p>
  if (!data) return <Spin />
  return <>
    <p>按账号核对可见记录。未绑定账号的记录请查原账，团队评分单列。</p>
    {!data.people.length && <Empty description="暂无可见个人记录" />}
    {data.people.map(row => <p key={row.id}><strong>{row.name} #{row.id}</strong>
      {Object.entries(row).filter(([key]) => key !== 'id' && key !== 'name').map(([key, value]) =>
        <span key={key}> · {labels[key] ?? key.replace('attendance:', '考勤 ')} {value}</span>)}</p>)}
    {data.teams?.map((team,i) => <p key={i}>团队评分 · {team.team_name} · {team.total}</p>)}
  </>
}

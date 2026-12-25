import { useState } from 'react'
import type { ScheduleVO } from '@/api/schedule'

export function workload(rows: ScheduleVO[]) {
  const totals = new Map<number, { name: string; count: number; minutes: number; missing: number }>()
  const minutes = (time: string) => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5))
  for (const row of rows) {
    if (row.status !== 'PUBLISHED' && row.status !== 'ENDED') continue
    const duration = row.startTime && row.endTime ? minutes(row.endTime) - minutes(row.startTime) : 0
    const seen = new Set<number>()
    for (const person of row.persons ?? []) {
      if (!person.userId || seen.has(person.userId)) continue
      seen.add(person.userId)
      const total = totals.get(person.userId) ?? { name: person.personName, count: 0, minutes: 0, missing: 0 }
      total.count++
      if (duration > 0) total.minutes += duration
      else total.missing++
      totals.set(person.userId, total)
    }
  }
  return [...totals].sort((a,b) => b[1].minutes - a[1].minutes)
}
export default function Workload({ week, all }: { week: ScheduleVO[]; all: ScheduleVO[] }) {
  const [term, setTerm] = useState('')
  const period = (row: ScheduleVO) => row.semester || row.scheduleDate?.slice(0,4) || '未标注'
  const terms = [...new Set(all.map(period))].sort().reverse()
  const section = (title: string, rows: ScheduleVO[]) => <section>
    <strong>{title}</strong>
    {workload(rows).map(([id,t]) => <p key={id}>{t.name} #{id} · {t.minutes} 分钟 · {t.count} 班
      {t.missing > 0 && '（时长待核对班次 ' + t.missing + '）'}</p>)}
  </section>
  return <details>
    <summary>排班负担 · 指定周与长期分布</summary>
    <p>只统计已发布或已结束班次的绑定账号。未标注学期时按年份分组。</p>
    {section('指定周', week)}
    <select aria-label="长期统计范围" value={term} onChange={e => setTerm(e.target.value)}>
      <option value="">全部学期</option>
      {terms.map(value => <option key={value}>{value}</option>)}
    </select>
    {section('长期分布', all.filter(row => !term || period(row) === term))}
  </details>
}

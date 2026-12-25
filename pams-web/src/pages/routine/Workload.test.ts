import { expect, test } from 'vitest'
import { workload } from './Workload'
import type { ScheduleVO } from '@/api/schedule'

test('按账号累计时长，保留缺时间班次，忽略撤销、重名与重复指派', () => {
  const row = { status:'PUBLISHED', startTime:'08:30', endTime:'10:00',
    persons:[1,1,2,null].map(userId => ({ userId, personName:'同名' })) } as ScheduleVO
  expect(workload([row,{...row,endTime:null},{...row,status:'CANCELLED'}]))
    .toEqual([1,2].map(id => [id,{name:'同名',minutes:90,count:2,missing:1}]))
})

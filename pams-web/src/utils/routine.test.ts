import { describe, expect, it, vi } from 'vitest'
import dayjs from 'dayjs'
import type { ScheduleVO } from '@/api/schedule'
import {
  FALLBACK_PERIODS,
  downloadCsv,
  freeInWeek,
  inCalendarWeek,
  monday,
  periodFor,
} from './routine'

it('exports formula-like text as text and keeps numeric cells intact', async () => {
  const link = { click: vi.fn(), remove: vi.fn() }
  vi.stubGlobal('document', { createElement: () => link, body: { appendChild: vi.fn() } })
  const url = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:csv-test')
  try {
    downloadCsv('签到名单', [[ '姓名', '班级', '序号' ], [ '张"三', '  ＠班级', -2 ]])
    const [blob] = url.mock.calls[0]
    expect(blob instanceof Blob && await blob.text()).toBe('"姓名","班级","序号"\r\n"张""三","\'  ＠班级","-2"')
    expect(link.click).toHaveBeenCalledOnce()
  } finally {
    url.mockRestore()
    vi.unstubAllGlobals()
  }
})

describe('routine calendar and availability', () => {
  it('keeps explicit lesson ranges separate from clock times', () => {
    expect(
      periodFor({ sessionName: '下午第5-6节' } as ScheduleVO, FALLBACK_PERIODS),
    ).toBe(2)
    expect(
      periodFor({ sessionName: '09:00-09:10' } as ScheduleVO, FALLBACK_PERIODS),
    ).toBe(-1)
  })
  it('places activity shifts by real configured time even without a lesson name', () => {
    const periods = [
      { ...FALLBACK_PERIODS[0], startTime: '08:00:00', endTime: '09:40:00' },
    ]
    expect(
      periodFor(
        { startTime: '08:30:00', sessionName: null } as ScheduleVO,
        periods,
      ),
    ).toBe(0)
  })
  it('does not merge undated teaching weeks into the current calendar week', () => {
    const start = monday(dayjs('2026-10-14'))
    expect(
      inCalendarWeek({ scheduleDate: '2026-10-18' } as ScheduleVO, start),
    ).toBe(true)
    expect(
      inCalendarWeek({ scheduleDate: '2026-10-19' } as ScheduleVO, start),
    ).toBe(false)
    expect(
      inCalendarWeek({ scheduleDate: null, weekNo: 7 } as ScheduleVO, start),
    ).toBe(false)
    expect(
      inCalendarWeek({ scheduleDate: null, weekNo: 7 } as ScheduleVO, start, 7),
    ).toBe(true)
  })
  it('supports split weeks, parity and full-course zero from imported results', () => {
    expect(freeInWeek('1-4;9-18', 7)).toBe(false)
    expect(freeInWeek('1-4;9-18', 10)).toBe(true)
    expect(freeInWeek('1-19 单', 7)).toBe(true)
    expect(freeInWeek('1-19 单', 8)).toBe(false)
    expect(freeInWeek('2-20 双', 8)).toBe(true)
    expect(freeInWeek('0', 7)).toBe(false)
  })
})

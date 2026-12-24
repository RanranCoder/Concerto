import { get, post } from './http'
import type { PageResult } from './types'

export interface CreditVO {
  id: number
  userId: number | null
  personName: string
  studentNo: string
  activityId: number | null
  sourceActivityId?: number | null
  batchId?: string | null
  project: string
  /** 分值（0 ~ 99.99，两位小数） */
  credit: number
  basis: string
  remark: string
  recordBy: number | null
  createdAt: string
}

export interface CreditSave {
  operationId?: string
  userId?: number | null
  personName: string
  studentNo?: string | null
  activityId?: number | null
  project: string
  credit: number
  basis?: string | null
  remark?: string | null
}

/** 加分依据 */
export const CREDIT_BASIS_OPTIONS = [
  { value: 'PARTICIPATE', label: '参与' },
  { value: 'ANSWER', label: '答题' },
]

export const listCredits = (params: { keyword?: string; page?: number; size?: number }) =>
  get<PageResult<CreditVO>>('/credits', params)
export const createCredit = (data: CreditSave) => post<CreditVO>('/credits', data)

export interface Candidate {
  sourceId: number
  personName?: string
  studentNo?: string
  status: 'ELIGIBLE' | 'SKIP' | 'REVIEW'
  reason: string
}
export interface BatchPreview {
  items: Candidate[]
  baseline: string
  allowed: boolean
}
export interface BatchRequest {
  sourceActivityId: number
  credit: number
  project: string
  sourceIds?: number[]
  baseline?: string
  operationId?: string
}
export const previewBatch = (data: BatchRequest) => post<BatchPreview>('/credits/activity-batch/preview', data)
export const activityBatchCredit = (data: BatchRequest) =>
  post<{ batchId: string; added: number; skipped: number; reviewCount: number }>('/credits/activity-batch', data)

export type CreditSource = { id: number; name: string }
export const creditSources = () => get<CreditSource[]>('/credits/sources')

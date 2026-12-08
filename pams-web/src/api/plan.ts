import { get, post, put } from './http'
import { requestFile, type FileTransferOptions } from './file'
import type { ActivityDetail, ActivityPlanVO } from './activity'

export interface PlanSave {
  /** Canonical native DOCX; server derives text indexes from this file. */
  documentFileId?: number
  activityId: number
  version?: number | null
  expectedUpdatedAt?: string | null
  expectedRevision?: number
  background?: string | null
  purpose?: string | null
  content?: string | null
  /** JSON 字符串，如 [{step,detail}] */
  flow?: string | null
  notice?: string | null
  emergency?: string | null
  /** JSON 字符串，如 [{item,quantity,unitPrice,totalPrice}] */
  budget?: string | null
  /** 只读章节可覆盖值（活动基本信息） */
  nameOverride?: string | null
  themeOverride?: string | null
  timeOverride?: string | null
  locationOverride?: string | null
  organizerOverride?: string | null
  targetOverride?: string | null
  /** 章节顺序 + 自定义节名 JSON */
  sectionOrder?: string | null
  /** 是否同步更新活动基本信息（用户弹窗确认） */
  syncActivity?: boolean
}

export const latestPlan = (activityId: number) =>
  get<ActivityPlanVO | null>('/plans', { activityId })
export const getPlan = (id: number) => get<ActivityPlanVO>(`/plans/${id}`)
/** Version policy is sufficient; unrelated archive download permissions are not required. */
export const fetchPlanDocument = async (id: number, options?: FileTransferOptions): Promise<Blob> => {
  const response = await requestFile(`/plans/${id}/document`, options)
  return response.data
}
export const createPlan = (data: PlanSave) =>
  post<ActivityPlanVO>('/plans', data)
export const updatePlan = (id: number, data: PlanSave) =>
  put<void>(`/plans/${id}`, data)
export interface PlanReviewerCandidate {
  id: number
  name: string
  deptName: string
  roleName: string
}
export const planReviewers = () =>
  get<PlanReviewerCandidate[]>('/plans/reviewers')
export const planWorkspace = (activityId: number, signal?: AbortSignal) =>
  get<ActivityDetail['plan']>('/plans/workspace', { activityId }, { signal })
export interface PlanHandoffOptions {
  planId: number
  revision: number
  currentManager: string | null
  recipients: Array<{ id: number; name: string; department: string }>
}
export const loadPlanHandoff = (activityId: number, signal: AbortSignal) =>
  get<PlanHandoffOptions>('/plans/ownership', { activityId }, { signal })
export const transferPlan = (activityId: number, data: {
  expectedPlanId: number
  expectedRevision: number
  recipientId: number
}, signal: AbortSignal) => put<void>('/plans/ownership', data, { params: { activityId }, signal })
export const revisePlan = (id: number) =>
  post<ActivityPlanVO>(`/plans/${id}/revision`)
export const submitPlan = (id: number, reviewerIds: number[]) =>
  put<void>(`/plans/${id}/submit`, { reviewerIds })
export const reviewPlan = (id: number, approved: boolean, comment?: string) =>
  put<void>(`/plans/${id}/review`, { approved, comment })

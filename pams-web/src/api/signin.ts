import { get, post, put, del, http } from './http'

export type SigninScanMode = 'ACCOUNT' | 'GUEST'

export interface SigninVO {
  purpose?: string
  evidenceStatus?: string
  scheduleId?: number
  id: number
  activityId: number
  personId: number | null
  name: string
  studentNo: string | null
  className: string | null
  identityType: string | null
  signType: 'MANUAL' | 'SCAN' | 'SELF' | null
  scanVerification?: 'ACCOUNT' | 'SELF_REPORTED' | null
  signTime: string | null
  location: string | null
  phone: string | null
  remark: string | null
  /** 扫码提交的自定义表单字段值 JSON（字段名->值） */
  fieldsJson: string | null
  createdAt: string
}

export interface SigninSave {
  purpose?: string
  activityId: number
  personId?: number | null
  name: string
  studentNo?: string | null
  className?: string | null
  identityType?: string | null
  signType?: 'MANUAL' | 'SCAN'
  signTime?: string | null
  location?: string | null
  phone?: string | null
  remark?: string | null
}

export interface SigninToken {
  token: string
  activityId: number
  expiresAt: string
  scanMode?: SigninScanMode
  /** 扫码 URL：{origin}/signin/{token}，由后端依据请求 origin 拼好 */
  qrContent: string
}

export const listSignins = (activityId: number, keyword?: string) =>
  get<SigninVO[]>('/signins', { activityId, keyword })
export const exportSignins = (activityId: number, keyword?: string) =>
  get<SigninVO[]>('/signins/export', { activityId, keyword })
export const createSignin = (data: SigninSave) => post<SigninVO>('/signins', data)
export const deleteSignin = (id: number) => del<void>(`/signins/${id}`)
export const countSignins = (activityId: number) =>
  get<number>(`/signins/${activityId}/count`)
export const generateSigninToken = (activityId: number, scanMode?: SigninScanMode) =>
  post<SigninToken>('/signins/token', { activityId, scanMode })
/** 正式考勤使用组织账号，访客签到以自报字段登记。 */
export const scanSignin = (data: {
  purpose?: string
  scheduleId?: number
  token: string
  name?: string
  studentNo?: string
  fields?: Record<string, string>
}) => post<SigninVO>('/signins/scan', data)

export interface ScanConfigVO {
  shifts?: {id: number; date: string; start: string; end: string}[]
  activityId: number
  orgId?: number
  accountRequired: boolean
  fields: SigninFieldConfigVO[]
}

/**
 * 扫码落地页配置（公开、免登录）：按 token 查活动 + 返回该活动核验字段配置。
 * 活动未配置核验字段时 fields 为空数组，前端据此回退默认「姓名+学号」表单。
 */
export const getScanConfig = async (token: string): Promise<ScanConfigVO> => {
  const data = await get<Omit<ScanConfigVO, 'fields'> & {
    fields: Array<Omit<SigninFieldConfigVO, 'required'> & { required?: boolean | number }>
  }>(
    '/signins/scan-config',
    { token },
  )
  return {
    ...data,
    accountRequired: data.accountRequired === true,
    fields: (data.fields ?? []).map((f) => ({ ...f, required: !!f.required })),
  }
}

// ==================== 应签名单 ====================

export interface SigninRosterVO {
  id: number
  activityId: number
  fields: Record<string, string>
  signed: boolean
}

export interface SigninFieldConfigVO {
  id: number
  activityId: number
  fieldName: string
  fieldKey: string
  /** 后端实体存 Integer（0/1），返回 JSON 为 number；统一归一为 boolean 便于前端消费 */
  required: boolean
  fieldType: string
  sortOrder: number
}

export interface SigninSummaryVO {
  expected: number
  signed: number
  unsigned: number
}

export interface SigninRosterUploadResult {
  added: number
  skipped: number
}

export type RosterStatus = 'ALL' | 'SIGNED' | 'UNSIGNED'

/** 应签名单列表（status：ALL/SIGNED/UNSIGNED，缺省 ALL） */
export const listRoster = (activityId: number, status?: RosterStatus) =>
  get<SigninRosterVO[]>('/signins/roster', { activityId, status })

/** 上传 Excel 应签名单（multipart：activityId + file）。用原生 http.post，axios 自动设 multipart 头 */
export const uploadRoster = (activityId: number, file: File) => {
  const form = new FormData()
  form.append('activityId', String(activityId))
  form.append('file', file)
  return http.post('/signins/roster/upload', form) as unknown as Promise<SigninRosterUploadResult>
}

/** 删除名单行 */
export const deleteRoster = (id: number) => del<void>(`/signins/roster/${id}`)

/** 应签汇总：expected/signed/unsigned */
export const rosterSummary = (activityId: number) =>
  get<SigninSummaryVO>('/signins/roster/summary', { activityId })

/** 获取名单表头字段列表（从已上传的名单中提取） */
export const getRosterHeaders = (activityId: number) =>
  get<string[]>('/signins/roster/headers', { activityId })

/** 核验字段配置列表（后端实体 required 为 Integer 0/1，此处归一为 boolean） */
export const getSigninFields = async (activityId: number): Promise<SigninFieldConfigVO[]> => {
  const rows = await get<Array<SigninFieldConfigVO & { required?: boolean | number }>>('/signins/fields', { activityId })
  return (rows ?? []).map((r) => ({ ...r, required: !!r.required }))
}

/** 保存核验字段配置。注意后端签名为 PUT /signins/fields?activityId= + body 为字段数组（见 SigninRosterController.saveFields） */
export const saveSigninFields = (
  activityId: number,
  fields: Array<{ fieldName: string; fieldKey: string; required: boolean; fieldType: string }>,
) => put<void>('/signins/fields', fields, { params: { activityId } })

/** 手动补签（幂等）：对未签名单行补建签到记录，返回实际补签条数 */
export const backfillSignins = (activityId: number, rosterIds: number[]) =>
  post<number>('/signins/backfill', { activityId, rosterIds })

/** 活动级签到凭证（单码）：token 只绑定活动，刷新即作废旧码 */
export type ActivitySigninToken = Omit<SigninToken, 'qrContent'> & { qrContent?: string }

export const getActivitySigninToken = (activityId: number) =>
  get<ActivitySigninToken | null>(`/signins/${activityId}/token`, undefined, { silentError: true })

export const signinTokenExpiresAt = (time: string) => Date.parse(time + '+08:00')

/** 生成/刷新活动唯一签到码 */
export const generateActivitySigninToken = (activityId: number, scanMode?: SigninScanMode) =>
  post<ActivitySigninToken>('/signins/token', { activityId, scanMode })

/** 关闭活动签到：使当前码作废（停止扫码），重开即再生成新码 */
export const closeActivitySignin = (activityId: number) => post<void>(`/signins/${activityId}/close`)

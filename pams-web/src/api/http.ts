import axios, { AxiosError, CanceledError, isCancel } from 'axios'
import type { AxiosRequestConfig } from 'axios'
import { expireAuthSession, getAuthSessionSignal, getAuthSessionVersion, useAuthStore } from '@/stores/auth'
import { message } from '@/utils/feedback'

declare module 'axios' {
  interface AxiosRequestConfig {
    silentError?: boolean
    authSessionVersion?: number
  }
}

export class ApiError extends Error {
  code: number
  constructor(code: number, msg: string) {
    super(msg)
    this.code = code
  }
}

export const http = axios.create({ baseURL: '/api', timeout: 30000 })

http.interceptors.request.use((config) => {
  const token = useAuthStore.getState().token
  config.authSessionVersion = getAuthSessionVersion()
  if (config.url?.startsWith('/agent/')) config.signal ??= getAuthSessionSignal()
  if (token) config.headers.Authorization = `Bearer ${token}`
  return config
}, undefined, { synchronous: true })

function endedSession(config?: AxiosRequestConfig) {
  return config?.authSessionVersion != null && config.authSessionVersion !== getAuthSessionVersion()
}

http.interceptors.response.use(
  // 返回类型故意标注为 any：拦截器把 Result 解包为 body.data（非 AxiosResponse），
  // 由下方辅助函数以 `as unknown as Promise<T>` 断言回类型。
  (res): any => {
    if (endedSession(res.config) && res.config.url?.startsWith('/agent/')) throw new CanceledError()
    // blob（文件下载）响应跳过 Result 解包，原样返回 AxiosResponse 供导出下载使用
    if (res.config.responseType === 'blob') return res
    const body = res.data as { code: number; message?: string; data?: unknown }
    if (body.code === 200) return body.data
    throw new ApiError(body.code ?? -1, body.message ?? '请求失败')
  },
  (err: AxiosError<{ message?: string }>) => {
    if (isCancel(err) || endedSession(err.config)) return Promise.reject(err)
    // 登录失败应留在表单内重试；只有已有会话失效才跳转登录页。
    if (err.response?.status === 401 && err.config?.url !== '/auth/login' && err.config?.authSessionVersion != null)
      expireAuthSession(err.config.authSessionVersion)
    if (!err.config?.silentError) message.error(err.response?.data?.message ?? err.message)
    return Promise.reject(err)
  },
)

export function get<T>(url: string, params?: object, config?: AxiosRequestConfig) {
  return http.get(url, { ...config, params }) as unknown as Promise<T>
}
export function post<T>(url: string, data?: object, config?: AxiosRequestConfig) {
  return http.post(url, data, config) as unknown as Promise<T>
}
export function put<T>(url: string, data?: object, config?: AxiosRequestConfig) {
  return http.put(url, data, config) as unknown as Promise<T>
}
export function del<T>(url: string, config?: AxiosRequestConfig) {
  return http.delete(url, config) as unknown as Promise<T>
}

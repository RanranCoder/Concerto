import type { AxiosProgressEvent } from 'axios'
import { http, post } from './http'
import { getAuthSessionSignal } from '@/stores/auth'

/** 文件记录（后端 FileRecord 实体） */
export interface FileRec {
  id: number
  filename: string
  storedName?: string
  path: string
  size: number | null
  contentType: string | null
  bizType: string | null
  uploaderId: number | null
  createdAt: string
}

export interface FileTransferOptions {
  signal?: AbortSignal
  onProgress?: (percent: number | null) => void
  silentError?: boolean
}

export const FILE_TRANSFER_TIMEOUT_MS = 20 * 60_000

function transferConfig({ signal, silentError, onProgress }: FileTransferOptions) {
  const session = getAuthSessionSignal()
  return {
    timeout: FILE_TRANSFER_TIMEOUT_MS,
    signal: signal ? AbortSignal.any([signal, session]) : session,
    silentError,
    progress: onProgress && ((event: AxiosProgressEvent) => {
      onProgress(event.total && event.total > 0 ? Math.min(100, Math.floor(event.loaded / event.total * 100)) : null)
    }),
  }
}

/** multipart 上传，返回后端 FileRecord（含新生成的 fileId）。 */
export const uploadFile = (file: File, bizType?: string, options: FileTransferOptions & { uploadRequestId?: string } = {}) => {
  const form = new FormData()
  form.append('file', file)
  if (bizType) form.append('bizType', bizType)
  if (options.uploadRequestId) form.append('uploadRequestId', options.uploadRequestId)
  const { progress, ...config } = transferConfig(options)
  return post<FileRec>('/files/upload', form, { ...config, onUploadProgress: progress })
}

/** 下载地址，浏览器直链沿用文件服务的权限校验。 */
export const downloadUrl = (id: number) => `/api/files/${id}/download`

/** 走 axios + JWT 拉取文件二进制（不触发浏览器保存），供「从模板导入」等需程序化处理的场景 */
export function requestFile(path: string, options: FileTransferOptions = {}) {
  const { progress, ...config } = transferConfig(options)
  return http.get<Blob>(path, { ...config, responseType: 'blob', onDownloadProgress: progress })
}

export const fetchFileBlob = async (id: number, options?: FileTransferOptions): Promise<Blob> => {
  const res = await requestFile(`/files/${id}/download`, options)
  return res.data
}

/**
 * 走 axios + JWT 下载：window.open 新窗口不携带 Authorization 头会 401，
 * 这里用 responseType blob 拉取后触发浏览器保存。文件名优先取 Content-Disposition。
 */
export const downloadFile = async (id: number, fallbackName = '下载文件', options?: FileTransferOptions) => {
  const res = await requestFile(`/files/${id}/download`, options)
  let filename = fallbackName
  try {
    const cd = res.headers?.['content-disposition']
    if (cd) {
      const m = /filename\*=UTF-8''([^;]+)/i.exec(cd) || /filename="?([^";]+)"?/i.exec(cd)
      if (m?.[1]) filename = decodeURIComponent(m[1])
    }
  } catch {
    /* 保持 fallbackName */
  }
  const url = URL.createObjectURL(res.data)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

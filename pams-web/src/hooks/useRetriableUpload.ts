import { useState } from 'react'
import { isAxiosError, isCancel } from 'axios'
import { uploadFile, type FileRec } from '@/api/file'
import { getAuthSessionVersion } from '@/stores/auth'
import { createRequestId } from '@/utils/requestId'
import { useFileTransfer } from './useFileTransfer'

type Attempt = { file: File; bizType?: string; id: string; session: number }

export function useRetriableUpload({
  bizType, onUploadStart, onUploaded, onFailure,
}: {
  bizType?: string
  onUploadStart?: () => void
  onUploaded: (record: FileRec) => void
  onFailure: () => void
}) {
  const { transfer, start, cancel, reset } = useFileTransfer()
  const [retry, setRetry] = useState<Attempt>()

  const run = (attempt: Attempt, onSuccess?: (record: FileRec) => void, onError?: (error: Error) => void) => {
    const request = start()
    if (!request) return
    const isCurrent = () => request.isCurrent() && attempt.session === getAuthSessionVersion()
    setRetry(undefined)
    onUploadStart?.()
    void uploadFile(attempt.file, attempt.bizType, {
      ...request.options, uploadRequestId: attempt.id,
    }).then(record => {
      if (!isCurrent() || request.options.signal?.aborted) return
      onUploaded(record)
      onSuccess?.(record)
    }, error => {
      if (!isCurrent()) return
      const status = isAxiosError(error) ? error.response?.status : undefined
      if (status == null || status === 408 || status === 429 || status >= 500) setRetry(attempt)
      onError?.(error)
      if (!isCancel(error)) onFailure()
    }).finally(request.finish)
    return { abort: request.abort }
  }

  return {
    transfer,
    cancel,
    reset: () => { reset(); setRetry(undefined) },
    upload: (file: File, onSuccess?: (record: FileRec) => void, onError?: (error: Error) => void) =>
      run({ file, bizType, id: createRequestId(), session: getAuthSessionVersion() }, onSuccess, onError),
    retry: retry && retry.bizType === bizType && retry.session === getAuthSessionVersion()
      ? () => run(retry) : undefined,
  }
}

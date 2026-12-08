import { useEffect, useRef, useState } from 'react'
import type { FileTransferOptions } from '@/api/file'

export function useFileTransfer() {
  const active = useRef<AbortController>()
  const [transfer, setTransfer] = useState<{ percent: number | null }>()

  useEffect(() => () => {
    const controller = active.current
    active.current = undefined
    controller?.abort()
  }, [])

  const start = () => {
    if (active.current) return
    const controller = new AbortController()
    active.current = controller
    setTransfer({ percent: null })
    const isCurrent = () => active.current === controller
    const abort = () => controller.abort()
    const options: FileTransferOptions = {
      signal: controller.signal,
      silentError: true,
      onProgress: percent => { if (isCurrent() && !controller.signal.aborted) setTransfer({ percent }) },
    }
    return {
      options, abort, isCurrent,
      finish: () => {
        if (!isCurrent()) return
        active.current = undefined
        setTransfer(undefined)
      },
    }
  }
  const reset = () => {
    const controller = active.current
    active.current = undefined
    controller?.abort()
    setTransfer(undefined)
  }
  return { transfer, start, reset, cancel: () => active.current?.abort() }
}

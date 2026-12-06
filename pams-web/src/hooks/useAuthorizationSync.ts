import { useEffect } from 'react'
import { meApi } from '@/api/auth'
import { getAuthSessionSignal, useAuthStore } from '@/stores/auth'
import { useOrgStore } from '@/stores/org'

let refreshing: { signal: AbortSignal; promise: Promise<void> } | undefined
export function refreshAuthorization() {
  const token = useAuthStore.getState().token
  if (!token) return Promise.resolve()
  const signal = getAuthSessionSignal()
  if (refreshing?.signal === signal) return refreshing.promise
  const promise = meApi()
    .then((user) => {
      if (!signal.aborted)
        useAuthStore.getState().refreshUser(user)
    })
    .finally(() => {
      if (refreshing?.signal === signal) refreshing = undefined
    })
  refreshing = { signal, promise }
  return promise
}

export function useAuthorizationSync() {
  const token = useAuthStore((state) => state.token)
  useEffect(() => {
    if (!token) return
    const refresh = () => {
      if (document.visibilityState !== 'hidden') {
        void refreshAuthorization().catch(() => {})
        void useOrgStore.getState().load()
      }
    }
    refresh()
    const timer = window.setInterval(refresh, 30_000)
    window.addEventListener('focus', refresh)
    document.addEventListener('visibilitychange', refresh)
    return () => {
      window.clearInterval(timer)
      window.removeEventListener('focus', refresh)
      document.removeEventListener('visibilitychange', refresh)
    }
  }, [token])
}

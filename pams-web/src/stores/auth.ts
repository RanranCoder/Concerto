import { create } from 'zustand'
import { persist } from 'zustand/middleware'
import type { LoginResponse } from '@/api/auth'
import { clearDraftRecovery, draftReturnPath, retainDraftOnExpiry } from './draftRecovery'

interface AuthState {
  token: string | null
  user: LoginResponse['user'] | null
  setLogin: (data: LoginResponse) => void
  refreshUser: (user: LoginResponse['user']) => void
  logout: () => void
}

export const useAuthStore = create<AuthState>()(
  persist(
    (set) => ({
      token: null,
      user: null,
      setLogin: (data) => set({ token: data.token, user: data.user }),
      refreshUser: (user) => set({ user }),
      logout: () => {
        clearDraftRecovery()
        endSession()
      },
    }),
    {
      name: 'pams_token',
      version: 1,
      // RBAC 升级后老缓存的 user 没有 permissions 字段 → 补空数组避免菜单塌缩
      migrate: (state) => {
        if (!state) return state
        const s = state as { user?: LoginResponse['user'] | null }
        return { ...s, user: s.user ? { ...s.user, permissions: s.user.permissions ?? [] } : null }
      },
    },
  ),
)

let session = { version: 0, controller: new AbortController() }

useAuthStore.subscribe((next, previous) => {
  if (next.user) draftReturnPath(next.user)
  if (next.token === previous.token && next.user?.id === previous.user?.id &&
      next.user?.orgId === previous.user?.orgId) return
  const ended = session
  session = { version: ended.version + 1, controller: new AbortController() }
  ended.controller.abort()
})

export const getAuthSessionVersion = () => session.version
export const getAuthSessionSignal = () => session.controller.signal

function endSession() {
  useAuthStore.setState({ token: null, user: null })
  // 清理文件直链使用的会话 Cookie。
  fetch('/api/auth/logout', { method: 'POST' }).catch(() => {})
}

export function expireAuthSession(version: number) {
  const { token, user } = useAuthStore.getState()
  if (version !== session.version || !token) return
  const keepTab = user && (retainDraftOnExpiry(user) || draftReturnPath(user))
  if (!keepTab) clearDraftRecovery()
  endSession()
  // RequireAuth redirects within the tab while an editor snapshot is held in memory.
  if (!keepTab) window.location.href = '/login'
}

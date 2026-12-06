import { create } from 'zustand'
import { persist } from 'zustand/middleware'
import type { LoginResponse } from '@/api/auth'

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
        set({ token: null, user: null })
        // 通知后端清理文件直链兜底 Cookie（pams_token）；本地已清空，失败无影响
        fetch('/api/auth/logout', { method: 'POST' }).catch(() => {})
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
  if (next.token === previous.token && next.user?.id === previous.user?.id &&
      next.user?.orgId === previous.user?.orgId) return
  const ended = session
  session = { version: ended.version + 1, controller: new AbortController() }
  ended.controller.abort()
})

export const getAuthSessionVersion = () => session.version
export const getAuthSessionSignal = () => session.controller.signal

export function expireAuthSession(version: number) {
  if (version !== session.version || !useAuthStore.getState().token) return
  useAuthStore.getState().logout()
  window.location.href = '/login'
}

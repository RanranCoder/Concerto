import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AxiosError, type AxiosAdapter } from 'axios'
import { http } from './http'
import { useAuthStore } from '@/stores/auth'
import { useAgentStore } from '@/stores/agent'
import { clearDraftRecovery, draftReturnPath, readDraftRecovery, registerDraftCapture } from '@/stores/draftRecovery'
import type { LoginResponse } from './auth'

vi.mock('@/utils/feedback', () => ({ message: { error: vi.fn() } }))

beforeEach(() => {
  vi.stubGlobal('window', { location: { href: '/agent' } })
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(undefined))
  useAuthStore.setState({ token: 'account-a', user: null })
})
afterEach(() => {
  clearDraftRecovery()
  useAuthStore.setState({ token: null, user: null })
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

function heldRequest(url: string) {
  let reject!: () => void
  let signal: AbortSignal | undefined
  const adapter: AxiosAdapter = config => new Promise((_resolve, fail) => {
    signal = config.signal as AbortSignal | undefined
    reject = () => fail(new AxiosError('Unauthorized', undefined, config, undefined, {
      status: 401, statusText: 'Unauthorized', data: {}, headers: {}, config,
    }))
  })
  const completed = http.get(url, { adapter, silentError: true }).catch(error => error)
  return { completed, reject, signal }
}

describe('HTTP session boundary', () => {
  it('cancels old Agent requests and ignores 401s from the old session', async () => {
    const agent = heldRequest('/agent/conversations')
    const other = heldRequest('/auth/me')
    useAuthStore.setState({ token: 'account-b' })
    expect(agent.signal?.aborted).toBe(true)
    agent.reject()
    other.reject()
    await Promise.all([agent.completed, other.completed])
    expect(useAuthStore.getState().token).toBe('account-b')
    expect(window.location.href).toBe('/agent')
  })

  it('clears Agent state and redirects on a current session 401', async () => {
    useAgentStore.setState({ userTexts: ['previous draft'] })
    const agent = heldRequest('/agent/conversations')
    agent.reject()
    await agent.completed
    expect(useAuthStore.getState().token).toBeNull()
    expect(useAgentStore.getState().userTexts).toEqual([])
    expect(window.location.href).toBe('/login')
  })

  it('keeps the tab alive and restores an editor snapshot only after the original owner signs in', async () => {
    const user = { id: 1, orgId: 7 } as LoginResponse['user']
    const draft = { kind: 'knowledge' as const, fields: { title: '未保存标题', body: '未保存正文' } }
    useAuthStore.setState({ user })
    const unregister = registerDraftCapture(user, '/knowledge', () => draft)
    try {
      const request = heldRequest('/kb/documents/3')
      request.reject()
      await request.completed
      expect(useAuthStore.getState().token).toBeNull()
      expect(window.location.href).toBe('/agent')
      useAuthStore.getState().setLogin({ token: 'reauthenticated', user })
      expect(draftReturnPath(user)).toBe('/knowledge')
      expect(await readDraftRecovery(user, '/knowledge')).toEqual(draft)
      useAuthStore.getState().logout()
      expect(await readDraftRecovery(user, '/knowledge')).toBeUndefined()
    } finally { unregister() }
  })

  it.each([{ id: 2, orgId: 7 }, { id: 1, orgId: 8 }])('clears a pending draft when signing in as %j', async (next) => {
    const user = { id: 1, orgId: 7 } as LoginResponse['user']
    useAuthStore.setState({ user })
    const unregister = registerDraftCapture(user, '/knowledge', async () => ({
      kind: 'knowledge', fields: { body: '原组织草稿' },
    }))
    try {
      const request = heldRequest('/kb/documents/3')
      request.reject()
      await request.completed
      useAuthStore.getState().setLogin({ token: 'another-session', user: { ...user, ...next } })
      expect(draftReturnPath(user)).toBeUndefined()
      expect(await readDraftRecovery({ ...user, ...next }, '/knowledge')).toBeUndefined()
    } finally { unregister() }
  })

  it('expires the retained draft even if login happens later in the same tab', async () => {
    vi.useFakeTimers()
    const user = { id: 1, orgId: 7 } as LoginResponse['user']
    useAuthStore.setState({ user })
    const unregister = registerDraftCapture(user, '/knowledge', () => ({ kind: 'knowledge', fields: { body: '过期草稿' } }))
    try {
      const request = heldRequest('/kb/documents/3')
      request.reject()
      await request.completed
      await vi.advanceTimersByTimeAsync(15 * 60_000)
      expect(draftReturnPath(user)).toBeUndefined()
    } finally { unregister() }
  })
})

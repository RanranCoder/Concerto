import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AxiosError, type AxiosAdapter } from 'axios'
import { http } from './http'
import { useAuthStore } from '@/stores/auth'
import { useAgentStore } from '@/stores/agent'

vi.mock('@/utils/feedback', () => ({ message: { error: vi.fn() } }))

beforeEach(() => {
  vi.stubGlobal('window', { location: { href: '/agent' } })
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(undefined))
  useAuthStore.setState({ token: 'account-a', user: null })
})
afterEach(() => {
  useAuthStore.setState({ token: null, user: null })
  vi.unstubAllGlobals()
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
})

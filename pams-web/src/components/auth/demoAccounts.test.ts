import { afterEach, describe, expect, it, vi } from 'vitest'
import { loadDemoCatalog } from './demoAccounts'

afterEach(() => vi.unstubAllGlobals())

const account = { username: 'demo_reader', name: '演示成员', dept: '综合办公室', position: '干事', role: '只读体验' }

describe('loadDemoCatalog', () => {
  it('uses the deployment catalog and gives each account its configured password', async () => {
    const fetch = vi.fn().mockResolvedValue(Response.json({ orgName: '演示组织', password: 'test-demo', accounts: [account] }))
    vi.stubGlobal('fetch', fetch)
    const signal = new AbortController().signal

    await expect(loadDemoCatalog(signal)).resolves.toEqual({
      quickLogin: false, orgName: '演示组织', password: 'test-demo', accounts: [{ ...account, password: 'test-demo' }],
    })
    expect(fetch).toHaveBeenCalledWith('/demo-accounts.json', { cache: 'no-store', redirect: 'error', signal })
  })

  it('allows explicit quick login in development', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json({
      quickLogin: true, orgName: '演示组织', password: 'test-demo', accounts: [account],
    })))
    expect((await loadDemoCatalog(new AbortController().signal))?.quickLogin).toBe(true)
  })

  it('ignores a SPA fallback page or an incomplete account record', async () => {
    vi.stubGlobal('fetch', vi.fn()
      .mockResolvedValueOnce(new Response('<html></html>', { headers: { 'Content-Type': 'text/html' } }))
      .mockResolvedValueOnce(Response.json({ orgName: '演示组织', password: 'test-demo', accounts: [{ username: 'demo_reader' }] })))
    const signal = new AbortController().signal

    await expect(loadDemoCatalog(signal)).resolves.toBeNull()
    await expect(loadDemoCatalog(signal)).resolves.toBeNull()
  })
})

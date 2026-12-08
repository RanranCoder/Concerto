import { afterEach, expect, it, vi } from 'vitest'
import { type AxiosAdapter } from 'axios'
import { fetchFileBlob, FILE_TRANSFER_TIMEOUT_MS, uploadFile } from './file'
import { http } from './http'
import { useAuthStore } from '@/stores/auth'

const originalAdapter = http.defaults.adapter
afterEach(() => {
  http.defaults.adapter = originalAdapter
  useAuthStore.setState({ token: null, user: null })
})

it('uses separate deadlines and reports byte progress for uploads and blob reads', async () => {
  const blob = new Blob(['fixture'])
  const progress = vi.fn()
  const adapter: AxiosAdapter = async config => {
    expect(config.timeout).toBe(FILE_TRANSFER_TIMEOUT_MS)
    expect(http.defaults.timeout).toBe(30_000)
    const event = { loaded: 1, bytes: 1, lengthComputable: false }
    if (config.method === 'post') {
      expect(config.data.get('bizType')).toBe('PLAN')
      config.onUploadProgress?.(event)
      config.onUploadProgress?.({ ...event, loaded: 5, total: 10, lengthComputable: true })
      return { config, status: 200, statusText: 'OK', headers: {}, data: { code: 200, data: { id: 7 } } }
    }
    expect(config.responseType).toBe('blob')
    config.onDownloadProgress?.({ ...event, loaded: 10, total: 10, lengthComputable: true })
    return { config, status: 200, statusText: 'OK', headers: {}, data: blob }
  }
  http.defaults.adapter = adapter
  await expect(uploadFile(new File(['fixture'], 'example.txt'), 'PLAN', { onProgress: progress })).resolves.toEqual({ id: 7 })
  await expect(fetchFileBlob(7, { onProgress: progress })).resolves.toBe(blob)
  expect(progress.mock.calls).toEqual([[null], [50], [100]])
})

it.each(['the caller cancels', 'the signed-in session changes'])('aborts the transfer when %s', async reason => {
  useAuthStore.setState({ token: 'fixture-a' })
  const controller = new AbortController()
  const seen = vi.fn()
  const adapter: AxiosAdapter = async config => {
    await new Promise<void>(resolve => config.signal?.addEventListener?.('abort', () => {
      seen()
      resolve()
    }))
    return { config, status: 200, statusText: 'OK', headers: {}, data: new Blob() }
  }
  http.defaults.adapter = adapter
  const read = fetchFileBlob(7, { signal: controller.signal })
  if (reason === 'the caller cancels') controller.abort()
  else useAuthStore.setState({ token: 'fixture-b' })
  await expect(read).rejects.toMatchObject({ code: 'ERR_CANCELED' })
  expect(seen).toHaveBeenCalledTimes(1)
})

// @vitest-environment jsdom
import { act, cleanup, render, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchEventSource, type FetchEventSourceInit } from '@microsoft/fetch-event-source'
import { flushStreamDeltas, useAgentStore } from '@/stores/agent'
import { useAuthStore } from '@/stores/auth'
import * as api from '@/api/agent'
import { useAgentStream } from './useAgentStream'

vi.mock('@microsoft/fetch-event-source', () => ({ fetchEventSource: vi.fn() }))
vi.mock('./useAuthorizationSync', () => ({ refreshAuthorization: vi.fn().mockResolvedValue(undefined) }))
vi.mock('@/api/agent', () => ({ agentChat: vi.fn(), getAgentRequest: vi.fn(), listConversations: vi.fn(), agentStreamSince: vi.fn() }))

function Harness() {
  useAgentStream()
  return null
}

const ok = () => new Response(null, { headers: { 'content-type': 'text/event-stream' } })
const frame = (requestId: string, seq: number, note: string) => ({
  id: String(seq), event: 'THINKING',
  data: JSON.stringify({ seq, type: 'THINKING', streamId: 'st_test', payload: { note, requestId }, ts: 1 }),
})

beforeEach(() => {
  vi.clearAllMocks()
  useAgentStore.getState().reset()
  useAuthStore.setState({ token: 'test-bearer' })
  vi.mocked(api.agentChat).mockImplementation(async (...args) => ({
    accepted: true, requestId: args[5]!, streamId: 'st_test',
  }))
  vi.mocked(api.getAgentRequest).mockImplementation(async requestId => ({
    requestId, streamId: 'st_test', conversationId: null, status: 'RUNNING', cancelled: false,
  }))
})

afterEach(() => {
  cleanup()
  useAgentStore.getState().reset()
  useAuthStore.setState({ token: null })
})

async function submit() {
  render(<Harness />)
  await act(() => useAgentStore.getState().sendMessage('核对资料'))
  return useAgentStore.getState().activeRequestId!
}

describe('Agent SSE', () => {
  it('aborts the old connection on a session switch and discards late frames', async () => {
    let connection: FetchEventSourceInit | undefined
    vi.mocked(fetchEventSource).mockImplementationOnce(async (_url, options) => {
      connection = options
      await options.onopen?.(ok())
      await new Promise<void>(resolve => options.signal?.addEventListener('abort', () => resolve(), { once: true }))
    })
    const requestId = await submit()
    act(() => connection!.onmessage?.(frame(requestId, 1, '旧会话过程')))
    expect(useAgentStore.getState().timeline).toHaveLength(1)
    act(() => {
      useAuthStore.setState({ token: 'next-session' })
      expect(connection!.signal?.aborted).toBe(true)
      connection!.onmessage?.(frame(requestId, 2, '迟到的旧会话过程'))
    })
    expect(useAgentStore.getState()).toMatchObject({ timeline: [], outcomes: [], activeStreamId: null })
    expect(fetchEventSource).toHaveBeenCalledTimes(1)
  })
  it('renders reply deltas when the saved result is already available', async () => {
    let connection: FetchEventSourceInit | undefined
    vi.mocked(fetchEventSource).mockImplementation(async (_url, options) => {
      connection = options
      await options.onopen?.(ok())
      await new Promise<void>(resolve => options.signal?.addEventListener('abort', () => resolve(), { once: true }))
    })
    vi.mocked(api.listConversations).mockResolvedValue({ records: [], total: 0, pendingTaskCount: 0, current: 1, size: 20 })
    vi.mocked(api.getAgentRequest).mockImplementation(async requestId => ({
      requestId, streamId: 'st_test', conversationId: 1, status: 'SUCCESS', cancelled: false,
      message: { id: 10, role: 'ASSISTANT', content: '第一段。第二段。' } as api.AgentMessageVO,
    }))
    const requestId = await submit()
    await waitFor(() => expect(connection).toBeDefined())
    const send = (seq: number, type: string, payload: object) => act(() => {
      connection!.onmessage?.({
        id: String(seq), event: type,
        data: JSON.stringify({ seq, type, streamId: 'st_test', payload: { ...payload, requestId }, ts: 1 }),
      })
      flushStreamDeltas()
    })
    send(1, 'MESSAGE_DELTA', { round: 0, text: '第一段。' })
    expect(useAgentStore.getState().outcomes.at(-1)).toMatchObject({ reply: '第一段。', streaming: true })
    send(2, 'MESSAGE_DONE', { messageId: 10, reply: '第一段。第二段。' })
    await waitFor(() => expect(useAgentStore.getState().activeRequestId).toBeNull())
    expect(useAgentStore.getState().outcomes.at(-1)).toMatchObject({ reply: '第一段。第二段。', streaming: false })
  })

  it('reconnects with the applied cursor and ignores duplicates and comment frames', async () => {
    let requestId: string
    const headers: FetchEventSourceInit['headers'][] = []
    vi.mocked(fetchEventSource)
      .mockImplementationOnce(async (_url, options) => {
        headers.push(options?.headers)
        await options?.onopen?.(ok())
        options?.onmessage?.({ id: '', data: '', event: '' })
        options?.onmessage?.(frame(requestId, 1, 'first'))
      })
      .mockImplementationOnce(async (_url, options) => {
        headers.push(options?.headers)
        await options?.onopen?.(ok())
        options?.onmessage?.(frame(requestId, 1, 'first'))
        options?.onmessage?.(frame(requestId, 2, 'second'))
        options?.onmessage?.({ id: '', event: 'stream_closed', data: '{}' })
      })
    const pending = submit()
    requestId = useAgentStore.getState().activeRequestId!
    await pending
    await waitFor(() => expect(useAgentStore.getState().timeline.map(item => item.label)).toEqual(['first', 'second']))
    expect(headers).toMatchObject([
      { Authorization: 'Bearer test-bearer', 'last-event-id': '0' },
      { Authorization: 'Bearer test-bearer', 'last-event-id': '1' },
    ])
    expect(vi.mocked(fetchEventSource).mock.calls[0][0]).toBe('/api/agent/streams/st_test/events')
  })

  it('recovers from a truncated window and stops retrying after server-side revocation', async () => {
    vi.mocked(api.agentStreamSince).mockResolvedValue({ streamId: 'st_test', since: 0, requiresSnapshot: true, lastSeq: 17, events: [] })
    vi.mocked(fetchEventSource)
      .mockImplementationOnce(async (_url, options) => {
        await options?.onopen?.(ok())
        options?.onmessage?.({ id: '', event: 'snapshot_required', data: '{}' })
      })
      .mockImplementationOnce(async (_url, options) => {
        expect(options?.headers?.['last-event-id']).toBe('17')
        await options?.onopen?.(ok())
        options?.onmessage?.({ id: '', event: 'authorization_ended', data: '{}' })
      })
    await submit()
    await waitFor(() => expect(useAgentStore.getState().activeRequestId).toBeNull())
    expect(api.agentStreamSince).toHaveBeenCalledWith('st_test', 0)
    expect(fetchEventSource).toHaveBeenCalledTimes(2)
    expect(useAgentStore.getState().outcomes.at(-1)?.status).toBe('failed')
  })
})

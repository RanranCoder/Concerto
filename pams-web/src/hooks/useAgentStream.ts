import { useEffect } from 'react'
import { isAxiosError } from 'axios'
import { fetchEventSource } from '@microsoft/fetch-event-source'
import type { AgentStreamEvent } from '@/api/agent'
import { useAgentStore } from '@/stores/agent'
import { expireAuthSession, getAuthSessionSignal, getAuthSessionVersion, useAuthStore } from '@/stores/auth'
import { refreshAuthorization } from './useAuthorizationSync'

type StreamEnd = 'closed' | 'snapshot' | 'authorization' | 'missing'

export function useAgentStream() {
  const token = useAuthStore(s => s.token)
  const sessionVersion = useAuthStore(getAuthSessionVersion)
  const streamId = useAgentStore(s => s.activeStreamId)
  const requestId = useAgentStore(s => s.activeRequestId)
  const stopping = useAgentStore(s => s.stopping)

  useEffect(() => {
    if (!token || !streamId || !requestId || stopping || sessionVersion !== getAuthSessionVersion()) return
    const sessionSignal = getAuthSessionSignal()

    let disposed = false
    let attempts = 0
    let connection: AbortController | undefined
    let retry: ReturnType<typeof setTimeout> | undefined
    const current = () => {
      const state = useAgentStore.getState()
      return !disposed && !sessionSignal.aborted &&
        state.activeStreamId === streamId && state.activeRequestId === requestId && !state.stopping
    }
    const endAuthorization = () => {
      useAgentStore.getState().endStreamAuthorization(streamId)
      void refreshAuthorization().catch(() => {})
    }

    const connect = async () => {
      if (!current()) return
      const controller = new AbortController()
      connection = controller
      let end: StreamEnd | undefined
      let lastFrame = Date.now()
      const watchdog = setInterval(() => {
        if (Date.now() - lastFrame > 45_000) controller.abort()
      }, 5000)
      const finish = (reason: StreamEnd) => {
        end = reason
        controller.abort()
      }
      const cursor = useAgentStore.getState().streamCursorFor(streamId)

      try {
        await fetchEventSource(`/api/agent/streams/${encodeURIComponent(streamId)}/events`, {
          headers: { Authorization: `Bearer ${token}`, Accept: 'text/event-stream', 'last-event-id': String(cursor) },
          signal: controller.signal,
          openWhenHidden: true,
          onopen: async response => {
            if (!current()) throw new Error('Agent stream changed')
            if (response.status === 401) {
              expireAuthSession(sessionVersion)
              throw new Error('Agent session expired')
            }
            if (response.status === 403) {
              finish('authorization')
              throw new Error('Agent stream authorization ended')
            }
            if (response.status === 404) {
              finish('missing')
              throw new Error('Agent stream unavailable')
            }
            if (!response.ok || !response.headers.get('content-type')?.startsWith('text/event-stream'))
              throw new Error('Agent stream unavailable')
          },
          onmessage: frame => {
            if (!current() || controller.signal.aborted) return
            lastFrame = Date.now()
            attempts = 0
            if (frame.event === 'authorization_ended') return finish('authorization')
            if (frame.event === 'snapshot_required') return finish('snapshot')
            if (frame.event === 'stream_closed') return finish('closed')
            if (!frame.data) return
            const event = JSON.parse(frame.data) as AgentStreamEvent
            if (event.streamId !== streamId || event.payload?.requestId !== requestId ||
                frame.id !== String(event.seq) || frame.event !== event.type)
              throw new Error('Invalid agent stream event')
            const store = useAgentStore.getState()
            const applied = store.streamCursorFor(streamId)
            if (event.seq <= applied) return
            if (event.seq !== applied + 1) throw new Error('Agent stream cursor gap')
            store.applyStreamEvent(event)
          },
          onerror: error => { throw error }, // Reconnect from the application cursor.
        })
      } catch {
        // Disconnections use the cursor last accepted by the store.
      } finally {
        clearInterval(watchdog)
      }
      if (!current()) return
      if (end === 'authorization') return endAuthorization()
      if (end === 'closed' || end === 'missing') {
        void useAgentStore.getState().reconcileConnection()
        return
      }
      if (end === 'snapshot') {
        try {
          if (!await useAgentStore.getState().recoverStream(streamId)) return
        } catch (error) {
          if (!current()) return
          const status = isAxiosError(error) ? error.response?.status : undefined
          if (status === 401 || status === 403) return endAuthorization()
        }
      }
      if (current()) {
        const delay = Math.min(10_000, 500 * 2 ** Math.min(attempts++, 5))
        retry = setTimeout(() => { void connect() }, delay)
      }
    }

    const dispose = () => {
      disposed = true
      connection?.abort()
      clearTimeout(retry)
    }
    sessionSignal.addEventListener('abort', dispose, { once: true })
    void connect()
    return () => {
      sessionSignal.removeEventListener('abort', dispose)
      dispose()
    }
  }, [requestId, sessionVersion, stopping, streamId, token])
}

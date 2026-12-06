import { refreshAuthorization } from './useAuthorizationSync'
import { useEffect } from 'react'
import { Client } from '@stomp/stompjs'
import SockJS from 'sockjs-client'
import { getAuthSessionSignal, getAuthSessionVersion, useAuthStore } from '@/stores/auth'
import { useOrgStore } from '@/stores/org'
import { useAgentStore } from '@/stores/agent'

export function useWebSocket() {
  const token = useAuthStore((s) => s.token)
  const sessionVersion = useAuthStore(getAuthSessionVersion)
  useEffect(() => {
    if (!token || sessionVersion !== getAuthSessionVersion()) return
    const sessionSignal = getAuthSessionSignal()
    let disposed = false
    const current = () => !disposed && !sessionSignal.aborted

    const client = new Client({
      webSocketFactory: () => new SockJS('/ws'),
      connectHeaders: { Authorization: `Bearer ${token}` },
      reconnectDelay: 5000,
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      onConnect: () => {
        if (!current()) return
        console.log('[WS] 已连接')
        client.subscribe('/user/queue/authorization', () => {
          if (!current()) return
          void refreshAuthorization().catch(() => {})
          void useOrgStore.getState().load()
        })
        // 灵思写操作执行完成（确认后落库的结果）
        // 体验约定（用户反馈）：**不弹通知**——结果由 store 写进对话框（原地变结果块 / 追加结果消息），
        // 这里只做状态收敛（关卡片、刷新待确认计数），不再产生任何 corner 弹窗。
        client.subscribe('/user/queue/agent', (msg) => {
          if (!current()) return
          try {
            const data = JSON.parse(msg.body) as Record<string, unknown>
            if (data.type === 'AGENT_TASK_DONE') {
              useAgentStore.getState().applyTaskDone(data)
            } else if (data.type === 'AGENT_RUN_UPDATED' && typeof data.runId === 'number') {
              const store=useAgentStore.getState()
              const known=store.outcomes.find(o=>o.run?.id===data.runId)?.run
              if (typeof data.eventSeq!=='number' || data.eventSeq>(known?.stateVersion ?? -1)) void store.refreshRun(data.runId)
            }
          } catch (e) {
            console.error('[WS] 解析灵思任务事件失败', e)
          }
        })
        void useAgentStore.getState().reconcileConnection()
      },
      onDisconnect: () => {
        console.log('[WS] 已断开')
      },
      onStompError: (frame) => {
        console.error('[WS] STOMP 错误', frame.headers['message'])
      },
    })

    const dispose = () => {
      if (disposed) return
      disposed = true
      void client.deactivate()
    }
    sessionSignal.addEventListener('abort', dispose, { once: true })
    client.activate()
    return () => {
      sessionSignal.removeEventListener('abort', dispose)
      dispose()
    }
  }, [token, sessionVersion])
}

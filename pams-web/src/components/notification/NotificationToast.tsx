import { useWebSocket } from '@/hooks/useWebSocket'
import { useNotificationStream } from '@/hooks/useNotificationStream'
import { useAgentStream } from '@/hooks/useAgentStream'

export function NotificationToast() {
  useWebSocket()
  useNotificationStream()
  useAgentStream()
  return null
}

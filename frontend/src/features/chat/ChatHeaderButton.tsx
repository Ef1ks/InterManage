import { MessageCircleIcon } from 'lucide-react'
import { useLocation, useNavigate } from 'react-router'
import { useQueryClient } from '@tanstack/react-query'

import { Button } from '@/components/ui/button'
import { useCurrentStore } from '@/features/stores/current-store'
import { api } from '@/lib/api'
import type { ChatConversation } from '@/lib/types'
import { useMediaQuery } from '@/lib/use-media-query'

import { chatKey, useChatUnread } from './api'
import { closeChatDock, DOCK_MEDIA, openChatDock, setChatDockMinimized, useChatDock } from './dock'
import { CHAT_PATH, CONVERSATION_PARAM } from './notifications'

/**
 * Czat w nagłówku (zawsze widoczny, w przeciwieństwie do zwijanego menu) z licznikiem nieprzeczytanych. Klik otwiera
 * najświeższą rozmowę z nieprzeczytanymi, bez nich listę rozmów: na szerokim ekranie w okienku w prawym dolnym rogu
 * (ChatDock, drugi klik je zamyka, a zwinięte rozwija), na wąskim i na stronie czatu jako stronę.
 */
export function ChatHeaderButton() {
  const { data } = useChatUnread()
  const count = data?.total ?? 0
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const storeId = useCurrentStore()?.id
  const wide = useMediaQuery(DOCK_MEDIA)
  const { pathname } = useLocation()
  const dock = useChatDock()
  const inDock = wide && pathname !== CHAT_PATH

  const show = (conversationId: string | null) => {
    if (inDock) openChatDock(conversationId)
    else
      navigate(conversationId ? `${CHAT_PATH}?${CONVERSATION_PARAM}=${encodeURIComponent(conversationId)}` : CHAT_PATH)
  }

  const open = async () => {
    if (inDock && dock.open) {
      // Zwinięty pasek (np. sam pokazany po nowej wiadomości) rozwija się, rozwinięte okienko zamyka.
      if (dock.minimized) setChatDockMinimized(false)
      else closeChatDock()
      return
    }
    if (count === 0) {
      show(inDock ? dock.conversationId : null)
      return
    }
    try {
      const list = await queryClient.fetchQuery({
        queryKey: [...chatKey, 'conversations', storeId ?? null],
        queryFn: () => api<ChatConversation[]>(`/chat/conversations${storeId ? `?storeId=${storeId}` : ''}`),
        staleTime: 10_000,
      })
      const waiting = list.filter((conversation) => !conversation.archived)
      const first =
        waiting.find((conversation) => conversation.unread > 0) ??
        waiting.find((conversation) => conversation.markedUnread)
      show(first?.id ?? null)
    } catch {
      show(null)
    }
  }

  const label = count > 0 ? `Czat: ${count} nieprzeczytanych` : 'Czat'
  return (
    <Button
      variant="ghost"
      size="icon"
      className="relative"
      aria-pressed={inDock ? dock.open && !dock.minimized : undefined}
      aria-label={label}
      title={label}
      onClick={() => void open()}
    >
      <MessageCircleIcon />
      {count > 0 && (
        <span className="pointer-events-none absolute -top-0.5 -right-0.5 min-w-[1.125rem] rounded-full bg-red-600 px-1 text-center text-[0.65rem] leading-[1.125rem] font-bold text-white tabular-nums ring-2 ring-background animate-in zoom-in-50 fade-in-0 duration-200 motion-reduce:animate-none">
          {count > 99 ? '99+' : count}
        </span>
      )}
    </Button>
  )
}

import { useState, type ReactNode } from 'react'
import { useNavigate } from 'react-router'
import { Maximize2Icon, MessagesSquareIcon, XIcon } from 'lucide-react'

import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { useCurrentUser } from '@/features/auth/api'
import { useCurrentStore } from '@/features/stores/current-store'

import { useConversations } from './api'
import { ChatThread } from './ChatThread'
import { ConversationSections, useLiveTyping, useMutedChats } from './conversation-list'
import { closeChatDock, DOCK_WIDTH, showDockConversation, useChatDock, useChatDockVisible } from './dock'
import { conversationTitle } from './format'
import { CHAT_PATH, CONVERSATION_PARAM } from './notifications'
import { ProfileDialogHost } from './profile'

/**
 * Czat w okienku w prawym dolnym rogu: lista rozmów albo rozmowa, bez przechodzenia na stronę czatu. Treść strony
 * odsuwa się o szerokość okienka (AppLayout), więc niczego nie zasłania.
 */
export function ChatDock() {
  const visible = useChatDockVisible()
  if (!visible) return null
  return <DockPanel />
}

function DockPanel() {
  const me = useCurrentUser()
  const store = useCurrentStore()
  const dock = useChatDock()
  const navigate = useNavigate()
  const typing = useLiveTyping()
  const selected = dock.conversationId

  const expand = () => {
    closeChatDock()
    navigate(selected ? `${CHAT_PATH}?${CONVERSATION_PARAM}=${encodeURIComponent(selected)}` : CHAT_PATH)
  }

  const actions = (
    <>
      <Button variant="ghost" size="icon-sm" aria-label="Otwórz pełny czat" title="Otwórz pełny czat" onClick={expand}>
        <Maximize2Icon />
      </Button>
      <Button
        variant="ghost"
        size="icon-sm"
        aria-label="Zamknij okienko czatu"
        title="Zamknij okienko czatu"
        onClick={closeChatDock}
      >
        <XIcon />
      </Button>
    </>
  )

  return (
    <section
      aria-label="Czat"
      data-chat-dock
      style={{ width: DOCK_WIDTH }}
      className="fixed right-3 bottom-3 z-30 flex h-[min(42rem,calc(100svh-var(--chrome-top,3.5rem)-1.5rem))] flex-col overflow-hidden rounded-2xl border bg-card shadow-xl animate-in fade-in-0 slide-in-from-bottom-2 duration-200 motion-reduce:animate-none"
    >
      {selected ? (
        <ChatThread
          key={selected}
          conversationId={selected}
          meId={me.id}
          typingNow={typing.get(selected) ?? []}
          onBack={() => showDockConversation(null)}
          onOpenInfo={expand}
          compact
          headerActions={actions}
        />
      ) : (
        <DockList storeId={store?.id} storeNumber={store?.number} meId={me.id} typing={typing} actions={actions} />
      )}
      <ProfileDialogHost />
    </section>
  )
}

function DockList({
  storeId,
  storeNumber,
  meId,
  typing,
  actions,
}: {
  storeId: string | undefined
  storeNumber: string | undefined
  meId: string
  typing: ReturnType<typeof useLiveTyping>
  actions: ReactNode
}) {
  const { data: conversations, isPending } = useConversations(storeId)
  const muted = useMutedChats()
  const [query, setQuery] = useState('')
  const text = query.trim().toLowerCase()
  const filtered = (conversations ?? []).filter((conversation) =>
    conversationTitle(conversation).toLowerCase().includes(text),
  )

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <header className="flex items-center gap-2 border-b px-3 py-2.5">
        <MessagesSquareIcon className="size-5 text-muted-foreground" />
        <h2 className="flex-1 font-semibold">Czat</h2>
        {actions}
      </header>
      <SearchInput value={query} onChange={setQuery} placeholder="Szukaj rozmowy" className="mx-3 mt-2.5 mb-1" />
      <div className="min-h-0 flex-1 overflow-y-auto pb-3">
        {isPending ? (
          <LoadingPanel className="mx-3 mt-2 h-48 rounded-xl" />
        ) : (
          <ConversationSections
            conversations={filtered}
            storeNumber={storeNumber}
            meId={meId}
            selected={null}
            typing={typing}
            muted={muted}
            onSelect={(id) => showDockConversation(id)}
          />
        )}
      </div>
    </div>
  )
}

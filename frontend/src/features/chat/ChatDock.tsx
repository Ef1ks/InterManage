import { useState, type ReactNode } from 'react'
import { useNavigate } from 'react-router'
import { Maximize2Icon, MessagesSquareIcon, MinusIcon, XIcon } from 'lucide-react'

import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { useCurrentUser } from '@/features/auth/api'
import { useCurrentStore } from '@/features/stores/current-store'
import { cn } from '@/lib/utils'

import { useChatUnread, useConversations } from './api'
import { ChatThread } from './ChatThread'
import { ConversationSections, useLiveTyping, useMutedChats } from './conversation-list'
import {
  closeChatDock,
  DOCK_BAR_WIDTH,
  DOCK_WIDTH,
  setChatDockMinimized,
  showDockConversation,
  useChatDock,
  useChatDockLayout,
} from './dock'
import { ConversationIcon } from './ConversationIcon'
import { conversationTitle } from './format'
import { CHAT_PATH, CONVERSATION_PARAM } from './notifications'
import { ProfileDialogHost } from './profile'

/**
 * Czat w okienku w prawym dolnym rogu jak w Messengerze: lista rozmów albo rozmowa, bez przechodzenia na stronę czatu.
 * Okienko pływa nad stroną przy dolnej krawędzi, zwija się do paska z nazwą rozmowy i licznikiem, a przyciski
 * przyklejone do prawego dolnego rogu stoją obok niego (`--chat-dock` w AppLayout).
 */
export function ChatDock() {
  const layout = useChatDockLayout()
  if (layout === 'open') return <DockPanel />
  if (layout === 'minimized') return <DockBar />
  return null
}

/** Zwinięte okienko: pasek na dole z rozmową (albo „Czat”) i liczbą nieprzeczytanych; klik rozwija. */
function DockBar() {
  const store = useCurrentStore()
  const dock = useChatDock()
  const { data: conversations } = useConversations(store?.id)
  const { data: unread } = useChatUnread()
  const conversation = dock.conversationId
    ? (conversations ?? []).find((item) => item.id === dock.conversationId)
    : undefined
  const count = conversation ? conversation.unread : (unread?.total ?? 0)
  const title = conversation ? conversationTitle(conversation) : 'Czat'
  // Miga po nowej wiadomości, aż ktoś rozwinie okienko albo przeczyta rozmowę (np. w telefonie).
  const alert = dock.alert && count > 0
  return (
    <div
      data-chat-dock
      style={{ width: DOCK_BAR_WIDTH }}
      className={cn(
        'fixed right-4 bottom-0 z-30 flex h-12 items-center gap-1 rounded-t-xl border border-b-0 bg-card pr-1 shadow-xl animate-in fade-in-0 slide-in-from-bottom-2 duration-200 motion-reduce:animate-none',
        alert && 'border-sky-400 dark:border-sky-600',
      )}
    >
      {alert && (
        <>
          <span aria-hidden className="chat-dock-alert pointer-events-none absolute inset-0 -z-10 rounded-t-xl" />
          <span className="sr-only" role="status">
            Nowa wiadomość w czacie
          </span>
        </>
      )}
      <button
        type="button"
        onClick={() => setChatDockMinimized(false)}
        title="Rozwiń czat"
        className="flex h-full min-w-0 flex-1 items-center gap-2 rounded-tl-xl pl-2.5 text-left hover:bg-muted/60"
      >
        {conversation ? (
          <ConversationIcon conversation={conversation} title={title} />
        ) : (
          <MessagesSquareIcon className="size-5 shrink-0 text-muted-foreground" />
        )}
        <span className="min-w-0 flex-1 truncate text-sm font-semibold">{title}</span>
        {count > 0 && (
          <span className="shrink-0 rounded-full bg-red-600 px-1.5 text-[0.7rem] leading-[1.125rem] font-bold text-white tabular-nums">
            {count > 99 ? '99+' : count}
          </span>
        )}
      </button>
      <Button variant="ghost" size="icon-sm" aria-label="Zamknij okienko czatu" title="Zamknij" onClick={closeChatDock}>
        <XIcon />
      </Button>
    </div>
  )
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
      <Button
        variant="ghost"
        size="icon-sm"
        aria-label="Zwiń okienko czatu"
        title="Zwiń"
        onClick={() => setChatDockMinimized(true)}
      >
        <MinusIcon />
      </Button>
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
      className="fixed right-4 bottom-0 z-30 flex h-[min(42rem,calc(100svh-6rem))] flex-col overflow-hidden rounded-t-xl border border-b-0 bg-card shadow-2xl animate-in fade-in-0 slide-in-from-bottom-2 duration-200 motion-reduce:animate-none"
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
        <DockList storeId={store?.id} meId={me.id} typing={typing} actions={actions} />
      )}
      <ProfileDialogHost />
    </section>
  )
}

function DockList({
  storeId,
  meId,
  typing,
  actions,
}: {
  storeId: string | undefined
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

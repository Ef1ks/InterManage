import { useEffect, useMemo, useState } from 'react'
import {
  BanIcon,
  BellOffIcon,
  CameraIcon,
  ChartBarBigIcon,
  ChevronDownIcon,
  FileTextIcon,
  MicIcon,
  PinIcon,
  VideoIcon,
} from 'lucide-react'

import { onLiveMessage } from '@/lib/live-events'
import type { ChatConversation, ChatPerson } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useChatSettings } from './api'
import { useComposerDrafts } from './composer-drafts'
import { ConversationIcon } from './ConversationIcon'
import { attachmentsLabel, conversationTitle, counted, DELETED_MESSAGE, duration, listTime } from './format'
import { plainText } from './markup'
import type { MenuAnchor } from './thread-context'
import { Ticks } from './Ticks'

/*
 * Wiersze listy rozmów i „pisze…” na żywo: wspólne dla strony czatu i okienka czatu w rogu (przez ChatSidebar).
 */

const TYPING_MS = 6_000

/** Wyciszone rozmowy i osoby z ustawień czatu konta. */
export function useMutedChats(): Muted {
  const { data: chatSettings } = useChatSettings()
  return useMemo(
    () => ({
      conversations: new Set(chatSettings?.mutedConversations ?? []),
      users: new Set((chatSettings?.mutedUsers ?? []).map((person) => person.id)),
    }),
    [chatSettings],
  )
}

/** „Pisze…” z wiadomości na żywo: rozmowa → osoby, każda gaśnie sama po kilku sekundach. */
export function useLiveTyping(): Map<string, ChatPerson[]> {
  const [entries, setEntries] = useState<{ conversationId: string; person: ChatPerson; until: number }[]>([])
  useEffect(
    () =>
      onLiveMessage((_store, message) => {
        if (message.topic !== 'chat') return
        const conversationId = String(message.conversationId)
        if (message.type === 'typing') {
          const person = { id: String(message.userId), name: String(message.name ?? ''), avatarUrl: null }
          setEntries((current) => [
            ...current.filter((entry) => !(entry.conversationId === conversationId && entry.person.id === person.id)),
            { conversationId, person, until: Date.now() + TYPING_MS },
          ])
        } else if (message.type === 'message') {
          setEntries((current) =>
            current.filter(
              (entry) => !(entry.conversationId === conversationId && entry.person.id === message.authorId),
            ),
          )
        }
      }),
    [],
  )
  useEffect(() => {
    if (entries.length === 0) return
    const timer = window.setInterval(() => {
      setEntries((current) => {
        const now = Date.now()
        const next = current.filter((entry) => entry.until > now)
        return next.length === current.length ? current : next
      })
    }, 1_000)
    return () => window.clearInterval(timer)
  }, [entries.length])
  return useMemo(() => {
    const map = new Map<string, ChatPerson[]>()
    entries.forEach((entry) => map.set(entry.conversationId, [...(map.get(entry.conversationId) ?? []), entry.person]))
    return map
  }, [entries])
}

// ---------------------------------------------------------------- lista rozmów

export type Muted = { conversations: Set<string>; users: Set<string> }

/** Wyciszona rozmowa, a w rozmowie dwóch osób wyciszona osoba. */
export function isMuted(muted: Muted, conversation: ChatConversation): boolean {
  return (
    muted.conversations.has(conversation.id) ||
    (conversation.kind === 'DIRECT' && !!conversation.peer && muted.users.has(conversation.peer.id))
  )
}

/** Przypięte na górze, dalej od najświeższej wiadomości (rozmowa bez wiadomości na końcu). */
export function sortConversations(conversations: ChatConversation[]): ChatConversation[] {
  return [...conversations].sort((a, b) => {
    if (a.pinned !== b.pinned) return a.pinned ? -1 : 1
    if (a.lastMessageAt === b.lastMessageAt) return 0
    if (!a.lastMessageAt) return 1
    if (!b.lastMessageAt) return -1
    return b.lastMessageAt.localeCompare(a.lastMessageAt)
  })
}

export function ConversationRows({
  conversations,
  meId,
  selected,
  typing,
  muted,
  onSelect,
  onMenu,
}: {
  conversations: ChatConversation[]
  meId: string
  selected: string | null
  typing: Map<string, ChatPerson[]>
  muted: Muted
  onSelect: (id: string) => void
  onMenu: (conversation: ChatConversation, anchor: MenuAnchor) => void
}) {
  const drafts = useComposerDrafts()
  return (
    <ul>
      {conversations.map((conversation) => (
        <ConversationRow
          key={conversation.id}
          conversation={conversation}
          meId={meId}
          active={conversation.id === selected}
          typing={typing.get(conversation.id) ?? []}
          muted={isMuted(muted, conversation)}
          draft={conversation.id === selected ? '' : (drafts[conversation.id] ?? '').trim()}
          onSelect={onSelect}
          onMenu={onMenu}
        />
      ))}
    </ul>
  )
}

function ConversationRow({
  conversation,
  meId,
  active,
  typing,
  muted,
  draft,
  onSelect,
  onMenu,
}: {
  conversation: ChatConversation
  meId: string
  active: boolean
  typing: ChatPerson[]
  muted: boolean
  draft: string
  onSelect: (id: string) => void
  onMenu: (conversation: ChatConversation, anchor: MenuAnchor) => void
}) {
  const title = conversationTitle(conversation)
  const unread = conversation.unread > 0 || conversation.markedUnread
  return (
    <li
      className="group/row relative"
      onContextMenu={(event) => {
        event.preventDefault()
        const point = new DOMRect(event.clientX, event.clientY, 0, 0)
        onMenu(conversation, { getBoundingClientRect: () => point })
      }}
    >
      <button
        type="button"
        onClick={() => onSelect(conversation.id)}
        aria-current={active || undefined}
        className={cn(
          'flex w-full items-center gap-3 px-3 py-2.5 text-left outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset',
          active ? 'bg-accent' : 'hover:bg-muted',
        )}
      >
        <ConversationIcon conversation={conversation} title={title} className="size-12" />
        <span className="min-w-0 flex-1">
          <span className="flex items-baseline gap-2">
            <span className={cn('min-w-0 flex-1 truncate text-[0.95rem]', unread ? 'font-semibold' : 'font-medium')}>
              {title}
            </span>
            {conversation.lastMessageAt && (
              <span
                className={cn(
                  'shrink-0 text-[0.7rem] tabular-nums',
                  unread && !muted ? 'font-semibold text-chat-accent' : 'text-muted-foreground',
                )}
              >
                {listTime(conversation.lastMessageAt)}
              </span>
            )}
          </span>
          <span className="mt-0.5 flex items-center gap-1.5">
            <span
              className={cn(
                'flex min-w-0 flex-1 items-center gap-1 text-[0.8rem]',
                unread ? 'text-foreground' : 'text-muted-foreground',
              )}
            >
              {typing.length > 0 ? (
                <span className="truncate text-chat-accent">{typingPreview(conversation, typing)}</span>
              ) : draft ? (
                <span className="truncate">
                  <span className="font-medium text-chat-accent">Szkic: </span>
                  {draft}
                </span>
              ) : (
                <Preview conversation={conversation} meId={meId} />
              )}
            </span>
            {muted && <BellOffIcon aria-label="Wyciszona" className="size-3.75 shrink-0 text-muted-foreground" />}
            {conversation.pinned && (
              <PinIcon aria-label="Przypięta" className="size-3.75 shrink-0 rotate-45 text-muted-foreground" />
            )}
            {conversation.unreadMentions > 0 && (
              <span
                title="Ktoś Cię tu oznaczył"
                aria-label={`Oznaczenia: ${conversation.unreadMentions}`}
                className={cn(COUNTER, 'bg-chat-accent text-chat-accent-foreground')}
              >
                @
              </span>
            )}
            {unread && (
              <span
                aria-label={
                  conversation.unread > 0 ? `Nieprzeczytane: ${conversation.unread}` : 'Oznaczona jako nieprzeczytana'
                }
                className={cn(
                  COUNTER,
                  muted ? 'bg-muted-foreground/35 text-foreground' : 'bg-chat-accent text-chat-accent-foreground',
                  conversation.unread === 0 && 'size-3 min-w-0 px-0',
                )}
              >
                {conversation.unread > 0 && (conversation.unread > 99 ? '99+' : conversation.unread)}
              </span>
            )}
            {/* Miejsce na strzałkę menu, żeby po najechaniu nie zasłaniała licznika. */}
            <span aria-hidden className="hidden w-5 shrink-0 group-hover/row:block [@media(hover:none)]:block" />
          </span>
        </span>
      </button>
      <button
        type="button"
        aria-label={`Opcje rozmowy: ${title}`}
        title="Opcje rozmowy"
        aria-haspopup="menu"
        onClick={(event) => onMenu(conversation, event.currentTarget)}
        className="absolute right-2 bottom-2.5 flex size-6 items-center justify-center rounded-full text-muted-foreground opacity-0 outline-none group-hover/row:opacity-100 hover:bg-background hover:text-foreground focus-visible:bg-background focus-visible:opacity-100 focus-visible:ring-2 focus-visible:ring-ring [@media(hover:none)]:opacity-100"
      >
        <ChevronDownIcon className="size-4" />
      </button>
    </li>
  )
}

const COUNTER =
  'flex h-5 min-w-5 shrink-0 items-center justify-center rounded-full px-1.5 text-[0.7rem] font-semibold tabular-nums'

function typingPreview(conversation: ChatConversation, typing: ChatPerson[]): string {
  if (conversation.kind === 'DIRECT') return 'pisze…'
  return typing.length === 1 ? `${typing[0].name.split(' ')[0]} pisze…` : `Piszą: ${typing.length}`
}

/** Ostatnia wiadomość jak w WhatsAppie: ptaszki przy mojej, imię w grupie, ikona głosówki, zdjęcia, filmu i ankiety. */
function Preview({ conversation, meId }: { conversation: ChatConversation; meId: string }) {
  const last = conversation.lastMessage
  if (!last) {
    return (
      <span className="truncate">
        {conversation.self
          ? 'Notatki tylko dla Ciebie'
          : conversation.kind === 'GROUP'
            ? counted(conversation.memberCount, 'osoba', 'osoby', 'osób')
            : conversation.kind === 'STORE'
              ? 'Wszyscy z tego sklepu'
              : conversation.kind === 'SYSTEM'
                ? 'Sprawy do załatwienia'
                : 'Napisz pierwszą wiadomość'}
      </span>
    )
  }
  const mine = last.authorId === meId
  return (
    <>
      {mine && !last.retracted && last.status && !conversation.self && <Ticks status={last.status} />}
      {(conversation.kind === 'STORE' || conversation.kind === 'GROUP') && (
        <span className="shrink-0">{mine ? 'Ty' : (last.authorName ?? 'Ktoś').split(' ')[0]}:</span>
      )}
      <PreviewIcon last={last} />
      <span className={cn('truncate', last.retracted && 'italic')}>{previewText(last)}</span>
    </>
  )
}

type Last = NonNullable<ChatConversation['lastMessage']>

function PreviewIcon({ last }: { last: Last }) {
  const props = { 'aria-hidden': true, className: 'size-3.75 shrink-0' }
  if (last.retracted) return <BanIcon {...props} />
  if (last.voiceMs != null) return <MicIcon {...props} />
  if (last.poll) return <ChartBarBigIcon {...props} />
  if (last.attachmentCount === 0) return null
  if (last.videoCount) return <VideoIcon {...props} />
  return last.imageCount ? <CameraIcon {...props} /> : <FileTextIcon {...props} />
}

function previewText(last: Last): string {
  if (last.retracted) return DELETED_MESSAGE
  if (last.voiceMs != null) return duration(last.voiceMs)
  if (last.preview) return plainText(last.preview)
  const label = attachmentsLabel(last)
  return label.charAt(0).toUpperCase() + label.slice(1)
}

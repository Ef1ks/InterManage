import { useEffect, useMemo, useState } from 'react'
import { BellOffIcon } from 'lucide-react'

import { onLiveMessage } from '@/lib/live-events'
import type { ChatConversation, ChatPerson } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useChatSettings } from './api'
import { ConversationIcon } from './ConversationIcon'
import { attachmentsLabel, conversationTitle, listTime } from './format'

/*
 * Lista rozmów (jedna, od najświeższej wiadomości) i „pisze…” na żywo: wspólne dla strony
 * czatu i okienka czatu w rogu (ChatDock).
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

type SectionsProps = {
  conversations: ChatConversation[]
  meId: string
  selected: string | null
  typing: Map<string, ChatPerson[]>
  muted: Muted
  onSelect: (id: string) => void
}

export type Muted = { conversations: Set<string>; users: Set<string> }

export function ConversationSections({ conversations, meId, selected, typing, muted, onSelect }: SectionsProps) {
  // Jedna lista od najświeższej wiadomości: rozmowy sklepu, niezależne i z innych sklepów razem (rozmowa bez
  // wiadomości na końcu).
  const ordered = useMemo(
    () =>
      [...conversations].sort((a, b) => {
        if (a.lastMessageAt === b.lastMessageAt) return 0
        if (!a.lastMessageAt) return 1
        if (!b.lastMessageAt) return -1
        return b.lastMessageAt.localeCompare(a.lastMessageAt)
      }),
    [conversations],
  )
  if (conversations.length === 0) {
    return <p className="px-4 py-6 text-center text-sm text-muted-foreground">Nie ma takich rozmów.</p>
  }
  return (
    <ul className="mt-2">
      {ordered.map((conversation) => (
        <ConversationRow
          key={conversation.id}
          conversation={conversation}
          meId={meId}
          active={conversation.id === selected}
          typing={typing.get(conversation.id) ?? []}
          muted={
            muted.conversations.has(conversation.id) ||
            (conversation.kind === 'DIRECT' && !!conversation.peer && muted.users.has(conversation.peer.id))
          }
          onSelect={onSelect}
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
  onSelect,
}: {
  conversation: ChatConversation
  meId: string
  active: boolean
  typing: ChatPerson[]
  muted: boolean
  onSelect: (id: string) => void
}) {
  const title = conversationTitle(conversation)
  const unread = conversation.unread > 0
  return (
    <li>
      <button
        type="button"
        onClick={() => onSelect(conversation.id)}
        aria-current={active || undefined}
        className={cn(
          'flex w-full items-center gap-3 px-3 py-2 text-left transition-colors duration-100',
          active ? 'bg-primary/10' : 'hover:bg-muted',
        )}
      >
        <ConversationIcon conversation={conversation} title={title} />
        <span className="min-w-0 flex-1">
          <span className="flex items-baseline gap-2">
            <span className={cn('min-w-0 flex-1 truncate text-sm', unread ? 'font-semibold' : 'font-medium')}>
              {title}
            </span>
            {conversation.lastMessageAt && (
              <span
                className={cn('shrink-0 text-[0.7rem] tabular-nums', unread ? 'text-primary' : 'text-muted-foreground')}
              >
                {listTime(conversation.lastMessageAt)}
              </span>
            )}
          </span>
          <span className="flex items-center gap-2">
            <span
              className={cn('min-w-0 flex-1 truncate text-xs', unread ? 'text-foreground' : 'text-muted-foreground')}
            >
              {typing.length > 0 ? (
                <span className="text-emerald-700 dark:text-emerald-400">pisze…</span>
              ) : (
                preview(conversation, meId)
              )}
            </span>
            {muted && <BellOffIcon aria-label="Wyciszona" className="size-3.5 shrink-0 text-muted-foreground" />}
            {conversation.unreadMentions > 0 && (
              <span
                title="Ktoś Cię tu oznaczył"
                aria-label={`Oznaczenia: ${conversation.unreadMentions}`}
                className="shrink-0 rounded-full bg-amber-300 px-1.5 text-[0.7rem] leading-[1.125rem] font-bold text-amber-950 dark:bg-amber-700 dark:text-amber-50"
              >
                @
              </span>
            )}
            {unread && (
              <span
                className={cn(
                  'shrink-0 rounded-full px-1.5 text-[0.7rem] leading-[1.125rem] font-semibold tabular-nums',
                  muted ? 'bg-muted-foreground/30 text-foreground' : 'bg-primary text-primary-foreground',
                )}
              >
                {conversation.unread > 99 ? '99+' : conversation.unread}
              </span>
            )}
          </span>
        </span>
      </button>
    </li>
  )
}

function preview(conversation: ChatConversation, meId: string): string {
  const last = conversation.lastMessage
  if (!last) {
    if (conversation.kind === 'GROUP') return `${conversation.memberCount} osób`
    return conversation.kind === 'STORE' ? 'Wszyscy z tego sklepu' : 'Napisz pierwszą wiadomość'
  }
  const who =
    last.authorId === meId ? 'Ty: ' : conversation.kind === 'DIRECT' ? '' : `${(last.authorName ?? '').split(' ')[0]}: `
  if (last.retracted) return `${who}wiadomość cofnięta`
  if (last.preview) return who + last.preview
  return who + attachmentsLabel(last)
}

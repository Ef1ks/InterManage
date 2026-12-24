import { useEffect, useMemo, useState } from 'react'

import { counted } from './chat-format'
import { onLiveMessage } from './live'
import type { ChatConversation, ChatPerson } from './types'

/** Serwer trzyma „pisze…” 6 s od ostatniego sygnału. */
const TYPING_MS = 6_000

/** „Pisze…” ze strumienia na żywo: rozmowa → osoby, każda gaśnie sama po kilku sekundach albo ze swoją wiadomością. */
export function useLiveTyping(): Map<string, ChatPerson[]> {
  const [entries, setEntries] = useState<{ conversationId: string; person: ChatPerson; until: number }[]>([])
  useEffect(
    () =>
      onLiveMessage((message) => {
        if (message.topic !== 'chat') return
        const conversationId = String(message.conversationId)
        const userId = String(message.userId ?? message.authorId ?? '')
        const others = (entry: { conversationId: string; person: ChatPerson }) =>
          !(entry.conversationId === conversationId && entry.person.id === userId)
        if (message.type === 'typing') {
          const person = { id: userId, name: String(message.name ?? ''), avatarUrl: null }
          setEntries((current) => [
            ...current.filter(others),
            { conversationId, person, until: Date.now() + TYPING_MS },
          ])
        } else if (message.type === 'message') {
          setEntries((current) => (current.every(others) ? current : current.filter(others)))
        }
      }),
    [],
  )
  const waiting = entries.length > 0
  useEffect(() => {
    if (!waiting) return
    const timer = setInterval(() => {
      setEntries((current) => {
        const now = Date.now()
        return current.some((entry) => entry.until <= now) ? current.filter((entry) => entry.until > now) : current
      })
    }, 1_000)
    return () => clearInterval(timer)
  }, [waiting])
  return useMemo(() => {
    const map = new Map<string, ChatPerson[]>()
    entries.forEach((entry) => map.set(entry.conversationId, [...(map.get(entry.conversationId) ?? []), entry.person]))
    return map
  }, [entries])
}

/** Z odpowiedzi serwera i ze strumienia razem, każda osoba raz i beze mnie. */
export function mergeTyping(fromServer: ChatPerson[], live: ChatPerson[], meId: string): ChatPerson[] {
  const byId = new Map<string, ChatPerson>()
  ;[...fromServer, ...live].filter((person) => person.id !== meId).forEach((person) => byId.set(person.id, person))
  return [...byId.values()]
}

/** Pod nazwą rozmowy: „pisze…”, „Anna i Piotr piszą…”. */
export function typingLabel(people: ChatPerson[], group: boolean): string {
  if (!group) return 'pisze…'
  const names = people.map((person) => person.name.split(' ')[0])
  if (names.length === 1) return `${names[0]} pisze…`
  if (names.length === 2) return `${names[0]} i ${names[1]} piszą…`
  return `${counted(names.length, 'osoba', 'osoby', 'osób')} pisze…`
}

/** Na liście rozmów krócej. */
export function typingPreview(conversation: ChatConversation, people: ChatPerson[]): string {
  if (conversation.kind === 'DIRECT') return 'pisze…'
  return people.length === 1 ? `${people[0].name.split(' ')[0]} pisze…` : `Piszą: ${people.length}`
}

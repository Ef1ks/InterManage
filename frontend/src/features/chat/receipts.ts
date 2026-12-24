import type { ChatMessage, ChatMessageStatus, ChatPerson, ChatThread } from '@/lib/types'

export type Receipts = { read: ChatPerson[]; delivered: ChatPerson[]; waiting: ChatPerson[] }

/** Kto wyświetlił wiadomość, do kogo tylko doszła i do kogo jeszcze nie (bez autora). */
export function receiptsOf(thread: ChatThread, message: ChatMessage): Receipts {
  const read = new Set(
    thread.reads.filter((entry) => entry.lastReadAt >= message.createdAt).map((entry) => entry.userId),
  )
  const delivered = new Set(
    thread.deliveries.filter((entry) => entry.at >= message.createdAt).map((entry) => entry.userId),
  )
  const others = thread.members.filter((member) => member.id !== message.authorId)
  return {
    read: others.filter((member) => read.has(member.id)),
    delivered: others.filter((member) => !read.has(member.id) && delivered.has(member.id)),
    waiting: others.filter((member) => !read.has(member.id) && !delivered.has(member.id)),
  }
}

/** Ptaszki: niebieskie dopiero, gdy wyświetlili wszyscy, podwójne szare, gdy doszła do wszystkich. */
export function statusOf(thread: ChatThread, message: ChatMessage): ChatMessageStatus {
  const { read, delivered, waiting } = receiptsOf(thread, message)
  if (waiting.length > 0) return 'SENT'
  return delivered.length > 0 ? 'DELIVERED' : read.length > 0 || thread.conversation.self ? 'READ' : 'SENT'
}

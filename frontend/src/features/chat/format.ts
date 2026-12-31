import type { ChatConversation, ChatReply } from '@/lib/types'

const time = new Intl.DateTimeFormat('pl-PL', { hour: '2-digit', minute: '2-digit' })
const dayMonth = new Intl.DateTimeFormat('pl-PL', { day: 'numeric', month: 'short' })
const weekday = new Intl.DateTimeFormat('pl-PL', { weekday: 'short' })
const fullDay = new Intl.DateTimeFormat('pl-PL', { weekday: 'long', day: 'numeric', month: 'long' })

function sameDay(a: Date, b: Date) {
  return a.getFullYear() === b.getFullYear() && a.getMonth() === b.getMonth() && a.getDate() === b.getDate()
}

/** Godzina wiadomości. */
export function messageTime(iso: string): string {
  return time.format(new Date(iso))
}

/** Na liście rozmów: dziś godzina, w tym tygodniu dzień, dalej data. */
export function listTime(iso: string): string {
  const date = new Date(iso)
  const now = new Date()
  if (sameDay(date, now)) return time.format(date)
  if (now.getTime() - date.getTime() < 6 * 86_400_000) return weekday.format(date)
  return dayMonth.format(date)
}

/** Nagłówek dnia w rozmowie. */
export function dayLabel(iso: string): string {
  const date = new Date(iso)
  const now = new Date()
  if (sameDay(date, now)) return 'Dziś'
  const yesterday = new Date(now)
  yesterday.setDate(now.getDate() - 1)
  if (sameDay(date, yesterday)) return 'Wczoraj'
  return fullDay.format(date)
}

export function isSameDay(a: string, b: string): boolean {
  return sameDay(new Date(a), new Date(b))
}

/** „Teraz”, „5 min temu”, „3 godz. temu”, „wczoraj”, „4 dni temu”. */
export function lastSeen(iso: string | null, online: boolean): string {
  if (online) return 'online'
  if (!iso) return 'jeszcze nie korzystał(a)'
  const minutes = Math.max(1, Math.round((Date.now() - new Date(iso).getTime()) / 60_000))
  if (minutes < 60) return `${minutes} min temu`
  const hours = Math.round(minutes / 60)
  if (hours < 24) return `${hours} godz. temu`
  const days = Math.round(hours / 24)
  if (days === 1) return 'wczoraj'
  if (days < 30) return `${days} dni temu`
  return dayMonth.format(new Date(iso))
}

/** „10:42”, a z innego dnia „3 sty, 10:42”. */
export function doneAtLabel(iso: string): string {
  const date = new Date(iso)
  const today = date.toDateString() === new Date().toDateString()
  return today ? messageTime(iso) : `${dayMonth.format(date)}, ${messageTime(iso)}`
}

export function conversationTitle(conversation: ChatConversation): string {
  if (conversation.kind === 'DIRECT') {
    const name = conversation.peer?.name ?? 'Rozmowa'
    return conversation.self ? `${name} (Ty)` : name
  }
  if (conversation.kind === 'STORE') return conversation.name ?? defaultStoreChatName(conversation)
  return conversation.name ?? (conversation.kind === 'SYSTEM' ? 'Intermanage' : 'Grupa')
}

/** Nazwa czatu sklepu bez własnej nazwy (zarządzający czatem może nadać inną). */
export function defaultStoreChatName(conversation: ChatConversation): string {
  return `Cały sklep ${conversation.storeNumber ?? ''}`.trim()
}

export function fileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} kB`
  return `${(bytes / 1024 / 1024).toFixed(1).replace('.', ',')} MB`
}

export function filesLabel(count: number): string {
  if (count === 1) return 'plik'
  const last = count % 10
  const lastTwo = count % 100
  return last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14) ? `${count} pliki` : `${count} plików`
}

const EMOJI_ONLY = /^(?:\p{Extended_Pictographic}|\p{Emoji_Component}|‍|️|\s)+$/u
const segmenter =
  typeof Intl !== 'undefined' && 'Segmenter' in Intl ? new Intl.Segmenter('pl', { granularity: 'grapheme' }) : null

/** Wiadomość z samych emotek (1-3): w dymku duże, jak w WhatsAppie. Cyfry i # same nie są emotką. */
export function emojiOnly(body: string | null): boolean {
  if (!body || !EMOJI_ONLY.test(body) || !/\p{Extended_Pictographic}/u.test(body)) return false
  const text = body.replace(/\s/g, '')
  const count = segmenter ? Array.from(segmenter.segment(text)).length : Array.from(text).length
  return count <= 3
}

/** Podpis wiadomości bez tekstu na liście rozmów: GIF, zdjęcie albo plik. */
export function attachmentsLabel(last: {
  attachmentCount: number
  imageCount?: number
  gifCount?: number
  videoCount?: number
}): string {
  const count = last.attachmentCount
  if (count > 0 && last.videoCount === count) return count === 1 ? 'film' : `filmy (${count})`
  if (count > 0 && last.gifCount === count) return count === 1 ? 'GIF' : `GIF-y (${count})`
  if (count > 0 && last.imageCount === count) return count === 1 ? 'zdjęcie' : `zdjęcia (${count})`
  return count === 1 ? 'plik' : `pliki (${count})`
}

/** Długość nagrania: „0:07”, „12:30”. */
export function duration(ms: number | null | undefined): string {
  const seconds = Math.max(0, Math.round((ms ?? 0) / 1000))
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`
}

const until = new Intl.DateTimeFormat('pl-PL', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' })

/** „do 14:30” (dziś) albo „do 28 gru, 14:30”. */
export function untilLabel(iso: string): string {
  const date = new Date(iso)
  return `do ${sameDay(date, new Date()) ? time.format(date) : until.format(date)}`
}

/** Podpis cytowanej wiadomości: treść, a bez niej rodzaj załącznika. */
export function replyText(
  reply: Pick<ChatReply, 'preview' | 'attachmentCount' | 'retracted' | 'attachmentKind' | 'durationMs'>,
): string {
  if (reply.retracted) return DELETED_MESSAGE
  if (reply.attachmentKind === 'AUDIO') return `Wiadomość głosowa (${duration(reply.durationMs)})`
  if (reply.preview) return reply.preview
  if (reply.attachmentCount === 1 && reply.attachmentKind === 'IMAGE') return 'Zdjęcie'
  if (reply.attachmentCount === 1 && reply.attachmentKind === 'VIDEO') return 'Film'
  return filesLabel(reply.attachmentCount)
}

export const DELETED_MESSAGE = 'Ta wiadomość została usunięta'

/** Odmiana po liczbie: „1 osoba”, „3 osoby”, „12 osób”. */
export function counted(count: number, one: string, few: string, many: string): string {
  const last = count % 10
  const lastTwo = count % 100
  const word = count === 1 ? one : last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14) ? few : many
  return `${count} ${word}`
}

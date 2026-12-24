/*
 * Formatowanie treści jak w WhatsAppie: *pogrubienie*, _kursywa_, ~przekreślenie~, `kod`, ```blok kodu```, na początku
 * linii „> ” cytat, „- ” albo „* ” punkt, „1. ” lista numerowana. Znaczniki zostają w treści wiadomości, rysuje je
 * dopiero aplikacja. Ta sama zasada jest w telefonie (mobile/src/lib/chat-markup.ts) i na serwerze (ChatFormat, podglądy
 * i powiadomienia): znacznik otwiera się na początku słowa, zamyka na końcu, w jednej linii, więc 3*4 i nazwa_pliku
 * zostają zwykłym tekstem.
 */

export type Inline =
  | { type: 'text'; text: string }
  | { type: 'bold' | 'italic' | 'strike'; children: Inline[] }
  | { type: 'code'; text: string }

export type Block =
  | { type: 'text'; children: Inline[] }
  | { type: 'quote'; children: Inline[] }
  | { type: 'list'; ordered: boolean; start: number; items: Inline[][] }
  | { type: 'code'; text: string }

const FENCE = /```\s?([\s\S]+?)\s?```/g
const CODE = /`([^`\n]+)`/g
const MARK = /(?<![\p{L}\p{N}*_~])([*_~])(?=\S)([^\n]*?\S)\1(?![\p{L}\p{N}*_~])/gu
const URL = /\b(?:https?:\/\/|www\.)[^\s<>"]+/gi
const QUOTE = /^> ?(.+)$/
const BULLET = /^[-*] (.+)$/
const NUMBER = /^(\d{1,3})\. (.+)$/
const KINDS = { '*': 'bold', _: 'italic', '~': 'strike' } as const

/** Treść bez żadnego znacznika nie potrzebuje rozbioru (większość wiadomości). */
export function hasMarkup(text: string): boolean {
  return /[*_~`]|^> |^- |^\d{1,3}\. /m.test(text)
}

export function parseMarkup(text: string): Block[] {
  const blocks: Block[] = []
  let last = 0
  for (const match of text.matchAll(FENCE)) {
    const index = match.index ?? 0
    pushLines(blocks, text.slice(last, index).replace(/\n$/, ''))
    blocks.push({ type: 'code', text: match[1] })
    last = index + match[0].length
    if (text[last] === '\n') last += 1
  }
  pushLines(blocks, text.slice(last))
  return blocks
}

function pushLines(blocks: Block[], text: string) {
  if (!text) return
  // Zwykłe linie idą razem, z zachowanymi enterami; cytaty i listy to osobne bloki.
  let plain: string[] = []
  const flush = () => {
    if (plain.length > 0) blocks.push({ type: 'text', children: parseInline(plain.join('\n')) })
    plain = []
  }
  for (const line of text.split('\n')) {
    const quote = QUOTE.exec(line)
    const bullet = BULLET.exec(line)
    const number = NUMBER.exec(line)
    if (!quote && !bullet && !number) {
      plain.push(line)
      continue
    }
    flush()
    if (quote) {
      blocks.push({ type: 'quote', children: parseInline(quote[1]) })
      continue
    }
    const ordered = number !== null
    const item = parseInline(number ? number[2] : bullet![1])
    const previous = blocks.at(-1)
    if (previous?.type === 'list' && previous.ordered === ordered) previous.items.push(item)
    else blocks.push({ type: 'list', ordered, start: number ? Number(number[1]) : 1, items: [item] })
  }
  flush()
}

function parseInline(text: string): Inline[] {
  const parts: Inline[] = []
  let last = 0
  for (const match of text.matchAll(CODE)) {
    const index = match.index ?? 0
    parts.push(...parseMarks(text.slice(last, index)))
    parts.push({ type: 'code', text: match[1] })
    last = index + match[0].length
  }
  parts.push(...parseMarks(text.slice(last)))
  return parts
}

function parseMarks(text: string): Inline[] {
  if (!text) return []
  // Podkreślnik albo gwiazdka w środku adresu strony to nie formatowanie.
  const links = [...text.matchAll(URL)].map(
    (match) => [match.index ?? 0, (match.index ?? 0) + match[0].length] as const,
  )
  const inLink = (index: number) => links.some(([from, to]) => index > from && index < to)
  const parts: Inline[] = []
  let last = 0
  for (const match of text.matchAll(MARK)) {
    const index = match.index ?? 0
    const end = index + match[0].length
    if (inLink(index) || inLink(end - 1)) continue
    if (index > last) parts.push({ type: 'text', text: text.slice(last, index) })
    parts.push({ type: KINDS[match[1] as keyof typeof KINDS], children: parseMarks(match[2]) })
    last = end
  }
  if (last < text.length) parts.push({ type: 'text', text: text.slice(last) })
  return parts
}

/** Treść bez znaczników (podgląd na liście, cytat, powiadomienie), tak jak robi to serwer. */
export function plainText(text: string): string {
  if (!hasMarkup(text)) return text
  const join = (parts: Inline[]): string =>
    parts.map((part) => (part.type === 'text' || part.type === 'code' ? part.text : join(part.children))).join('')
  return text
    .replace(FENCE, '$1')
    .split('\n')
    .map((line) => join(parseInline(line)))
    .join('\n')
}

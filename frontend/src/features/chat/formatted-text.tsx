import { Fragment, useMemo, type ReactNode } from 'react'

import { linkParts } from '@/lib/links'
import type { ChatMention } from '@/lib/types'
import { cn } from '@/lib/utils'

import { hasMarkup, parseMarkup, type Block, type Inline } from './markup'

type MentionStyle = { pattern: RegExp; toMe: (label: string) => boolean } | null

/**
 * Treść wiadomości: formatowanie jak w WhatsAppie ({@link parseMarkup}), wyróżnione `@oznaczenia` (tylko te, które
 * serwer zapisał przy wiadomości; oznaczenie mnie na żółto), klikalne linki i numery telefonów.
 */
export function FormattedText({
  body,
  mentions,
  meId,
  mentionsMe,
}: {
  body: string
  mentions: ChatMention[]
  meId: string
  mentionsMe: boolean
}) {
  const style = useMemo(() => mentionStyle(mentions, meId, mentionsMe), [mentions, meId, mentionsMe])
  const blocks = useMemo<Block[] | null>(() => (hasMarkup(body) ? parseMarkup(body) : null), [body])
  if (!blocks) return <Leaf text={body} mentions={style} />
  return blocks.map((block, index) => <BlockView key={index} block={block} mentions={style} />)
}

function mentionStyle(mentions: ChatMention[], meId: string, mentionsMe: boolean): MentionStyle {
  if (mentions.length === 0) return null
  const labels = [...new Set(mentions.map((mention) => mention.label))].sort((a, b) => b.length - a.length)
  const mine = new Set(
    mentions
      .filter((mention) => (mention.kind === 'USER' ? mention.id === meId : mentionsMe))
      .map((mention) => mention.label),
  )
  return {
    pattern: new RegExp(`@(?:${labels.map((label) => label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|')})`, 'g'),
    toMe: (label) => mine.has(label),
  }
}

function BlockView({ block, mentions }: { block: Block; mentions: MentionStyle }) {
  switch (block.type) {
    case 'code':
      return (
        <code className="my-0.5 block overflow-x-auto rounded-md bg-black/6 px-2 py-1.5 font-mono text-[0.82em] whitespace-pre dark:bg-black/30">
          {block.text}
        </code>
      )
    case 'quote':
      return (
        <span className="my-0.5 block border-l-3 border-current/35 pl-2 opacity-85">
          <Inlines parts={block.children} mentions={mentions} />
        </span>
      )
    case 'list':
      return (
        <span role="list" className="block">
          {block.items.map((item, index) => (
            <span key={index} role="listitem" className="flex gap-1.5">
              <span aria-hidden className={cn('shrink-0', block.ordered && 'min-w-4 text-right tabular-nums')}>
                {block.ordered ? `${block.start + index}.` : '•'}
              </span>
              <span className="min-w-0 flex-1">
                <Inlines parts={item} mentions={mentions} />
              </span>
            </span>
          ))}
        </span>
      )
    default:
      // Bez własnego bloku: godzina dymka (float) staje wtedy w ostatniej linii tekstu.
      return <Inlines parts={block.children} mentions={mentions} />
  }
}

function Inlines({ parts, mentions }: { parts: Inline[]; mentions: MentionStyle }) {
  return parts.map((part, index) => {
    switch (part.type) {
      case 'text':
        return <Leaf key={index} text={part.text} mentions={mentions} />
      case 'code':
        return (
          <code key={index} className="rounded bg-black/6 px-1 py-px font-mono text-[0.88em] dark:bg-black/30">
            {part.text}
          </code>
        )
      case 'bold':
        return (
          <strong key={index} className="font-semibold">
            <Inlines parts={part.children} mentions={mentions} />
          </strong>
        )
      case 'italic':
        return (
          <em key={index}>
            <Inlines parts={part.children} mentions={mentions} />
          </em>
        )
      default:
        return (
          <s key={index}>
            <Inlines parts={part.children} mentions={mentions} />
          </s>
        )
    }
  })
}

/** Zwykły tekst z oznaczeniami, linkami (nowa karta) i numerami telefonów (`tel:`). */
function Leaf({ text, mentions }: { text: string; mentions: MentionStyle }) {
  if (!mentions) return <Linked text={text} />
  const parts: ReactNode[] = []
  let last = 0
  for (const match of text.matchAll(mentions.pattern)) {
    const index = match.index ?? 0
    if (index > last) parts.push(<Linked key={`t${last}`} text={text.slice(last, index)} />)
    parts.push(
      <span
        key={index}
        className={cn(
          'rounded px-0.5 font-semibold',
          mentions.toMe(match[0].slice(1))
            ? 'bg-amber-300 text-amber-950 dark:bg-amber-700 dark:text-amber-50'
            : 'text-sky-800 dark:text-sky-300',
        )}
      >
        {match[0]}
      </span>,
    )
    last = index + match[0].length
  }
  if (last < text.length) parts.push(<Linked key={`t${last}`} text={text.slice(last)} />)
  return <Fragment>{parts}</Fragment>
}

function Linked({ text }: { text: string }) {
  return linkParts(text).map((part, index) =>
    part.href ? (
      <a
        key={index}
        href={part.href}
        // Numer otwiera program do dzwonienia (telefon, Teams), strona idzie do nowej karty.
        target={part.phone ? undefined : '_blank'}
        rel={part.phone ? undefined : 'noopener noreferrer'}
        title={part.phone ? 'Zadzwoń' : undefined}
        className="text-sky-800 underline underline-offset-2 hover:decoration-2 dark:text-sky-300"
      >
        {part.text}
      </a>
    ) : (
      part.text
    ),
  )
}

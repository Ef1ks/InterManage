import { useMemo, useState, type ReactNode } from 'react'
import { Linking, Platform, Pressable, StyleSheet, Text, View, type TextStyle } from 'react-native'

import { mentionParts } from '@/components/chat-mentions'
import { hasMarkup, parseMarkup, type Block, type Inline } from '@/lib/chat-markup'
import type { ChatColors } from '@/lib/chat-themes'
import { linkParts } from '@/lib/links'
import type { Theme } from '@/lib/theme'
import type { ChatMention } from '@/lib/types'

/*
 * Treść wiadomości: formatowanie jak w WhatsAppie (`parseMarkup`), wyróżnione `@oznaczenia` (tylko te, które serwer
 * zapisał przy wiadomości; oznaczenie mnie na żółto), linki i numery telefonów do dotknięcia.
 */

const MONO = Platform.select({ ios: 'Menlo', default: 'monospace' })
/** Najwyższa wysokość tekstu przed „Czytaj więcej”: dłuższa wiadomość nie zajmuje całego ekranu. */
const COLLAPSED = 380

type Props = {
  body: string
  mentions: ChatMention[]
  meId: string
  mentionsMe: boolean
  theme: Theme
  colors: ChatColors
  color: string
  struck?: boolean
  /** Przytrzymanie linku otwiera to samo menu co przytrzymanie dymka. */
  onLongPress?: () => void
  /** Niewidoczny odstęp na godzinę na końcu ostatniej linii. */
  trailing?: ReactNode
}

/** Czy ostatnia linia to zwykły tekst: wtedy godzina staje w niej, a nie pod listą, cytatem albo kodem. */
export function endsWithText(body: string): boolean {
  if (isLong(body)) return false
  return !hasMarkup(body) || parseMarkup(body).at(-1)?.type === 'text'
}

const isLong = (body: string) => body.length > 700 || body.split('\n').length > 16

export function MessageText(props: Props) {
  const { body, trailing } = props
  const blocks = useMemo<Block[]>(
    () => (hasMarkup(body) ? parseMarkup(body) : [{ type: 'text', children: [{ type: 'text', text: body }] }]),
    [body],
  )
  const content =
    blocks.length === 1 && blocks[0].type === 'text' ? (
      <TextBlock {...props} parts={blocks[0].children} trailing={trailing} />
    ) : (
      <View style={{ gap: 2 }}>
        {blocks.map((block, index) => (
          <BlockView
            key={index}
            {...props}
            block={block}
            trailing={index === blocks.length - 1 ? trailing : undefined}
          />
        ))}
      </View>
    )
  if (!isLong(body)) return content
  return <Collapsible color={props.theme.infoText}>{content}</Collapsible>
}

function Collapsible({ color, children }: { color: string; children: ReactNode }) {
  const [open, setOpen] = useState(false)
  if (open) return <>{children}</>
  return (
    <View>
      <View style={{ maxHeight: COLLAPSED, overflow: 'hidden' }}>
        {/* Nieco ponad granicę: nie warto chować paru linii. */}
        <View onLayout={(event) => event.nativeEvent.layout.height <= COLLAPSED + 48 && setOpen(true)}>{children}</View>
      </View>
      <Pressable onPress={() => setOpen(true)} accessibilityRole="button" hitSlop={8} style={{ paddingTop: 4 }}>
        <Text style={{ color, fontWeight: '600', fontSize: 14.5 }}>Czytaj więcej</Text>
      </Pressable>
    </View>
  )
}

function BlockView({ block, trailing, ...props }: Omit<Props, 'body'> & { block: Block }) {
  switch (block.type) {
    case 'code':
      return (
        <View style={[styles.codeBlock, { backgroundColor: props.colors.insetOut }]}>
          <Text style={{ fontFamily: MONO, fontSize: 13, lineHeight: 18, color: props.color }}>{block.text}</Text>
        </View>
      )
    case 'quote':
      return (
        <View style={[styles.quote, { borderLeftColor: props.colors.meta }]}>
          <TextBlock {...props} parts={block.children} />
        </View>
      )
    case 'list':
      return (
        <View>
          {block.items.map((item, index) => (
            <View key={index} style={{ flexDirection: 'row', gap: 6 }}>
              <Text style={[styles.body, { color: props.color, fontVariant: ['tabular-nums'] }]}>
                {block.ordered ? `${block.start + index}.` : '•'}
              </Text>
              <View style={{ flexShrink: 1 }}>
                <TextBlock {...props} parts={item} />
              </View>
            </View>
          ))}
        </View>
      )
    default:
      return <TextBlock {...props} parts={block.children} trailing={trailing} />
  }
}

function TextBlock({ parts, trailing, ...props }: Omit<Props, 'body'> & { parts: Inline[] }) {
  return (
    <Text style={[styles.body, { color: props.color }, props.struck ? { textDecorationLine: 'line-through' } : null]}>
      <Inlines parts={parts} {...props} />
      {trailing}
    </Text>
  )
}

const MARKS: Record<'bold' | 'italic' | 'strike', TextStyle> = {
  bold: { fontWeight: '700' },
  italic: { fontStyle: 'italic' },
  strike: { textDecorationLine: 'line-through' },
}

function Inlines({ parts, ...props }: Omit<Props, 'body' | 'trailing'> & { parts: Inline[] }): ReactNode {
  return parts.map((part, index) => {
    if (part.type === 'text') return <Leaf key={index} text={part.text} {...props} />
    if (part.type === 'code') {
      return (
        <Text key={index} style={{ fontFamily: MONO, fontSize: 13.5, backgroundColor: props.colors.insetOut }}>
          {part.text}
        </Text>
      )
    }
    return (
      <Text key={index} style={MARKS[part.type]}>
        <Inlines parts={part.children} {...props} />
      </Text>
    )
  })
}

function Leaf({
  text,
  mentions,
  meId,
  mentionsMe,
  theme: t,
  struck,
  onLongPress,
}: Omit<Props, 'body' | 'trailing'> & { text: string }): ReactNode {
  const toMe = new Set(
    mentions
      .filter((mention) => (mention.kind === 'USER' ? mention.id === meId : mentionsMe))
      .map((mention) => mention.label),
  )
  return mentionParts(text, mentions, (part, key) => (
    <Text
      key={key}
      style={{
        fontWeight: '700',
        ...(toMe.has(part.slice(1)) ? { color: t.warnText, backgroundColor: t.warnBg } : { color: t.infoText }),
      }}
    >
      {part}
    </Text>
  )).flatMap<ReactNode>((part, index) =>
    typeof part !== 'string'
      ? [part]
      : linkParts(part).map((piece, at) =>
          piece.href && !struck ? (
            <Text
              key={`l${index}-${at}`}
              accessibilityRole="link"
              onPress={() => void Linking.openURL(piece.href!).catch(() => undefined)}
              onLongPress={onLongPress}
              style={{ color: t.infoText, textDecorationLine: 'underline' }}
            >
              {piece.text}
            </Text>
          ) : (
            piece.text
          ),
        ),
  )
}

const styles = StyleSheet.create({
  body: { fontSize: 15.5, lineHeight: 21 },
  codeBlock: { borderRadius: 6, paddingHorizontal: 8, paddingVertical: 6, marginVertical: 2 },
  quote: { borderLeftWidth: 3, paddingLeft: 8, opacity: 0.85 },
})

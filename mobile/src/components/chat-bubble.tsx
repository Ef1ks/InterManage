import { memo, useState, type ReactNode } from 'react'
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from 'react-native'

import { Avatar } from '@/components/Avatar'
import { MediaGrid } from '@/components/chat-media'
import { ReactionChips, ReplyQuote, SwipeToReply } from '@/components/chat-message-actions'
import { NoticeCard } from '@/components/chat-notice'
import { PollCard } from '@/components/chat-poll'
import { endsWithText, MessageText } from '@/components/chat-text'
import { VoiceMessage } from '@/components/chat-voice'
import { ChatContactCard } from '@/components/ChatContactCard'
import { ChatTicks } from '@/components/ChatTicks'
import { AlertIcon, BanIcon, CheckIcon, ClockIcon, FileIcon, ForwardIcon, StarIcon } from '@/components/icons'
import { showError } from '@/components/Snackbar'
import { openAttachment } from '@/lib/chat-files'
import { dayLabel, DELETED_MESSAGE, emojiOnly, fileSize, messageTime } from '@/lib/chat-format'
import type { OutboxEntry } from '@/lib/chat-outbox'
import { nameColor, type ChatColors } from '@/lib/chat-themes'
import type { Theme } from '@/lib/theme'
import type { ChatAttachment, ChatMessage, ChatMessageStatus } from '@/lib/types'

/** Wiersz rozmowy: wiadomość i to, co stoi nad nią (dzień, kreska nieprzeczytanych). */
export type MessageRowData = {
  message: ChatMessage
  mine: boolean
  startsRun: boolean
  newDay: boolean
  status: ChatMessageStatus
  /** Wiadomość z kolejki wysyłki (jeszcze nie na serwerze): zegar zamiast godziny i ptaszków. */
  outbox: OutboxEntry | null
  /** Pierwsza nieprzeczytana z chwili otwarcia: podpis kreski nad nią. */
  divider: string | null
}

/** Wywołania wierszy: stałe przez całe życie ekranu, żeby zmiana jednego dymka nie rysowała wszystkich. */
export type RowHandlers = {
  openMenu: (message: ChatMessage) => void
  reply: (message: ChatMessage) => void
  react: (message: ChatMessage, emoji: string) => void
  jump: (messageId: string) => void
  openMedia: (attachment: ChatAttachment) => void
  openVotes: (message: ChatMessage) => void
  outbox: (entry: OutboxEntry) => void
  toggle: (messageId: string) => void
}

type Props = {
  row: MessageRowData
  theme: Theme
  colors: ChatColors
  dark: boolean
  meId: string
  /** Czat sklepu i grupa: przy cudzych zdjęcie i imię osoby. */
  group: boolean
  canPost: boolean
  /** Trwa zaznaczanie wielu wiadomości: `null` = nie. */
  selected: boolean | null
  /** Wiadomość, do której właśnie przewinięto: cały wiersz na chwilę podświetlony. */
  highlighted: boolean
  on: RowHandlers
}

export const MessageRow = memo(function MessageRow(props: Props) {
  const { row, theme: t, colors: c, selected, highlighted, on } = props
  const { message, newDay, divider, outbox } = row
  const line = message.system ? (
    <SystemLine text={message.body ?? ''} theme={t} />
  ) : selected === null ? (
    <BubbleLine {...props} />
  ) : (
    <Pressable
      disabled={!!outbox}
      onPress={() => on.toggle(message.id)}
      accessibilityRole="checkbox"
      accessibilityState={{ checked: selected, disabled: !!outbox }}
      accessibilityLabel={`${row.mine ? 'Ty' : (message.authorName ?? 'Ktoś')}: ${message.body ?? 'wiadomość'}`}
      style={[styles.selectable, { opacity: outbox ? 0.6 : 1 }]}
    >
      <View
        style={[
          styles.checkbox,
          selected
            ? { backgroundColor: c.accent, borderColor: c.accent }
            : { backgroundColor: c.in, borderColor: c.meta },
        ]}
      >
        {selected ? <CheckIcon color={c.accentText} size={14} strokeWidth={3} /> : null}
      </View>
      <View pointerEvents="none" style={{ flex: 1 }}>
        <BubbleLine {...props} />
      </View>
    </Pressable>
  )
  return (
    <View>
      {divider ? (
        <View style={styles.divider}>
          <View style={[styles.dividerLine, { backgroundColor: c.accent }]} />
          <Text style={[styles.pill, { backgroundColor: c.in, color: c.accent }]}>{divider}</Text>
          <View style={[styles.dividerLine, { backgroundColor: c.accent }]} />
        </View>
      ) : null}
      {newDay ? (
        <View style={styles.center}>
          <Text style={[styles.pill, { backgroundColor: c.in, color: t.mutedText }]}>
            {dayLabel(message.createdAt)}
          </Text>
        </View>
      ) : null}
      <View>
        {highlighted || selected ? (
          <View pointerEvents="none" style={[styles.wash, { backgroundColor: c.accent }]} />
        ) : null}
        {line}
      </View>
    </View>
  )
})

/** Zmiana w grupie (kto kogo dodał, nowa nazwa): napis na środku, bez menu. */
function SystemLine({ text, theme: t }: { text: string; theme: Theme }) {
  return (
    <View style={styles.center}>
      <Text style={[styles.pill, styles.system, { backgroundColor: t.card, color: t.mutedText }]}>{text}</Text>
    </View>
  )
}

function BubbleLine(props: Props) {
  const { row, theme: t, colors: c, group, canPost, selected, on } = props
  const { message, mine, startsRun, outbox } = row
  const failed = outbox?.state === 'failed'
  const reactions = message.retracted ? [] : (message.reactions ?? [])
  // Usunięta i jeszcze niewysłana nie mają odpowiedzi; menu usuniętej ma „Przywróć” i „Usuń u mnie”.
  const canReply = !outbox && !message.retracted && canPost && selected === null
  return (
    <SwipeToReply enabled={canReply} onReply={() => on.reply(message)} theme={t}>
      <View style={[styles.line, mine ? styles.lineMine : null, startsRun ? { marginTop: 8 } : null]}>
        {group && !mine ? (
          <View style={{ width: 28 }}>
            {startsRun ? <Avatar name={message.authorName ?? '?'} size={28} url={message.authorAvatarUrl} /> : null}
          </View>
        ) : null}
        <View style={[styles.column, mine ? { alignItems: 'flex-end' } : { alignItems: 'flex-start' }]}>
          <Bubble {...props} />
          {reactions.length > 0 ? (
            <ReactionChips
              reactions={reactions}
              mine={mine}
              colors={c}
              theme={t}
              onToggle={(emoji) => on.react(message, emoji)}
            />
          ) : null}
          {message.retracted && message.body !== null ? (
            <Text style={[styles.note, { backgroundColor: c.in, color: t.mutedText }]}>
              Usunięta{message.retractedByName ? ` przez: ${message.retractedByName}` : ''} · treść widzą tylko osoby
              zarządzające czatem
            </Text>
          ) : null}
          {failed && outbox ? (
            <Pressable onPress={() => on.outbox(outbox)} hitSlop={6} accessibilityRole="button">
              <Text style={[styles.note, { backgroundColor: c.in, color: t.danger }]}>
                {outbox.error ?? 'Nie wysłano'} · dotknij, żeby ponowić albo usunąć
              </Text>
            </Pressable>
          ) : null}
        </View>
      </View>
    </SwipeToReply>
  )
}

const OUTBOX_LABELS: Record<OutboxEntry['state'], string> = {
  sending: 'wysyłanie…',
  waiting: 'czeka na sieć',
  failed: 'nie wysłano',
}

const isMediaFile = (type: string) => /^(image|video)\//.test(type)

function Bubble({ row, theme: t, colors: c, dark, meId, group, selected, on }: Props) {
  const { message, mine, startsRun, status, outbox } = row
  const hidden = message.retracted && message.body === null && message.attachments.length === 0
  const voice = message.attachments.find((file) => file.kind === 'AUDIO') ?? null
  const media = message.attachments.filter((file) => file.kind === 'IMAGE' || file.kind === 'VIDEO')
  const documents = message.attachments.filter((file) => file.kind === 'FILE')
  // Wiadomość w kolejce: pliki z telefonu w tym samym miejscu i rozmiarze co po wysłaniu.
  const queuedVoice = outbox?.voice ?? null
  const queued = queuedVoice ? [] : (outbox?.files ?? [])
  const queuedMedia = queued.filter((file) => isMediaFile(file.type))
  const queuedDocuments = queued.filter((file) => !isMediaFile(file.type))
  const hasMedia = media.length > 0 || queuedMedia.length > 0
  const hasDocuments = documents.length > 0 || queuedDocuments.length > 0
  const hasVoice = voice !== null || queuedVoice !== null
  const failed = outbox?.state === 'failed'
  const poll = message.retracted ? null : (message.poll ?? null)
  const notice = message.retracted ? null : (message.notice ?? null)
  // Same emotki (bez plików, cytatu i oznaczeń) stoją duże, bez tła dymka.
  const bigEmoji =
    !message.retracted &&
    !message.replyTo &&
    !message.forwarded &&
    message.attachments.length === 0 &&
    message.mentions.length === 0 &&
    !message.contact &&
    !poll &&
    !outbox?.files.length &&
    emojiOnly(message.body)
  // Samo zdjęcie: godzina na zdjęciu (jak w WhatsAppie), a nie w osobnym pasku pod nim.
  const onPicture = hasMedia && !message.body && !hasDocuments && !message.contact && !message.retracted
  const showAuthor = group && !mine && startsRun
  const author = { name: message.authorName ?? '?', avatarUrl: message.authorAvatarUrl }
  const text = !poll && !notice && message.body && !bigEmoji ? message.body : null
  // Godzina w ostatniej linii tekstu: na jej miejsce idzie niewidoczny odstęp tej samej długości.
  const inline = !!text && !message.contact && !hasDocuments && endsWithText(text)
  const interactive = hasMedia || hasVoice || hasDocuments || !!poll || !!notice || !!message.contact

  const openMenu = () => (outbox ? on.outbox(outbox) : on.openMenu(message))
  const onLongPress = selected === null ? openMenu : undefined

  const time = outbox ? OUTBOX_LABELS[outbox.state] : messageTime(message.createdAt)
  const edited = !!message.editedAt && !message.retracted
  const ticks = mine && !message.retracted && !outbox
  const label = `${edited ? 'edytowano\u00a0' : ''}${time.replace(/ /g, '\u00a0')}`
  const metaColor = onPicture ? '#fff' : failed ? t.danger : c.meta
  const meta = (
    <View style={styles.meta}>
      {message.starred ? <StarIcon color={metaColor} fill={metaColor} size={11} /> : null}
      {outbox ? failed ? <AlertIcon color={metaColor} size={13} /> : <ClockIcon color={metaColor} size={12} /> : null}
      <Text style={[styles.metaText, { color: metaColor }]}>{label}</Text>
      {ticks ? <ChatTicks status={status} colors={c} onPicture={onPicture} /> : null}
    </View>
  )
  // Miejsce na godzinę w ostatnim wierszu treści: same twarde spacje (ok. ¼ em, znak ma ok. ½ em), bo przezroczysty
  // tekst Android rysuje na czarno, a czytnik ekranu czytałby godzinę dwa razy.
  const reserved = Math.ceil(label.length * 2.2) + (ticks ? 6 : 0) + (message.starred ? 5 : 0) + (outbox ? 5 : 0) + 3
  const spacer = <Text style={[styles.metaText, { textDecorationLine: 'none' }]}>{'\u00a0'.repeat(reserved)}</Text>
  const background = mine ? c.out : c.in
  // Pod zdjęciem treść ma własny odstęp od krawędzi dymka.
  const pad = hasMedia ? { paddingHorizontal: 6 } : null

  if (bigEmoji) {
    return (
      <Pressable onLongPress={onLongPress} delayLongPress={350} style={{ gap: 2 }}>
        <Text style={styles.bigEmoji}>{message.body}</Text>
        <View style={[styles.emojiMeta, { backgroundColor: background }]}>{meta}</View>
      </Pressable>
    )
  }

  return (
    <Pressable
      // Dymek z przyciskami w środku (głosówka, ankieta, zdjęcia) nie łączy się w jeden element dla czytnika ekranu.
      accessible={!interactive}
      onPress={outbox && outbox.state !== 'sending' ? () => on.outbox(outbox) : undefined}
      onLongPress={onLongPress}
      delayLongPress={350}
      style={[
        styles.bubble,
        { backgroundColor: background },
        startsRun ? (mine ? { borderTopRightRadius: 0 } : { borderTopLeftRadius: 0 }) : null,
        hasMedia ? { paddingHorizontal: 3, paddingVertical: 3 } : null,
        outbox && !failed ? { opacity: 0.85 } : null,
        failed ? { borderWidth: 1.5, borderColor: t.danger } : null,
      ]}
    >
      {startsRun ? (
        <View
          style={[
            styles.tail,
            { borderTopColor: background },
            mine ? { right: -7, borderRightWidth: 7 } : { left: -7, borderLeftWidth: 7 },
          ]}
        />
      ) : null}
      {showAuthor ? (
        <Text
          numberOfLines={1}
          style={[
            styles.author,
            pad,
            hasMedia ? { paddingTop: 3 } : null,
            { color: nameColor(message.authorId, dark) },
          ]}
        >
          {message.authorName}
        </Text>
      ) : null}
      {hidden ? (
        <View style={styles.deleted}>
          <BanIcon color={c.meta} size={16} />
          <Text style={{ color: c.meta, fontStyle: 'italic', fontSize: 15, lineHeight: 21, flexShrink: 1 }}>
            {DELETED_MESSAGE}
            {spacer}
          </Text>
        </View>
      ) : (
        <>
          {message.forwarded && !message.retracted ? (
            <View style={[styles.forwarded, pad, hasMedia ? { paddingTop: 3 } : null]}>
              <ForwardIcon color={c.meta} size={14} />
              <Text style={{ color: c.meta, fontSize: 12.5, fontStyle: 'italic' }}>Przekazana</Text>
            </View>
          ) : null}
          {message.replyTo ? (
            <ReplyQuote
              reply={message.replyTo}
              meId={meId}
              mine={mine}
              colors={c}
              onPress={() => message.replyTo && on.jump(message.replyTo.id)}
              onLongPress={onLongPress}
            />
          ) : null}
          {hasMedia ? (
            <View>
              {media.length > 0 ? (
                <MediaGrid attachments={media} onOpen={on.openMedia} onLongPress={onLongPress} />
              ) : (
                <MediaGrid files={queuedMedia} />
              )}
              {onPicture ? <View style={styles.pictureMeta}>{meta}</View> : null}
            </View>
          ) : null}
          {hasVoice ? (
            <VoiceMessage
              attachment={message.retracted ? null : voice}
              durationMs={voice?.durationMs ?? queuedVoice?.durationMs}
              waveform={voice?.waveform ?? queuedVoice?.waveform}
              author={author}
              colors={c}
              onLongPress={onLongPress}
            />
          ) : null}
          {notice ? (
            <NoticeCard message={message} notice={notice} theme={t} colors={c} onLongPress={onLongPress} />
          ) : null}
          {poll ? (
            <PollCard
              message={message}
              poll={poll}
              colors={c}
              onShowVotes={() => on.openVotes(message)}
              onLongPress={onLongPress}
            />
          ) : null}
          {text ? (
            <View style={[pad, hasMedia ? { paddingTop: 5, paddingBottom: 3 } : null]}>
              <MessageText
                body={text}
                mentions={message.mentions}
                meId={meId}
                mentionsMe={message.mentionsMe}
                theme={t}
                colors={c}
                color={message.retracted ? c.meta : c.text}
                struck={message.retracted}
                onLongPress={onLongPress}
                trailing={inline ? spacer : undefined}
              />
            </View>
          ) : null}
          {message.contact ? <ChatContactCard person={message.contact} colors={c} /> : null}
          {documents.map((file) => (
            <DocumentRow
              key={file.id}
              name={file.fileName}
              size={file.sizeBytes}
              attachment={message.retracted ? null : file}
              mine={mine}
              colors={c}
              onLongPress={onLongPress}
            />
          ))}
          {queuedDocuments.map((file) => (
            <DocumentRow key={file.uri} name={file.name} size={file.sizeBytes ?? 0} attachment={null} mine colors={c} />
          ))}
        </>
      )}
      {onPicture ? null : (
        <View
          style={
            inline || hidden
              ? [styles.inlineMeta, hasMedia ? { right: 9, bottom: 7 } : null]
              : // Przy głosówce godzina stoi w tej samej linii co długość nagrania.
                [styles.metaRow, pad, hasVoice && !text ? { marginTop: -15 } : null]
          }
        >
          {meta}
        </View>
      )}
    </Pressable>
  )
}

/** Dokument w dymku: dotknięcie pobiera go raz i otwiera w aplikacji telefonu. */
function DocumentRow({
  name,
  size,
  attachment,
  mine,
  colors: c,
  onLongPress,
}: {
  name: string
  size: number
  attachment: ChatAttachment | null
  mine: boolean
  colors: ChatColors
  onLongPress?: () => void
}) {
  const [opening, setOpening] = useState(false)
  const extension = /\.([a-z0-9]{1,5})$/i.exec(name)?.[1]
  let icon: ReactNode = <FileIcon color={c.accent} size={26} strokeWidth={1.6} />
  if (opening) icon = <ActivityIndicator color={c.accent} />
  return (
    <Pressable
      disabled={!attachment || opening}
      onPress={() => {
        if (!attachment) return
        setOpening(true)
        openAttachment(attachment)
          .catch(showError('Nie udało się otworzyć pliku'))
          .finally(() => setOpening(false))
      }}
      onLongPress={onLongPress}
      delayLongPress={350}
      accessibilityRole="button"
      accessibilityLabel={`Otwórz dokument: ${name}`}
      style={({ pressed }) => [
        styles.document,
        { backgroundColor: mine ? c.insetOut : c.insetIn, opacity: pressed ? 0.7 : 1 },
      ]}
    >
      <View style={{ width: 28, alignItems: 'center' }}>{icon}</View>
      <View style={{ flex: 1 }}>
        <Text numberOfLines={2} style={{ color: c.text, fontSize: 14.5, lineHeight: 19, fontWeight: '500' }}>
          {name}
        </Text>
        <Text style={{ color: c.meta, fontSize: 12, fontVariant: ['tabular-nums'] }}>
          {extension ? `${extension.toUpperCase()} · ` : ''}
          {fileSize(size)}
        </Text>
      </View>
    </Pressable>
  )
}

const styles = StyleSheet.create({
  center: { alignItems: 'center', marginVertical: 8, paddingHorizontal: 24 },
  pill: {
    fontSize: 12.5,
    fontWeight: '600',
    paddingHorizontal: 12,
    paddingVertical: 5,
    borderRadius: 8,
    overflow: 'hidden',
  },
  system: { fontWeight: '400', textAlign: 'center' },
  divider: { flexDirection: 'row', alignItems: 'center', gap: 10, marginVertical: 10 },
  dividerLine: { flex: 1, height: 1, opacity: 0.5 },
  wash: { position: 'absolute', top: 0, bottom: 0, left: -10, right: -10, opacity: 0.2 },
  selectable: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  checkbox: {
    width: 22,
    height: 22,
    borderRadius: 6,
    borderWidth: 2,
    alignItems: 'center',
    justifyContent: 'center',
  },
  line: { flexDirection: 'row', alignItems: 'flex-start', gap: 10, marginTop: 2, paddingHorizontal: 2 },
  lineMine: { justifyContent: 'flex-end' },
  column: { maxWidth: '84%', flexShrink: 1 },
  bubble: {
    maxWidth: '100%',
    borderRadius: 10,
    paddingHorizontal: 9,
    paddingVertical: 6,
    boxShadow: '0 1px 0.5px rgba(11, 20, 26, 0.13)',
  },
  tail: { position: 'absolute', top: 0, width: 0, height: 0, borderTopWidth: 9, borderColor: 'transparent' },
  author: { fontSize: 13, fontWeight: '700', marginBottom: 2 },
  deleted: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  forwarded: { flexDirection: 'row', alignItems: 'center', gap: 4, marginBottom: 2 },
  meta: { flexDirection: 'row', alignItems: 'center', gap: 3 },
  metaText: { fontSize: 11.5, lineHeight: 15, fontVariant: ['tabular-nums'] },
  metaRow: { alignSelf: 'flex-end', marginTop: 2 },
  inlineMeta: { position: 'absolute', right: 8, bottom: 5 },
  pictureMeta: {
    position: 'absolute',
    right: 6,
    bottom: 6,
    borderRadius: 999,
    backgroundColor: 'rgba(0,0,0,0.5)',
    paddingHorizontal: 7,
    paddingVertical: 2,
  },
  bigEmoji: { fontSize: 46, lineHeight: 58 },
  emojiMeta: { alignSelf: 'flex-end', borderRadius: 999, paddingHorizontal: 7, paddingVertical: 2 },
  document: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    width: 250,
    maxWidth: '100%',
    borderRadius: 8,
    paddingHorizontal: 10,
    paddingVertical: 8,
    marginTop: 3,
  },
  note: {
    fontSize: 11.5,
    lineHeight: 16,
    borderRadius: 6,
    overflow: 'hidden',
    paddingHorizontal: 7,
    paddingVertical: 2,
    marginTop: 3,
  },
})

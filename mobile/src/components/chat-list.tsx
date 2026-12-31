import { router } from 'expo-router'
import { memo, useCallback, useMemo, useState, type ReactNode } from 'react'
import { Pressable, StyleSheet, Text, TextInput, View } from 'react-native'

import { MuteSheet } from '@/components/chat-thread-parts'
import { ChatTicks } from '@/components/ChatTicks'
import { ConversationIcon } from '@/components/ConversationIcon'
import {
  ArchiveIcon,
  ArchiveRestoreIcon,
  BanIcon,
  BellIcon,
  BellOffIcon,
  CameraIcon,
  CloseIcon,
  FileIcon,
  LogOutIcon,
  MailOpenIcon,
  MessageDotIcon,
  MicIcon,
  PinIcon,
  PinOffIcon,
  PollIcon,
  SearchIcon,
  VideoIcon,
} from '@/components/icons'
import { OptionSheet, type SheetOption } from '@/components/OptionSheet'
import { showError, showSnack } from '@/components/Snackbar'
import { useAuth } from '@/lib/auth'
import { useChatActions, useChatSettings } from '@/lib/chat'
import { useLeaveGroup, useMuteChat } from '@/lib/chat-actions'
import { useChatDrafts } from '@/lib/chat-drafts'
import {
  attachmentsLabel,
  conversationTitle,
  counted,
  DELETED_MESSAGE,
  duration,
  listTime,
  replyText,
} from '@/lib/chat-format'
import { plainText } from '@/lib/chat-markup'
import { useChatColors, type ChatColors } from '@/lib/chat-themes'
import { typingPreview, useLiveTyping } from '@/lib/chat-typing'
import { useTheme, type Theme } from '@/lib/theme'
import type { ChatConversation, ChatMessage, ChatPerson } from '@/lib/types'

/* Wiersze listy rozmów z menu po przytrzymaniu: wspólne dla listy, archiwum i wyników szukania. */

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

/** Rysowanie wierszy razem ze stanem na żywo; `sheets` stoi na ekranie obok listy. */
export function useConversationRows(): {
  renderRow: (conversation: ChatConversation) => ReactNode
  open: (conversation: Pick<ChatConversation, 'id' | 'markedUnread'>) => void
  sheets: ReactNode
} {
  const t = useTheme()
  const c = useChatColors()
  const { me, store } = useAuth()
  const { data: settings } = useChatSettings()
  const { read } = useChatActions()
  const typing = useLiveTyping()
  const drafts = useChatDrafts()
  const [menuFor, setMenuFor] = useState<ChatConversation | null>(null)
  const [muting, setMuting] = useState<ChatConversation | null>(null)
  const meId = me?.id ?? ''

  const muted = useMemo(() => {
    const conversations = new Set(settings?.mutedConversations ?? [])
    const users = new Set((settings?.mutedUsers ?? []).map((person) => person.id))
    return (conversation: ChatConversation) =>
      conversations.has(conversation.id) ||
      (conversation.kind === 'DIRECT' && !!conversation.peer && users.has(conversation.peer.id))
  }, [settings])

  const markRead = read.mutate
  const open = useCallback(
    (conversation: Pick<ChatConversation, 'id' | 'markedUnread'>) => {
      // Oznaczona ręcznie jako nieprzeczytana: samo otwarcie zdejmuje kropkę (nowych wiadomości w niej nie ma).
      if (conversation.markedUnread) markRead(conversation.id)
      router.push({ pathname: '/chat/[id]', params: { id: conversation.id } })
    },
    [markRead],
  )
  const renderRow = useCallback(
    (conversation: ChatConversation) => (
      <ConversationRow
        conversation={conversation}
        meId={meId}
        muted={muted(conversation)}
        typing={typing.get(conversation.id)}
        draft={(drafts[conversation.id] ?? '').trim()}
        theme={t}
        colors={c}
        onOpen={open}
        onMenu={setMenuFor}
      />
    ),
    [meId, muted, typing, drafts, t, c, open],
  )

  return {
    renderRow,
    open,
    sheets: (
      <>
        <RowMenu
          conversation={menuFor}
          muted={!!menuFor && muted(menuFor)}
          storeId={store?.id}
          onMute={setMuting}
          onClose={() => setMenuFor(null)}
        />
        <MuteSheet conversation={muting} onClose={() => setMuting(null)} />
      </>
    ),
  }
}

/** Menu rozmowy po przytrzymaniu wiersza. */
function RowMenu({
  conversation,
  muted,
  storeId,
  onMute,
  onClose,
}: {
  conversation: ChatConversation | null
  muted: boolean
  storeId: string | undefined
  onMute: (conversation: ChatConversation) => void
  onClose: () => void
}) {
  const { setState, read } = useChatActions()
  const { unmute } = useMuteChat()
  const leave = useLeaveGroup()
  // Treść zostaje na czas znikania okna.
  const [shown, setShown] = useState(conversation)
  if (conversation && conversation !== shown) setShown(conversation)
  if (!shown) return null
  const change = (input: { pinned?: boolean; archived?: boolean; markedUnread?: boolean }, onSuccess?: () => void) =>
    setState.mutate(
      { conversationId: shown.id, storeId, ...input },
      { onSuccess, onError: showError('Nie udało się zmienić rozmowy') },
    )
  const archive = (archived: boolean) =>
    change({ archived }, () =>
      showSnack(archived ? 'Rozmowa przeniesiona do archiwum' : 'Rozmowa wróciła na listę', {
        action: { label: 'Cofnij', run: () => change({ archived: !archived }) },
      }),
    )
  const options: SheetOption[] = [
    {
      label: shown.archived ? 'Przywróć z archiwum' : 'Przenieś do archiwum',
      icon: (color) =>
        shown.archived ? <ArchiveRestoreIcon color={color} size={20} /> : <ArchiveIcon color={color} size={20} />,
      onPress: () => archive(!shown.archived),
    },
  ]
  if (!shown.self) {
    options.push(
      muted
        ? {
            label: 'Włącz powiadomienia',
            icon: (color) => <BellIcon color={color} size={20} />,
            onPress: () => unmute(shown),
          }
        : {
            label: shown.kind === 'DIRECT' ? 'Wycisz osobę' : 'Wycisz powiadomienia',
            icon: (color) => <BellOffIcon color={color} size={20} />,
            opens: true,
            onPress: () => onMute(shown),
          },
    )
  }
  if (!shown.archived) {
    options.push({
      label: shown.pinned ? 'Odepnij rozmowę' : 'Przypnij rozmowę',
      icon: (color) => (shown.pinned ? <PinOffIcon color={color} size={20} /> : <PinIcon color={color} size={20} />),
      onPress: () => change({ pinned: !shown.pinned }),
    })
  }
  options.push(
    shown.unread > 0 || shown.markedUnread
      ? {
          label: 'Oznacz jako przeczytaną',
          icon: (color) => <MailOpenIcon color={color} size={20} />,
          onPress: () => read.mutate(shown.id, { onError: showError('Nie udało się oznaczyć jako przeczytanej') }),
        }
      : {
          label: 'Oznacz jako nieprzeczytaną',
          icon: (color) => <MessageDotIcon color={color} size={20} />,
          onPress: () => change({ markedUnread: true }),
        },
  )
  if (shown.kind === 'GROUP') {
    options.push({
      label: 'Opuść grupę',
      icon: (color) => <LogOutIcon color={color} size={20} />,
      danger: true,
      onPress: () => leave(shown),
    })
  }
  return (
    <OptionSheet visible={conversation !== null} title={conversationTitle(shown)} options={options} onClose={onClose} />
  )
}

const ConversationRow = memo(function ConversationRow({
  conversation,
  meId,
  muted,
  typing,
  draft,
  theme: t,
  colors: c,
  onOpen,
  onMenu,
}: {
  conversation: ChatConversation
  meId: string
  muted: boolean
  typing: ChatPerson[] | undefined
  draft: string
  theme: Theme
  colors: ChatColors
  onOpen: (conversation: ChatConversation) => void
  onMenu: (conversation: ChatConversation) => void
}) {
  const title = conversationTitle(conversation)
  const unread = conversation.unread > 0 || conversation.markedUnread
  const previewColor = unread ? t.text : t.mutedText
  return (
    <Pressable
      onPress={() => onOpen(conversation)}
      onLongPress={() => onMenu(conversation)}
      delayLongPress={350}
      accessibilityRole="button"
      accessibilityHint="Przytrzymaj, żeby zobaczyć opcje rozmowy"
      accessibilityActions={[{ name: 'longpress', label: 'Opcje rozmowy' }]}
      onAccessibilityAction={() => onMenu(conversation)}
      style={({ pressed }) => [styles.row, pressed ? { backgroundColor: t.muted } : null]}
    >
      <ConversationIcon conversation={conversation} title={title} size={50} theme={t} />
      <View style={{ flex: 1, minWidth: 0, gap: 2 }}>
        <View style={styles.line}>
          <Text numberOfLines={1} style={[styles.title, { color: t.text, fontWeight: unread ? '700' : '600' }]}>
            {title}
          </Text>
          {conversation.lastMessageAt ? (
            <Text
              style={[styles.time, unread && !muted ? { color: c.accent, fontWeight: '700' } : { color: t.mutedText }]}
            >
              {listTime(conversation.lastMessageAt)}
            </Text>
          ) : null}
        </View>
        <View style={styles.line}>
          <View style={styles.preview}>
            {typing?.length ? (
              <Text numberOfLines={1} style={[styles.previewText, { color: c.accent }]}>
                {typingPreview(conversation, typing)}
              </Text>
            ) : draft ? (
              <Text numberOfLines={1} style={[styles.previewText, { color: previewColor }]}>
                <Text style={{ color: c.accent, fontWeight: '600' }}>Szkic: </Text>
                {draft}
              </Text>
            ) : (
              <Preview conversation={conversation} meId={meId} color={previewColor} colors={c} />
            )}
          </View>
          {muted ? <BellOffIcon color={t.mutedText} size={16} /> : null}
          {conversation.pinned ? <PinIcon color={t.mutedText} size={16} /> : null}
          {conversation.unreadMentions > 0 ? (
            <Text
              accessibilityLabel={`Oznaczenia: ${conversation.unreadMentions}`}
              style={[styles.counter, { backgroundColor: c.accent, color: c.accentText }]}
            >
              @
            </Text>
          ) : null}
          {conversation.unread > 0 ? (
            <Text
              accessibilityLabel={`Nieprzeczytane: ${conversation.unread}`}
              style={[
                styles.counter,
                muted
                  ? { backgroundColor: t.barMuted, color: t.text }
                  : { backgroundColor: c.accent, color: c.accentText },
              ]}
            >
              {conversation.unread > 99 ? '99+' : conversation.unread}
            </Text>
          ) : conversation.markedUnread ? (
            <View
              accessible
              accessibilityLabel="Oznaczona jako nieprzeczytana"
              style={[styles.dot, { backgroundColor: muted ? t.barMuted : c.accent }]}
            />
          ) : null}
        </View>
      </View>
    </Pressable>
  )
})

/** Ostatnia wiadomość jak w WhatsAppie: ptaszki przy mojej, imię w grupie, ikona głosówki, zdjęcia, filmu i ankiety. */
function Preview({
  conversation,
  meId,
  color,
  colors: c,
}: {
  conversation: ChatConversation
  meId: string
  color: string
  colors: ChatColors
}) {
  const last = conversation.lastMessage
  if (!last) {
    return (
      <Text numberOfLines={1} style={[styles.previewText, { color }]}>
        {conversation.self
          ? 'Notatki tylko dla Ciebie'
          : conversation.kind === 'GROUP'
            ? counted(conversation.memberCount, 'osoba', 'osoby', 'osób')
            : conversation.kind === 'STORE'
              ? 'Wszyscy z tego sklepu'
              : conversation.kind === 'SYSTEM'
                ? 'Sprawy do załatwienia'
                : 'Napisz pierwszą wiadomość'}
      </Text>
    )
  }
  const mine = last.authorId === meId
  return (
    <>
      {mine && !last.retracted && last.status && !conversation.self ? (
        <ChatTicks status={last.status} colors={c} size={16} />
      ) : null}
      {conversation.kind === 'STORE' || conversation.kind === 'GROUP' ? (
        <Text style={{ color, fontSize: 14 }}>{mine ? 'Ty' : (last.authorName ?? 'Ktoś').split(' ')[0]}:</Text>
      ) : null}
      <PreviewIcon last={last} color={color} />
      <Text numberOfLines={1} style={[styles.previewText, { color }, last.retracted ? { fontStyle: 'italic' } : null]}>
        {previewText(last)}
      </Text>
    </>
  )
}

type Last = NonNullable<ChatConversation['lastMessage']>

function PreviewIcon({ last, color }: { last: Last; color: string }) {
  if (last.retracted) return <BanIcon color={color} size={15} />
  if (last.voiceMs != null) return <MicIcon color={color} size={15} />
  if (last.poll) return <PollIcon color={color} size={15} />
  if (last.attachmentCount === 0) return null
  if (last.videoCount) return <VideoIcon color={color} size={15} />
  return last.imageCount ? <CameraIcon color={color} size={15} /> : <FileIcon color={color} size={15} />
}

function previewText(last: Last): string {
  if (last.retracted) return DELETED_MESSAGE
  if (last.voiceMs != null) return duration(last.voiceMs)
  if (last.preview) return plainText(last.preview)
  const label = attachmentsLabel(last)
  return label.charAt(0).toUpperCase() + label.slice(1)
}

/** Treść wiadomości jednym zdaniem (gwiazdki): bez znaków formatowania, a bez tekstu rodzaj załącznika. */
export function messageText(message: ChatMessage): string {
  const first = message.attachments[0]
  if (message.contact && !message.body) return `Kontakt: ${message.contact.name}`
  return plainText(
    replyText({
      preview: message.body,
      attachmentCount: message.attachments.length,
      retracted: message.retracted,
      attachmentKind: first?.kind ?? null,
      durationMs: first?.durationMs ?? null,
    }),
  )
}

/** Szukany tekst w wyniku na zielono, jak w WhatsAppie. */
export function Highlighted({ text, query, color }: { text: string; query: string; color: string }) {
  const needle = query.trim().toLowerCase()
  const at = needle ? text.toLowerCase().indexOf(needle) : -1
  if (at < 0) return text
  const end = at + needle.length
  return (
    <>
      {text.slice(0, at)}
      <Text style={{ color, fontWeight: '700' }}>{text.slice(at, end)}</Text>
      {text.slice(end)}
    </>
  )
}

/** Pole szukania z lupą i „×”. */
export function SearchField({
  value,
  onChange,
  placeholder,
  autoFocus = false,
}: {
  value: string
  onChange: (value: string) => void
  placeholder: string
  autoFocus?: boolean
}) {
  const t = useTheme()
  return (
    <View style={[styles.search, { backgroundColor: t.muted }]}>
      <SearchIcon color={t.mutedText} size={18} />
      <TextInput
        value={value}
        onChangeText={onChange}
        placeholder={placeholder}
        placeholderTextColor={t.mutedText}
        autoFocus={autoFocus}
        autoCorrect={false}
        returnKeyType="search"
        style={[styles.searchInput, { color: t.text }]}
      />
      {value ? (
        <Pressable
          onPress={() => onChange('')}
          accessibilityRole="button"
          accessibilityLabel="Wyczyść szukanie"
          hitSlop={12}
        >
          <CloseIcon color={t.mutedText} size={18} />
        </Pressable>
      ) : null}
    </View>
  )
}

export function EmptyNote({ children }: { children: ReactNode }) {
  const t = useTheme()
  return <Text style={[styles.empty, { color: t.mutedText }]}>{children}</Text>
}

const styles = StyleSheet.create({
  row: { flexDirection: 'row', alignItems: 'center', gap: 13, paddingHorizontal: 16, paddingVertical: 10 },
  line: { flexDirection: 'row', alignItems: 'center', gap: 7 },
  title: { flex: 1, fontSize: 16.5 },
  time: { fontSize: 12, fontVariant: ['tabular-nums'] },
  preview: { flex: 1, minWidth: 0, flexDirection: 'row', alignItems: 'center', gap: 4, minHeight: 21 },
  previewText: { flexShrink: 1, fontSize: 14, lineHeight: 19 },
  counter: {
    minWidth: 20,
    height: 20,
    lineHeight: 20,
    borderRadius: 10,
    overflow: 'hidden',
    paddingHorizontal: 6,
    textAlign: 'center',
    fontSize: 12,
    fontWeight: '700',
    fontVariant: ['tabular-nums'],
  },
  dot: { width: 12, height: 12, borderRadius: 6 },
  search: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    height: 44,
    borderRadius: 22,
    paddingHorizontal: 14,
  },
  searchInput: { flex: 1, height: 44, paddingVertical: 0, fontSize: 15.5 },
  empty: { textAlign: 'center', fontSize: 14, lineHeight: 20, paddingHorizontal: 32, paddingVertical: 32 },
})

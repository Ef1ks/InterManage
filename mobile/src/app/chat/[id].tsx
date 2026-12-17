import { router, Stack, useFocusEffect, useLocalSearchParams } from 'expo-router'
import Svg, { Circle, Defs, Pattern, Rect } from 'react-native-svg'
import { Image } from 'expo-image'
import { memo, useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import {
  ActivityIndicator,
  Alert,
  Animated,
  Easing,
  FlatList,
  Linking,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  useColorScheme,
  useWindowDimensions,
  View,
  type ListViewToken as ViewToken,
} from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { KeyboardScreen } from '@/components/KeyboardScreen'
import { Avatar } from '@/components/Avatar'
import { MentionList, mentionOptions, mentionParts, useMentions, type MentionOption } from '@/components/chat-mentions'
import { ImageViewer } from '@/components/ChatImageViewer'
import {
  MessageMenu,
  ReactionChips,
  ReplyBar,
  ReplyQuote,
  replyOf,
  SwipeToReply,
} from '@/components/chat-message-actions'
import { GifPicker } from '@/components/GifPicker'
import { ChatContactCard } from '@/components/ChatContactCard'
import { ConversationIcon } from '@/components/ConversationIcon'
import { CheckIcon, FileIcon, SendIcon } from '@/components/icons'
import { ErrorText, Loading } from '@/components/ui'
import { ApiError, imageSource } from '@/lib/api'
import { linkParts } from '@/lib/links'
import { useAuth } from '@/lib/auth'
import { chatImagePath, sendTyping, useChatActions, useChatInfo, useThread } from '@/lib/chat'
import {
  enqueueMessage,
  removeMessage,
  retryMessage,
  sentImageUri,
  useOutbox,
  type OutboxEntry,
} from '@/lib/chat-outbox'
import { onLiveMessage } from '@/lib/live'
import { useReduceMotion } from '@/lib/motion'
import { MAX_IMAGES, pickImages, type PickedImage } from '@/lib/chat-images'
import { conversationTitle, dayLabel, fileSize, isSameDay, lastSeen, messageTime } from '@/lib/chat-format'
import { chatThemeColors, takeJump } from '@/lib/chat-themes'
import { setOpenChat } from '@/lib/push'
import { useTheme, type Theme } from '@/lib/theme'
import type { ChatAttachment, ChatMessage, ChatReply } from '@/lib/types'

const RUN_GAP_MS = 5 * 60_000
/** Najwięcej porcji (po 50 wiadomości) doczytywanych przy szukaniu wiadomości. */
const MAX_JUMP_PAGES = 120
const VIEWABILITY = { itemVisiblePercentThreshold: 10 }

/** Tło motywu czatu za listą; przy „Kropkach” wzór z kropek (jak w przeglądarce). */
function ChatBackdrop({ color, dots }: { color: string; dots: string | null }) {
  return (
    <View pointerEvents="none" style={[StyleSheet.absoluteFill, { backgroundColor: color }]}>
      {dots ? (
        <Svg width="100%" height="100%">
          <Defs>
            <Pattern id="dots" width={18} height={18} patternUnits="userSpaceOnUse">
              <Circle cx={9} cy={9} r={1.3} fill={dots} />
            </Pattern>
          </Defs>
          <Rect width="100%" height="100%" fill="url(#dots)" />
        </Svg>
      ) : null}
    </View>
  )
}
const TYPING_EVERY_MS = 3_000

type Row = {
  message: ChatMessage
  mine: boolean
  startsRun: boolean
  newDay: boolean
  read: boolean
  /** Wiadomość z kolejki wysyłki (jeszcze nie na serwerze): stan zamiast godziny i ptaszków. */
  outbox: OutboxEntry | null
  /** Pod moją ostatnią wiadomością: kto ją wyświetlił (jak w przeglądarce). */
  seen: { label: string; names: string[] } | null
}

const PENDING_PREFIX = 'pending:'
/** „Pisze…” ze strumienia: serwer trzyma je 6 s od ostatniego sygnału. */
const TYPING_SHOWN_MS = 6_000

/** Wiadomość z kolejki jako dymek w rozmowie (zdjęcia z telefonu pokazuje osobno `LocalImages`). */
function queuedMessage(entry: OutboxEntry): ChatMessage {
  return {
    id: `${PENDING_PREFIX}${entry.clientId}`,
    authorId: entry.author.id,
    authorName: entry.author.name,
    authorAvatarUrl: entry.author.avatarUrl,
    body: entry.body || null,
    createdAt: entry.createdAt,
    retracted: false,
    retractedAt: null,
    retractedByName: null,
    attachments: [],
    mentions: [],
    mentionsMe: false,
    canRetract: false,
    canRestore: false,
    replyTo: entry.replyTo ?? null,
    clientId: entry.clientId,
    reactions: [],
  }
}

const OUTBOX_LABELS: Record<OutboxEntry['state'], string> = {
  sending: 'wysyłanie…',
  waiting: 'czeka na sieć',
  failed: 'nie wysłano',
}

function typingText(people: { name: string }[]) {
  return people.length === 1 ? `${people[0].name.split(' ')[0]} pisze…` : 'kilka osób pisze…'
}

/** Ile osób przeczytało, a przy kilku osobach ich imiona. */
function seenLabel(seenBy: string[], total: number) {
  if (total === 1) return 'Wyświetlona'
  if (seenBy.length >= total) return 'Wyświetlili wszyscy'
  const first = seenBy.map((name) => name.split(' ')[0])
  return seenBy.length <= 3 ? `Wyświetlili: ${first.join(', ')}` : `Wyświetlili: ${seenBy.length} z ${total}`
}

/**
 * Rozmowa w telefonie. Lista jest odwrócona (najnowsze na dole, przy polu pisania), a rozmowa odpytuje serwer co kilka
 * sekund. Przesunięcie dymka w prawo zaczyna odpowiedź, przytrzymanie otwiera menu z reakcjami, „Odpowiedz” i cofnięciem
 * (gdy wolno); plakietki reakcji pod dymkiem dodają albo zdejmują moją. Zdjęcia widać w dymku (dotknięcie powiększa), „+”
 * dołącza zdjęcia z galerii albo aparatu, „@” oznacza osobę, dział albo wszystkich. Inne pliki pobiera się w przeglądarce.
 */
export default function ChatThreadScreen() {
  const { id } = useLocalSearchParams<{ id: string }>()
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { me } = useAuth()
  const meId = me?.id ?? ''
  const thread = useThread(id)
  const { read, retract, restore, react } = useChatActions()
  const [viewing, setViewing] = useState<ChatAttachment | null>(null)
  const { store } = useAuth()
  const info = useChatInfo(id, store?.id)

  // Wiadomości otwartej rozmowy nie pokazują banera powiadomienia.
  useEffect(() => {
    setOpenChat(id)
    return () => setOpenChat(null)
  }, [id])

  const pages = thread.data?.pages
  const first = pages?.[0]
  const messages = useMemo(() => (pages ? [...pages].reverse().flatMap((page) => page.messages) : []), [pages])

  // Kolejka wysyłki: wiadomości tej rozmowy jeszcze nie na serwerze stoją na końcu, aż rozmowa dostanie zapisaną.
  const outbox = useOutbox()
  const queued = useMemo(() => {
    const known = new Set(messages.map((message) => message.clientId).filter(Boolean))
    return outbox.filter((entry) => entry.conversationId === id && !known.has(entry.clientId))
  }, [outbox, messages, id])

  // „Pisze…” ze strumienia na żywo (odpowiedź serwera niesie je tylko przy odpytaniu); znika po 6 s albo z wiadomością.
  const [liveTyping, setLiveTyping] = useState<{ id: string; name: string; until: number }[]>([])
  useEffect(() => {
    const prune = setInterval(() => {
      setLiveTyping((current) => {
        const now = Date.now()
        return current.some((person) => person.until <= now) ? current.filter((person) => person.until > now) : current
      })
    }, 1_000)
    const off = onLiveMessage((message) => {
      if (message.topic !== 'chat' || message.conversationId !== id) return
      const userId = String(message.userId ?? message.authorId ?? '')
      if (message.type === 'typing') {
        const entry = { id: userId, name: String(message.name ?? ''), until: Date.now() + TYPING_SHOWN_MS }
        setLiveTyping((current) => [...current.filter((person) => person.id !== userId), entry])
      } else if (message.type === 'message') {
        setLiveTyping((current) => current.filter((person) => person.id !== userId))
      }
    })
    return () => {
      clearInterval(prune)
      off()
    }
  }, [id])

  // Wynik szukania z ekranu informacji: po powrocie rozmowa doczytuje starsze, aż znajdzie wiadomość.
  const list = useRef<FlatList<Row>>(null)
  const [target, setTarget] = useState<string | null>(null)
  const [highlight, setHighlight] = useState<string | null>(null)
  useFocusEffect(
    useCallback(() => {
      const messageId = takeJump(id)
      if (messageId) setTarget(messageId)
    }, [id]),
  )
  const pageCount = pages?.length ?? 0
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = thread
  useEffect(() => {
    if (!target || !pages) return
    if (messages.some((message) => message.id === target)) return
    if (isFetchingNextPage) return
    if (hasNextPage && pageCount < MAX_JUMP_PAGES) {
      void fetchNextPage()
      return
    }
    // Poza bieżącym przebiegiem efektu: koniec szukania i komunikat.
    requestAnimationFrame(() => {
      setTarget(null)
      Alert.alert('Nie znaleziono tej wiadomości', 'Mogła zostać cofnięta albo jest bardzo stara.')
    })
  }, [target, pages, messages, isFetchingNextPage, hasNextPage, pageCount, fetchNextPage])

  // Pływająca data u góry (jak w WhatsAppie): dzień najwyższej widocznej wiadomości, znika po chwili spokoju.
  const [floatingDay, setFloatingDay] = useState<string | null>(null)
  const topDay = useRef<string | null>(null)
  const hideDay = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  const onViewableItemsChanged = useCallback(({ viewableItems }: { viewableItems: ViewToken[] }) => {
    // Lista jest odwrócona: najwyższy indeks to wiadomość najwyżej na ekranie.
    const top = viewableItems.reduce<ViewToken | null>(
      (best, item) => (best == null || (item.index ?? 0) > (best.index ?? 0) ? item : best),
      null,
    )
    if (top?.item) topDay.current = dayLabel((top.item as Row).message.createdAt)
  }, [])
  useEffect(() => () => clearTimeout(hideDay.current), [])
  const onScroll = useCallback(() => {
    if (topDay.current) setFloatingDay(topDay.current)
    clearTimeout(hideDay.current)
    hideDay.current = setTimeout(() => setFloatingDay(null), 1500)
  }, [])
  const colorScheme = useColorScheme()
  const backdrop = chatThemeColors(first?.theme, colorScheme === 'dark')
  const newest = messages.at(-1)
  const othersCount = first ? first.members.filter((member) => member.id !== meId).length : 0

  const markRead = read.mutate
  useEffect(() => {
    if (!newest || !first) return
    const myRead = first.reads.find((entry) => entry.userId === meId)?.lastReadAt
    if (newest.authorId === meId || (myRead && myRead >= newest.createdAt)) return
    markRead(id)
  }, [id, newest, first, meId, markRead])

  // Odwrócona lista: od najnowszej.
  const rows = useMemo<Row[]>(() => {
    const reads = first?.reads ?? []
    const names = new Map((first?.members ?? []).map((member) => [member.id, member.name]))
    const lastMine = [...messages].reverse().find((message) => message.authorId === meId)
    const waiting = new Map(queued.map((entry) => [`${PENDING_PREFIX}${entry.clientId}`, entry]))
    const all = [...messages, ...queued.map(queuedMessage)]
    const result = all.map((message, index) => {
      const previous = all[index - 1]
      const newDay = !previous || !isSameDay(previous.createdAt, message.createdAt)
      const mine = message.authorId === meId
      const outboxEntry = waiting.get(message.id) ?? null
      const seen = mine ? reads.filter((entry) => entry.userId !== meId && entry.lastReadAt >= message.createdAt) : []
      const readers = seen.length
      return {
        outbox: outboxEntry,
        seen:
          message.id === lastMine?.id && othersCount > 0 && seen.length > 0
            ? (() => {
                const seenNames = seen.map((entry) => names.get(entry.userId) ?? '').filter(Boolean)
                return { label: seenLabel(seenNames, othersCount), names: seenNames }
              })()
            : null,
        message,
        mine,
        newDay,
        startsRun:
          newDay ||
          previous.authorId !== message.authorId ||
          new Date(message.createdAt).getTime() - new Date(previous.createdAt).getTime() > RUN_GAP_MS,
        read: mine && othersCount > 0 && readers >= othersCount,
      }
    })
    return result.reverse()
  }, [messages, queued, first?.reads, first?.members, meId, othersCount])

  // Przytrzymanie otwiera menu wiadomości; przesunięcie w prawo od razu zaczyna odpowiedź.
  const [menuFor, setMenuFor] = useState<ChatMessage | null>(null)
  const [replying, setReplying] = useState<ChatReply | null>(null)
  const closeMenu = useCallback(() => setMenuFor(null), [])
  const fail = useCallback(
    (error: Error) => Alert.alert('Nie udało się', error instanceof ApiError ? error.message : undefined),
    [],
  )
  const onReply = useCallback((message: ChatMessage) => setReplying(replyOf(message)), [])
  const reactMutate = react.mutate
  const onReact = useCallback(
    (message: ChatMessage, emoji: string) => reactMutate({ messageId: message.id, emoji }, { onError: fail }),
    [reactMutate, fail],
  )
  const retractMutate = retract.mutate
  const onRetract = useCallback(
    (message: ChatMessage) =>
      Alert.alert('Cofnąć wiadomość?', 'Zniknie u wszystkich, zostanie napis „Wiadomość cofnięta”.', [
        { text: 'Anuluj', style: 'cancel' },
        {
          text: 'Cofnij dla wszystkich',
          style: 'destructive',
          onPress: () => retractMutate(message.id, { onError: fail }),
        },
      ]),
    [retractMutate, fail],
  )
  const restoreMutate = restore.mutate
  const onRestore = useCallback(
    (message: ChatMessage) => restoreMutate(message.id, { onError: fail }),
    [restoreMutate, fail],
  )
  // Cytat w dymku: przewinięcie do wiadomości (starsze doczytuje to samo szukanie co wynik z ekranu informacji).
  const onJump = useCallback((messageId: string) => setTarget(messageId), [])

  // Wiadomość z kolejki: niewysłana (odrzucona) do ponowienia albo usunięcia, czekająca do usunięcia.
  const onOutboxPress = useCallback((entry: OutboxEntry) => {
    Alert.alert(
      entry.state === 'failed' ? 'Wiadomość nie została wysłana' : 'Wiadomość czeka na wysłanie',
      entry.state === 'failed'
        ? (entry.error ?? undefined)
        : `Wyślę ją sama, gdy będzie sieć.${
            entry.error
              ? `

Ostatnia próba: ${entry.error}`
              : ''
          }`,
      [
        { text: 'Anuluj', style: 'cancel' },
        { text: 'Usuń', style: 'destructive', onPress: () => removeMessage(entry.clientId) },
        { text: entry.state === 'failed' ? 'Ponów' : 'Wyślij teraz', onPress: () => retryMessage(entry.clientId) },
      ],
    )
  }, [])

  const showAuthors = first?.conversation.kind !== 'DIRECT'
  // Szukana wiadomość jest już w liście: przewinięcie do niej i krótkie podświetlenie.
  const targetIndex = target ? rows.findIndex((row) => row.message.id === target) : -1
  useEffect(() => {
    if (targetIndex < 0 || !target) return
    const messageId = target
    requestAnimationFrame(() => {
      setTarget(null)
      list.current?.scrollToIndex({ index: targetIndex, viewPosition: 0.5, animated: true })
      setHighlight(messageId)
      setTimeout(() => setHighlight((current) => (current === messageId ? null : current)), 1800)
    })
  }, [targetIndex, target])

  const renderItem = useCallback(
    ({ item }: { item: Row }) => (
      <MessageRow
        row={item}
        theme={t}
        showAuthor={showAuthors}
        onLongPress={setMenuFor}
        onReply={onReply}
        onReact={onReact}
        onJump={onJump}
        onOpenImage={setViewing}
        onFailedPress={onOutboxPress}
        highlighted={item.message.id === highlight}
      />
    ),
    [t, showAuthors, onReply, onReact, onJump, onOutboxPress, highlight],
  )
  const options = useMemo(
    () => (first ? mentionOptions(first.members, first.departments, first.canMentionAll, meId) : []),
    [first, meId],
  )

  if (thread.isPending) return <Loading />
  if (thread.isError || !first) {
    return (
      <View style={{ padding: 20 }}>
        <ErrorText>{thread.error?.message ?? 'Nie udało się wczytać rozmowy.'}</ErrorText>
      </View>
    )
  }

  // Z odpowiedzi serwera i ze strumienia na żywo, każda osoba raz.
  const typing = [
    ...first.typing.filter((person) => person.id !== meId),
    ...liveTyping.filter((person) => person.id !== meId && !first.typing.some((other) => other.id === person.id)),
  ]
  const title = conversationTitle(first.conversation)
  // Pod nazwą jak w WhatsAppie: ostatnia aktywność drugiej osoby albo liczba członków.
  const peer = info.data?.peer ?? null
  const status =
    first.conversation.kind === 'DIRECT'
      ? peer
        ? peer.online
          ? 'online'
          : `ostatnio ${lastSeen(peer.lastSeenAt, false)}`
        : null
      : `${first.members.length} ${first.members.length === 1 ? 'członek' : 'członków'} · dotknij, żeby zobaczyć`

  return (
    <KeyboardScreen>
      <Stack.Screen
        options={{
          title,
          headerTitle: () => (
            <Pressable
              onPress={() => router.push(`/chat/info?id=${id}`)}
              accessibilityRole="button"
              accessibilityLabel={`${title}, informacje o rozmowie`}
              hitSlop={6}
              style={({ pressed }) => [styles.headerButton, { opacity: pressed ? 0.7 : 1 }]}
            >
              <ConversationIcon conversation={first.conversation} title={title} size={34} theme={t} />
              <View style={{ flexShrink: 1 }}>
                <Text numberOfLines={1} style={[styles.headerTitle, { color: t.text }]}>
                  {title}
                </Text>
                {typing.length > 0 ? (
                  <Text style={[styles.headerSub, { color: t.okText }]}>{typingText(typing)}</Text>
                ) : status ? (
                  <Text numberOfLines={1} style={[styles.headerSub, { color: peer?.online ? t.up : t.mutedText }]}>
                    {status}
                  </Text>
                ) : null}
              </View>
            </Pressable>
          ),
        }}
      />
      {/* Pusta rozmowa poza odwróconą listą: Android odwraca ją w obu osiach, więc napis w niej wychodził lustrzany. */}
      {rows.length === 0 ? (
        <View style={styles.emptyWrap}>
          <Text style={[styles.empty, { color: t.mutedText }]}>Nie ma jeszcze wiadomości. Napisz pierwszą.</Text>
        </View>
      ) : null}
      {backdrop ? <ChatBackdrop color={backdrop.background} dots={backdrop.dots} /> : null}
      <FlatList
        ref={list}
        style={rows.length === 0 ? { display: 'none' } : undefined}
        inverted
        data={rows}
        extraData={highlight}
        onViewableItemsChanged={onViewableItemsChanged}
        viewabilityConfig={VIEWABILITY}
        onScroll={onScroll}
        scrollEventThrottle={100}
        onScrollToIndexFailed={({ index, averageItemLength }) => {
          // Wiersz jeszcze nienarysowany: najpierw w przybliżone miejsce, potem dokładnie.
          list.current?.scrollToOffset({ offset: index * averageItemLength, animated: false })
          setTimeout(() => list.current?.scrollToIndex({ index, viewPosition: 0.5, animated: true }), 120)
        }}
        keyExtractor={(item) => item.message.id}
        renderItem={renderItem}
        contentContainerStyle={{ paddingHorizontal: 12, paddingVertical: 12 }}
        onEndReached={() => {
          if (thread.hasNextPage && !thread.isFetchingNextPage) void thread.fetchNextPage()
        }}
        onEndReachedThreshold={0.3}
        ListFooterComponent={thread.isFetchingNextPage ? <ActivityIndicator style={{ margin: 12 }} /> : undefined}
        // Odwrócona lista: nagłówek stoi na samym dole, pod najnowszą wiadomością.
        ListHeaderComponent={typing.length > 0 ? <TypingDots theme={t} label={typingText(typing)} /> : undefined}
        keyboardDismissMode="interactive"
        keyboardShouldPersistTaps="handled"
      />
      {floatingDay || target ? (
        <View pointerEvents="none" style={styles.floatingWrap}>
          <Text
            style={[
              styles.floating,
              { backgroundColor: target ? t.primary : t.card, color: target ? t.primaryText : t.mutedText },
            ]}
          >
            {target ? 'Szukam wiadomości…' : floatingDay}
          </Text>
        </View>
      ) : null}
      <Composer
        conversationId={id}
        theme={t}
        bottom={insets.bottom}
        options={options}
        reply={replying}
        onReplyChange={setReplying}
      />
      <ImageViewer attachment={viewing} onClose={() => setViewing(null)} />
      <MessageMenu
        message={menuFor}
        theme={t}
        onClose={closeMenu}
        onReact={onReact}
        onReply={onReply}
        onRetract={onRetract}
        onRestore={onRestore}
      />
    </KeyboardScreen>
  )
}

const MessageRow = memo(function MessageRow({
  row,
  theme: t,
  showAuthor,
  onLongPress,
  onReply,
  onReact,
  onJump,
  onOpenImage,
  onFailedPress,
  highlighted,
}: {
  row: Row
  theme: Theme
  showAuthor: boolean
  onLongPress: (message: ChatMessage) => void
  onReply: (message: ChatMessage) => void
  onReact: (message: ChatMessage, emoji: string) => void
  onJump: (messageId: string) => void
  onOpenImage: (attachment: ChatAttachment) => void
  onFailedPress: (entry: OutboxEntry) => void
  highlighted: boolean
}) {
  const { message, mine, startsRun, newDay, read, outbox, seen } = row
  const pending = outbox !== null
  const failed = outbox?.state === 'failed'
  const hidden = message.retracted && message.body === null
  const images = hidden ? [] : message.attachments.filter((file) => file.kind === 'IMAGE')
  const files = message.attachments.filter((file) => file.kind !== 'IMAGE')
  const bubbleColor = hidden ? 'transparent' : mine && !message.retracted ? t.primary : t.muted
  const textColor = mine && !message.retracted ? t.primaryText : message.retracted ? t.mutedText : t.text
  const withImages = images.length > 0
  const reactions = message.retracted ? [] : (message.reactions ?? [])
  // Cofnięta (bez treści) i jeszcze niewysłana nie mają odpowiedzi ani reakcji; przywrócenie dalej z przytrzymania.
  const interactive = !pending && !message.retracted
  return (
    <View>
      {newDay ? (
        <View style={styles.dayWrap}>
          <Text style={[styles.day, { backgroundColor: t.muted, color: t.mutedText }]}>
            {dayLabel(message.createdAt)}
          </Text>
        </View>
      ) : null}
      <View style={[styles.line, mine ? styles.lineMine : null, startsRun ? { marginTop: 10 } : null]}>
        {!mine ? (
          <View style={{ width: 32 }}>
            {startsRun ? <Avatar name={message.authorName ?? '?'} size={32} url={message.authorAvatarUrl} /> : null}
          </View>
        ) : null}
        <View style={[styles.column, mine ? { alignItems: 'flex-end' } : null]}>
          {showAuthor && !mine && startsRun ? (
            <Text style={[styles.author, { color: t.mutedText }]}>{message.authorName}</Text>
          ) : null}
          <SwipeToReply enabled={interactive} onReply={() => onReply(message)} theme={t}>
            <Pressable
              onPress={outbox && outbox.state !== 'sending' ? () => onFailedPress(outbox) : undefined}
              onLongPress={
                outbox
                  ? () => onFailedPress(outbox)
                  : interactive || message.canRestore
                    ? () => onLongPress(message)
                    : undefined
              }
              delayLongPress={350}
              style={[
                styles.bubble,
                { backgroundColor: bubbleColor },
                hidden ? { borderWidth: 1, borderStyle: 'dashed', borderColor: t.border } : null,
                // Oznaczenie mnie: bursztynowa obwódka jak w przeglądarce.
                message.mentionsMe && !hidden ? { borderWidth: 2, borderColor: t.chartYearAgo } : null,
                withImages ? { paddingHorizontal: 4, paddingTop: 4 } : null,
                // Wiadomość z wyniku szukania: obwódka na chwilę.
                highlighted ? { borderWidth: 2, borderColor: t.chartNow } : null,
                pending && !failed ? { opacity: 0.75 } : null,
                failed ? { borderWidth: 2, borderColor: t.danger } : null,
              ]}
            >
              {hidden ? (
                <Text style={[styles.body, { color: t.mutedText, fontStyle: 'italic' }]}>Wiadomość cofnięta</Text>
              ) : (
                <>
                  {message.replyTo ? (
                    <View style={withImages ? { paddingHorizontal: 4 } : null}>
                      <ReplyQuote
                        reply={message.replyTo}
                        mine={mine && !message.retracted}
                        theme={t}
                        onPress={() => message.replyTo && onJump(message.replyTo.id)}
                      />
                    </View>
                  ) : null}
                  {withImages ? <MessageImages images={images} theme={t} onOpen={onOpenImage} /> : null}
                  {outbox && outbox.images.length > 0 ? <LocalImages images={outbox.images} /> : null}
                  {message.body ? (
                    <Text
                      style={[
                        styles.body,
                        { color: textColor },
                        withImages ? { paddingHorizontal: 8, paddingTop: 4 } : null,
                        message.retracted ? { textDecorationLine: 'line-through' } : null,
                      ]}
                    >
                      {mentionParts(message.body, message.mentions, (part, key) => (
                        <Text
                          key={key}
                          style={{
                            fontWeight: '700',
                            color: mine && !message.retracted ? t.primaryText : t.infoText,
                            backgroundColor: mine && !message.retracted ? 'rgba(255,255,255,0.18)' : t.infoBg,
                          }}
                        >
                          {part}
                        </Text>
                      )).flatMap<ReactNode>((part, index) =>
                        typeof part === 'string'
                          ? linkParts(part).map((piece, at) =>
                              piece.href && !message.retracted ? (
                                <Text
                                  key={`l${index}-${at}`}
                                  accessibilityRole="link"
                                  onPress={() => void Linking.openURL(piece.href!).catch(() => undefined)}
                                  // Przytrzymanie linku otwiera to samo menu co przytrzymanie dymka.
                                  onLongPress={interactive ? () => onLongPress(message) : undefined}
                                  style={{
                                    fontWeight: '600',
                                    textDecorationLine: 'underline',
                                    color: mine ? t.primaryText : t.infoText,
                                  }}
                                >
                                  {piece.text}
                                </Text>
                              ) : (
                                piece.text
                              ),
                            )
                          : [part],
                      )}
                    </Text>
                  ) : null}
                  {message.contact && !hidden ? (
                    <ChatContactCard person={message.contact} mine={mine && !message.retracted} theme={t} />
                  ) : null}
                  {files.map((file) => (
                    <View
                      key={file.id}
                      style={[styles.file, { backgroundColor: mine ? 'rgba(255,255,255,0.15)' : t.card }]}
                    >
                      <FileIcon color={textColor} size={16} />
                      <Text numberOfLines={1} style={[styles.fileName, { color: textColor }]}>
                        {file.fileName}
                      </Text>
                      <Text style={[styles.meta, { color: textColor, opacity: 0.75 }]}>{fileSize(file.sizeBytes)}</Text>
                    </View>
                  ))}
                </>
              )}
              <View style={[styles.metaRow, withImages ? { paddingHorizontal: 8, paddingBottom: 4 } : null]}>
                <Text style={[styles.meta, { color: textColor, opacity: 0.7 }]}>
                  {outbox ? OUTBOX_LABELS[outbox.state] : messageTime(message.createdAt)}
                </Text>
                {mine && !message.retracted && !pending ? (
                  <View style={{ flexDirection: 'row' }}>
                    <CheckIcon color={read ? '#38bdf8' : textColor} size={13} />
                    {read ? (
                      <View style={{ marginLeft: -8 }}>
                        <CheckIcon color="#38bdf8" size={13} />
                      </View>
                    ) : null}
                  </View>
                ) : null}
              </View>
            </Pressable>
          </SwipeToReply>
          {reactions.length > 0 ? (
            <ReactionChips reactions={reactions} mine={mine} theme={t} onToggle={(emoji) => onReact(message, emoji)} />
          ) : null}
          {message.retracted && !hidden ? (
            <Text style={[styles.author, { color: t.mutedText }]}>
              Cofnięta{message.retractedByName ? ` przez ${message.retractedByName}` : ''}
            </Text>
          ) : null}
          {files.length > 0 && !hidden ? (
            <Text style={[styles.author, { color: t.mutedText }]}>Pliki pobierzesz w przeglądarce</Text>
          ) : null}
          {failed && outbox ? (
            <Pressable onPress={() => onFailedPress(outbox)} hitSlop={6} accessibilityRole="button">
              <Text style={[styles.seen, { color: t.danger }]}>
                {outbox.error ?? 'Nie wysłano'} · dotknij, żeby ponowić albo usunąć
              </Text>
            </Pressable>
          ) : null}
          {seen ? (
            <Pressable
              onPress={() => Alert.alert('Wyświetlili', seen.names.join('\n'))}
              accessibilityRole="button"
              accessibilityLabel={`${seen.label}. Pokaż, kto wyświetlił`}
              hitSlop={6}
            >
              <Text style={[styles.seen, { color: t.mutedText }]}>{seen.label}</Text>
            </Pressable>
          ) : null}
        </View>
      </View>
    </View>
  )
})

/** Dymek „ktoś pisze” jak w przeglądarce: trzy kropki podskakują po kolei; przy ograniczonym ruchu stoją. */
function TypingDots({ theme: t, label }: { theme: Theme; label: string }) {
  const reduceMotion = useReduceMotion()
  const [dots] = useState(() => [0, 1, 2].map(() => new Animated.Value(0)))
  useEffect(() => {
    if (reduceMotion) return
    const loops = dots.map((value, index) =>
      Animated.loop(
        Animated.sequence([
          Animated.delay(index * 160),
          Animated.timing(value, { toValue: 1, duration: 300, easing: Easing.out(Easing.quad), useNativeDriver: true }),
          Animated.timing(value, { toValue: 0, duration: 300, easing: Easing.in(Easing.quad), useNativeDriver: true }),
          Animated.delay((2 - index) * 160 + 240),
        ]),
      ),
    )
    loops.forEach((loop) => loop.start())
    return () => loops.forEach((loop) => loop.stop())
  }, [dots, reduceMotion])
  return (
    <View
      accessible
      accessibilityLabel={label}
      accessibilityLiveRegion="polite"
      style={[styles.typingBubble, { backgroundColor: t.muted }]}
    >
      {dots.map((value, index) => (
        <Animated.View
          key={index}
          style={[
            styles.typingDot,
            { backgroundColor: t.mutedText },
            {
              opacity: value.interpolate({ inputRange: [0, 1], outputRange: [0.45, 1] }),
              transform: [{ translateY: value.interpolate({ inputRange: [0, 1], outputRange: [0, -4] }) }],
            },
          ]}
        />
      ))}
    </View>
  )
}

/** Wysokość zdjęcia w dymku: jedno w proporcjach (w granicach), kilka w kwadratach. Ta sama w kolejce i po wysłaniu. */
/**
 * Zdjęcie i GIF w swoim rozmiarze i proporcjach (bez przycinania), a większe od granic dymka zmniejszone tak, żeby
 * się w nich zmieściły. Bez znanych wymiarów: 4:3 na całą szerokość granicy.
 */
function imageSize(tile: number, single: boolean, width?: number | null, height?: number | null) {
  const maxHeight = single ? 360 : tile * 1.5
  if (!width || !height) return { width: tile, height: Math.min(tile * 0.75, maxHeight) }
  const scale = Math.min(1, tile / width, maxHeight / height)
  return { width: Math.round(width * scale), height: Math.round(height * scale) }
}

/**
 * Zdjęcia wiadomości z kolejki, prosto z telefonu (jeszcze nie na serwerze), w tym samym rozmiarze co po wysłaniu,
 * żeby dymek nie zmieniał wielkości i rozmowa nie skakała.
 */
function LocalImages({ images }: { images: PickedImage[] }) {
  const { width: screen } = useWindowDimensions()
  const maxWidth = Math.min(screen * 0.68, 300)
  const single = images.length === 1
  const tile = single ? maxWidth : (maxWidth - 4) / 2
  return (
    <View style={[styles.imageList, { maxWidth }]}>
      {images.map((image) => (
        <Image
          key={image.uri}
          source={{ uri: image.uri }}
          contentFit="cover"
          style={[styles.imageBox, imageSize(tile, single, image.width, image.height)]}
        />
      ))}
    </View>
  )
}

/** Zdjęcia w dymku: jedno szerzej z zachowaniem proporcji, kilka w siatce po dwa; wygasłe jako napis. */
function MessageImages({
  images,
  theme: t,
  onOpen,
}: {
  images: ChatAttachment[]
  theme: Theme
  onOpen: (attachment: ChatAttachment) => void
}) {
  const { width: screen } = useWindowDimensions()
  // Chwila wyświetlenia dymka: zdjęcie, które wygaśnie w trakcie oglądania, pokaże się jak dotąd.
  const [now] = useState(() => Date.now())
  const maxWidth = Math.min(screen * 0.68, 300)
  const single = images.length === 1
  const tile = single ? maxWidth : (maxWidth - 4) / 2
  return (
    <View style={[styles.imageList, { maxWidth }]}>
      {images.map((image) => {
        const expired = image.expiresAt != null && new Date(image.expiresAt).getTime() < now
        const size = imageSize(tile, single, image.width, image.height)
        // Właśnie wysłane zdjęcie z pliku w telefonie: bez ponownego wczytania z serwera.
        const local = sentImageUri(image.id)
        if (expired) {
          return (
            <View
              key={image.id}
              style={[styles.imageBox, { width: tile, height: single ? 90 : tile, backgroundColor: t.card }]}
            >
              <Text style={{ color: t.mutedText, fontSize: 13 }}>Zdjęcie wygasło</Text>
            </View>
          )
        }
        return (
          <Pressable
            key={image.id}
            onPress={() => onOpen(image)}
            accessibilityRole="imagebutton"
            accessibilityLabel="Zdjęcie, otwórz na cały ekran"
            style={({ pressed }) => [styles.imageBox, { ...size, backgroundColor: t.card, opacity: pressed ? 0.8 : 1 }]}
          >
            <Image
              source={local ? { uri: local } : imageSource(chatImagePath(image.id))}
              contentFit="cover"
              cachePolicy="memory-disk"
              transition={local ? 0 : 150}
              style={size}
            />
          </Pressable>
        )
      })}
    </View>
  )
}

function Composer({
  conversationId,
  theme: t,
  bottom,
  options,
  reply,
  onReplyChange,
}: {
  conversationId: string
  theme: Theme
  bottom: number
  options: MentionOption[]
  reply: ChatReply | null
  onReplyChange: (reply: ChatReply | null) => void
}) {
  const mention = useMentions(options)
  const [images, setImages] = useState<PickedImage[]>([])
  const [picking, setPicking] = useState(false)
  const [gifOpen, setGifOpen] = useState(false)
  const [selection, setSelection] = useState<{ start: number; end: number } | undefined>(undefined)
  const lastTyping = useRef(0)
  const { me } = useAuth()
  const [uploading, setUploading] = useState(false)
  const text = mention.text
  const canSend = (!!text.trim() || images.length > 0) && !uploading && !picking

  const submit = () => {
    const body = text.trim()
    if (!canSend || !me) return
    const input = {
      conversationId,
      body,
      mentions: mention.tokens(body),
      images,
      replyTo: reply,
      author: { id: me.id, name: me.displayName, avatarUrl: me.avatar?.url ?? null },
    }
    // Pole czyści się od razu, a wiadomość trafia do kolejki: stoi w rozmowie i wyjdzie, gdy będzie sieć.
    mention.reset()
    setImages([])
    onReplyChange(null)
    setSelection(undefined)
    lastTyping.current = 0
    // Kopiowanie zdjęć do kolejki trwa chwilę; w tym czasie przycisk czeka.
    setUploading(input.images.length > 0)
    enqueueMessage(input)
      .catch(() => {
        mention.change(body)
        setImages(input.images)
        onReplyChange(input.replyTo)
        Alert.alert('Nie udało się dodać wiadomości do wysłania')
      })
      .finally(() => setUploading(false))
  }

  const attach = (source: 'library' | 'camera') => {
    const free = MAX_IMAGES - images.length
    if (free <= 0) {
      Alert.alert(`Do jednej wiadomości dołączysz najwyżej ${MAX_IMAGES} zdjęć`)
      return
    }
    setPicking(true)
    pickImages(source, free)
      .then((picked) => {
        if (picked === null) {
          Alert.alert(
            'Brak zgody',
            source === 'camera'
              ? 'Zezwól aplikacji na aparat w ustawieniach telefonu.'
              : 'Zezwól aplikacji na zdjęcia w ustawieniach telefonu.',
          )
          return
        }
        setImages((current) => [...current, ...picked].slice(0, MAX_IMAGES))
      })
      .catch(() => Alert.alert('Nie udało się dołączyć zdjęcia'))
      .finally(() => setPicking(false))
  }

  const openGifs = () => setGifOpen(true)
  const closeGifs = useCallback(() => setGifOpen(false), [])
  // GIF idzie od razu jako osobna wiadomość (jak w WhatsAppie); wpisany tekst i zdjęcia zostają w polu.
  const sendGif = useCallback(
    (gif: PickedImage) => {
      if (!me) return
      enqueueMessage({
        conversationId,
        body: '',
        mentions: [],
        images: [gif],
        replyTo: reply,
        author: { id: me.id, name: me.displayName, avatarUrl: me.avatar?.url ?? null },
      }).catch(() => Alert.alert('Nie udało się dodać GIF-a do wysłania'))
      onReplyChange(null)
    },
    [conversationId, me, reply, onReplyChange],
  )

  const chooseSource = () =>
    Alert.alert('Dołącz', undefined, [
      { text: 'Zdjęcie z galerii', onPress: () => attach('library') },
      { text: 'Zrób zdjęcie', onPress: () => attach('camera') },
      { text: 'Kontakt', onPress: () => router.push({ pathname: '/chat/contact', params: { id: conversationId } }) },
      { text: 'Anuluj', style: 'cancel' },
    ])

  return (
    <View>
      <MentionList
        options={mention.found}
        theme={t}
        onChoose={(option) => {
          const position = mention.choose(option)
          setSelection({ start: position, end: position })
        }}
      />
      <View style={{ borderTopWidth: StyleSheet.hairlineWidth, borderColor: t.border, backgroundColor: t.background }}>
        {reply ? <ReplyBar reply={reply} theme={t} onCancel={() => onReplyChange(null)} /> : null}
        {images.length > 0 ? (
          <ScrollView
            horizontal
            showsHorizontalScrollIndicator={false}
            keyboardShouldPersistTaps="always"
            contentContainerStyle={{ gap: 10, paddingHorizontal: 12, paddingTop: 10 }}
          >
            {images.map((image) => (
              <View key={image.uri}>
                <Image
                  source={{ uri: image.uri }}
                  contentFit="cover"
                  style={[styles.pending, { backgroundColor: t.muted }]}
                />
                <Pressable
                  onPress={() => setImages((current) => current.filter((item) => item.uri !== image.uri))}
                  accessibilityRole="button"
                  accessibilityLabel="Usuń zdjęcie z wiadomości"
                  hitSlop={8}
                  style={[styles.pendingRemove, { backgroundColor: t.text }]}
                >
                  <Text style={{ color: t.background, fontWeight: '700', fontSize: 14, lineHeight: 16 }}>×</Text>
                </Pressable>
              </View>
            ))}
          </ScrollView>
        ) : null}
        <View style={[styles.composer, { paddingBottom: Math.max(bottom, 8) }]}>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Dołącz zdjęcie"
            onPress={chooseSource}
            disabled={picking || uploading}
            hitSlop={6}
            style={({ pressed }) => [styles.round, { backgroundColor: t.muted, opacity: pressed ? 0.7 : 1 }]}
          >
            {picking ? (
              <ActivityIndicator color={t.text} />
            ) : (
              <Text style={{ color: t.text, fontSize: 26, lineHeight: 28 }}>+</Text>
            )}
          </Pressable>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Dołącz GIF"
            onPress={openGifs}
            disabled={picking || uploading}
            hitSlop={6}
            style={({ pressed }) => [styles.round, { backgroundColor: t.muted, opacity: pressed ? 0.7 : 1 }]}
          >
            <Text style={{ color: t.text, fontSize: 12, fontWeight: '800', letterSpacing: 0.5 }}>GIF</Text>
          </Pressable>
          <TextInput
            value={text}
            selection={selection}
            onSelectionChange={(event) => {
              setSelection(undefined)
              mention.setCaret(event.nativeEvent.selection.end)
            }}
            onChangeText={(value) => {
              mention.change(value)
              const now = Date.now()
              if (value.trim() && now - lastTyping.current > TYPING_EVERY_MS) {
                lastTyping.current = now
                sendTyping(conversationId)
              }
            }}
            placeholder={images.length > 0 ? 'Dodaj podpis' : 'Napisz wiadomość'}
            placeholderTextColor={t.mutedText}
            multiline
            maxLength={4000}
            style={[styles.input, { backgroundColor: t.card, borderColor: t.border, color: t.text }]}
          />
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Wyślij"
            onPress={submit}
            disabled={!canSend}
            style={({ pressed }) => [
              styles.round,
              { backgroundColor: t.primary, opacity: !canSend && !uploading ? 0.4 : pressed ? 0.8 : 1 },
              pressed ? { transform: [{ scale: 0.95 }] } : null,
            ]}
          >
            {uploading ? <ActivityIndicator color={t.primaryText} /> : <SendIcon color={t.primaryText} size={20} />}
          </Pressable>
        </View>
      </View>
      <GifPicker visible={gifOpen} onClose={closeGifs} onPick={sendGif} />
    </View>
  )
}

const styles = StyleSheet.create({
  headerButton: { flexDirection: 'row', alignItems: 'center', gap: 10, maxWidth: 260 },
  headerTitle: { fontSize: 16, fontWeight: '600' },
  headerSub: { fontSize: 12 },
  seen: { fontSize: 11, marginTop: 2, marginRight: 4 },
  typingBubble: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
    alignSelf: 'flex-start',
    marginLeft: 40,
    marginTop: 8,
    paddingHorizontal: 12,
    paddingVertical: 11,
    borderRadius: 18,
    borderTopLeftRadius: 6,
  },
  typingDot: { width: 7, height: 7, borderRadius: 4 },
  floatingWrap: { position: 'absolute', top: 8, left: 0, right: 0, alignItems: 'center' },
  floating: {
    fontSize: 12,
    fontWeight: '600',
    paddingHorizontal: 12,
    paddingVertical: 4,
    borderRadius: 999,
    overflow: 'hidden',
    elevation: 2,
  },
  emptyWrap: { flex: 1, justifyContent: 'flex-end', paddingBottom: 40 },
  empty: { textAlign: 'center', fontSize: 14 },
  dayWrap: { alignItems: 'center', marginVertical: 12 },
  day: {
    fontSize: 12,
    fontWeight: '600',
    paddingHorizontal: 12,
    paddingVertical: 3,
    borderRadius: 999,
    overflow: 'hidden',
  },
  line: { flexDirection: 'row', alignItems: 'flex-end', gap: 8, marginTop: 2 },
  lineMine: { flexDirection: 'row-reverse' },
  column: { maxWidth: '78%', flexShrink: 1 },
  author: { fontSize: 12, marginBottom: 2, marginHorizontal: 4, marginTop: 2 },
  bubble: { borderRadius: 18, paddingHorizontal: 12, paddingVertical: 7 },
  body: { fontSize: 15, lineHeight: 20 },
  file: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    borderRadius: 10,
    paddingHorizontal: 8,
    paddingVertical: 6,
    marginTop: 4,
  },
  fileName: { flexShrink: 1, fontSize: 14 },
  metaRow: { flexDirection: 'row', alignItems: 'center', justifyContent: 'flex-end', gap: 3, marginTop: 2 },
  meta: { fontSize: 11, fontVariant: ['tabular-nums'] },
  imageBox: { borderRadius: 14, overflow: 'hidden', alignItems: 'center', justifyContent: 'center' },
  imageList: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'flex-start', gap: 4 },
  composer: {
    flexDirection: 'row',
    alignItems: 'flex-end',
    gap: 8,
    paddingHorizontal: 10,
    paddingTop: 8,
  },
  input: {
    flex: 1,
    minHeight: 40,
    maxHeight: 140,
    borderRadius: 20,
    borderWidth: 1,
    paddingHorizontal: 14,
    paddingTop: 10,
    paddingBottom: 10,
    fontSize: 15,
  },
  round: { width: 40, height: 40, borderRadius: 20, alignItems: 'center', justifyContent: 'center' },
  pending: { width: 68, height: 68, borderRadius: 12 },
  pendingRemove: {
    position: 'absolute',
    top: -6,
    right: -6,
    width: 22,
    height: 22,
    borderRadius: 11,
    alignItems: 'center',
    justifyContent: 'center',
  },
})

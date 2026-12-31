import { router, Stack, useFocusEffect, useLocalSearchParams } from 'expo-router'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import {
  ActivityIndicator,
  Alert,
  BackHandler,
  FlatList,
  Pressable,
  StyleSheet,
  Text,
  useColorScheme,
  View,
  type ListViewToken as ViewToken,
  type NativeScrollEvent,
  type NativeSyntheticEvent,
} from 'react-native'

import { MessageRow, type MessageRowData, type RowHandlers } from '@/components/chat-bubble'
import { Composer, EditComposer } from '@/components/chat-composer'
import { isExpired, MediaViewer, type GalleryItem } from '@/components/chat-media'
import { mentionOptions } from '@/components/chat-mentions'
import { MessageMenu, replyOf, type MenuTarget } from '@/components/chat-message-actions'
import { PollVotesSheet } from '@/components/chat-poll'
import { PinnedBar, SelectionBar, ThreadMenu, TypingDots } from '@/components/chat-thread-parts'
import { ChatBackdrop } from '@/components/ChatBackdrop'
import { ConversationIcon } from '@/components/ConversationIcon'
import { ArrowDownIcon, ArrowUpIcon, BellOffIcon, MoreVerticalIcon } from '@/components/icons'
import { KeyboardScreen } from '@/components/KeyboardScreen'
import { showError, SnackHost } from '@/components/Snackbar'
import { ErrorText, Loading } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { useChatActions, useChatInfo, useChatSettings, useThread } from '@/lib/chat'
import { useMessageActions, useMuteChat } from '@/lib/chat-actions'
import { requestDraft } from '@/lib/chat-drafts'
import { shareAttachment } from '@/lib/chat-files'
import { conversationTitle, counted, dayLabel, isSameDay, lastSeen } from '@/lib/chat-format'
import { removeMessage, retryMessage, useOutbox, type OutboxEntry } from '@/lib/chat-outbox'
import { statusOf } from '@/lib/chat-receipts'
import { chatThemeColors, takeJump, useChatColors } from '@/lib/chat-themes'
import { mergeTyping, typingLabel, useLiveTyping } from '@/lib/chat-typing'
import { setVoiceQueue } from '@/lib/chat-voice'
import { setOpenChat } from '@/lib/push'
import { useTheme } from '@/lib/theme'
import { useBottomInset } from '@/lib/use-bottom-inset'
import type { ChatConversation, ChatMessage, ChatPerson } from '@/lib/types'

const RUN_GAP_MS = 5 * 60_000
/** Najwięcej porcji (po 50 wiadomości) doczytywanych przy szukaniu wiadomości. */
const MAX_JUMP_PAGES = 120
const VIEWABILITY = { itemVisiblePercentThreshold: 10 }
/** Bliżej dołu niż tyle: nowa wiadomość sama wjeżdża na ekran. */
const AT_BOTTOM = 80
const KEEP_POSITION = { minIndexForVisible: 0, autoscrollToTopThreshold: AT_BOTTOM }

const PENDING_PREFIX = 'pending:'

/** Wiadomość z kolejki jako dymek w rozmowie (pliki z telefonu pokazuje sam dymek z `OutboxEntry`). */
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

/** Wiadomość z kolejki: niewysłana (odrzucona) do ponowienia albo usunięcia, czekająca do usunięcia. */
function onOutboxPress(entry: OutboxEntry) {
  const failed = entry.state === 'failed'
  Alert.alert(
    failed ? 'Wiadomość nie została wysłana' : 'Wiadomość czeka na wysłanie',
    failed
      ? (entry.error ?? undefined)
      : `Wyjdzie sama, gdy będzie sieć.${entry.error ? `\n\nOstatnia próba: ${entry.error}` : ''}`,
    [
      { text: 'Anuluj', style: 'cancel' },
      {
        text: 'Usuń',
        style: 'destructive',
        onPress: () => {
          const removed = removeMessage(entry.clientId)
          if (removed?.body) requestDraft(removed.conversationId, removed.body)
        },
      },
      { text: failed ? 'Ponów' : 'Wyślij teraz', onPress: () => retryMessage(entry.clientId) },
    ],
  )
}

const unreadLabel = (count: number) =>
  counted(count, 'nieprzeczytana wiadomość', 'nieprzeczytane wiadomości', 'nieprzeczytanych wiadomości')

/** Pod nazwą grupy imiona członków (jak w WhatsAppie), pod rozmową dwóch osób sklep. */
function subtitle(conversation: ChatConversation, members: ChatPerson[], meId: string): string {
  if (conversation.self) return 'Wiadomości do siebie'
  if (conversation.kind === 'DIRECT') return conversation.storeName ?? ''
  if (conversation.kind === 'SYSTEM') return 'Sprawy do załatwienia'
  const names = members.filter((member) => member.id !== meId).map((member) => member.name.split(' ')[0])
  return `${counted(members.length, 'osoba', 'osoby', 'osób')} · ${[...names.slice(0, 12), 'Ty'].join(', ')}`
}

/** Odpowiedź, zmiana treści i zaznaczanie wykluczają się. */
type Mode = { kind: 'reply' | 'edit'; message: ChatMessage } | { kind: 'select'; ids: ReadonlySet<string> }

export default function ChatThreadScreen() {
  const { id } = useLocalSearchParams<{ id: string }>()
  return <ChatThread key={id} id={id} />
}

/**
 * Rozmowa w telefonie. Lista jest odwrócona (najnowsze na dole, przy polu pisania). Przesunięcie dymka w prawo zaczyna
 * odpowiedź, przytrzymanie otwiera menu z reakcjami i czynnościami, a dotknięcie nazwy informacje o rozmowie.
 */
function ChatThread({ id }: { id: string }) {
  const t = useTheme()
  const c = useChatColors()
  const dark = useColorScheme() === 'dark'
  const bottom = useBottomInset()
  const { me, store } = useAuth()
  const meId = me?.id ?? ''
  const thread = useThread(id)
  const info = useChatInfo(id, store?.id)
  const { data: settings } = useChatSettings()
  const { read, react, direct } = useChatActions()
  const actions = useMessageActions()
  const { muteAuthor } = useMuteChat()
  const liveTyping = useLiveTyping()

  // Wiadomości otwartej rozmowy nie pokazują banera powiadomienia (na innym ekranie już tak).
  useFocusEffect(
    useCallback(() => {
      setOpenChat(id)
      return () => setOpenChat(null)
    }, [id]),
  )

  const pages = thread.data?.pages
  const first = pages?.[0]
  const messages = useMemo(() => (pages ? [...pages].reverse().flatMap((page) => page.messages) : []), [pages])

  // Kolejka wysyłki: wiadomości tej rozmowy jeszcze nie na serwerze stoją na końcu, aż rozmowa dostanie zapisaną.
  const outbox = useOutbox()
  const queued = useMemo(() => {
    const known = new Set(messages.map((message) => message.clientId).filter(Boolean))
    return outbox.filter((entry) => entry.conversationId === id && !known.has(entry.clientId))
  }, [outbox, messages, id])

  // Po skończonej głosówce idzie następna z tej rozmowy.
  useEffect(() => {
    setVoiceQueue(
      messages.flatMap((message) =>
        message.retracted ? [] : message.attachments.filter((file) => file.kind === 'AUDIO'),
      ),
    )
  }, [messages])

  // ---------------------------------------------------------------- nieprzeczytane z chwili otwarcia

  // Kreska przed pierwszą nieprzeczytaną. Stan odczytu zapamiętany z pierwszej odpowiedzi po otwarciu, bo zaraz potem
  // rozmowa oznacza się jako przeczytana (dane z pamięci sprzed otwarcia są za stare).
  const [opened, setOpened] = useState<{ readAt: string | null; newestAt: string | null; unread: number } | null>(null)
  if (!opened && first && thread.isFetchedAfterMount) {
    setOpened({
      readAt: first.reads.find((entry) => entry.userId === meId)?.lastReadAt ?? null,
      newestAt: messages.at(-1)?.createdAt ?? null,
      unread: first.conversation.unread,
    })
  }
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = thread
  const unreadSince = useMemo(() => {
    const { readAt, newestAt } = opened ?? {}
    if (!readAt || !newestAt) return { id: null, count: 0 }
    const unread = messages.filter(
      (message) =>
        message.authorId !== meId && !message.system && message.createdAt > readAt && message.createdAt <= newestAt,
    )
    // Pierwsza wczytana może nie być pierwszą nieprzeczytaną: kreska dopiero, gdy wcześniejsze też są wczytane.
    const complete = unread.length > 0 && (unread[0] !== messages[0] || !hasNextPage)
    return { id: complete ? unread[0].id : null, count: Math.max(unread.length, opened?.unread ?? 0) }
  }, [opened, messages, meId, hasNextPage])
  const [unreadSeen, setUnreadSeen] = useState(false)
  const [seekingUnread, setSeekingUnread] = useState(false)

  // ---------------------------------------------------------------- przejście do wiadomości

  const list = useRef<FlatList<MessageRowData>>(null)
  const [target, setTarget] = useState<string | null>(null)
  const [highlight, setHighlight] = useState<string | null>(null)
  useFocusEffect(
    useCallback(() => {
      const messageId = takeJump(id)
      if (messageId) setTarget(messageId)
    }, [id]),
  )
  const pageCount = pages?.length ?? 0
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
      Alert.alert('Nie znaleziono tej wiadomości', 'Mogła zostać usunięta albo jest bardzo stara.')
    })
  }, [target, pages, messages, isFetchingNextPage, hasNextPage, pageCount, fetchNextPage])
  // „↑ nieprzeczytane”: doczytuje starsze, aż kreska stanie, i przewija do niej.
  useEffect(() => {
    if (!seekingUnread || isFetchingNextPage) return
    if (!unreadSince.id && hasNextPage) {
      void fetchNextPage()
      return
    }
    requestAnimationFrame(() => {
      setSeekingUnread(false)
      setUnreadSeen(true)
      if (unreadSince.id) setTarget(unreadSince.id)
    })
  }, [seekingUnread, unreadSince.id, isFetchingNextPage, hasNextPage, fetchNextPage])

  // ---------------------------------------------------------------- wiersze

  // Odwrócona lista: od najnowszej.
  const rows = useMemo<MessageRowData[]>(() => {
    if (!first) return []
    const waiting = new Map(queued.map((entry) => [`${PENDING_PREFIX}${entry.clientId}`, entry]))
    const all = [...messages, ...queued.map(queuedMessage)]
    return all
      .map((message, index): MessageRowData => {
        const previous = all[index - 1]
        const newDay = !previous || !isSameDay(previous.createdAt, message.createdAt)
        const mine = message.authorId === meId
        return {
          message,
          mine,
          newDay,
          startsRun:
            newDay ||
            !!previous.system ||
            previous.authorId !== message.authorId ||
            new Date(message.createdAt).getTime() - new Date(previous.createdAt).getTime() > RUN_GAP_MS,
          status: mine ? statusOf(first, message) : 'SENT',
          outbox: waiting.get(message.id) ?? null,
          divider: message.id === unreadSince.id ? unreadLabel(unreadSince.count) : null,
        }
      })
      .reverse()
  }, [messages, queued, first, meId, unreadSince])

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

  // ---------------------------------------------------------------- przewijanie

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
    if (top?.item) topDay.current = dayLabel((top.item as MessageRowData).message.createdAt)
    if (viewableItems.some((item) => (item.item as MessageRowData).divider)) setUnreadSeen(true)
  }, [])
  useEffect(() => () => clearTimeout(hideDay.current), [])

  // Kto czyta wyżej, nie jest ściągany na dół: przycisk liczy wiadomości, które doszły w tym czasie.
  const [far, setFar] = useState(false)
  const [leftAt, setLeftAt] = useState<string | null>(null)
  const newest = messages.at(-1)
  const newestAt = newest?.createdAt ?? ''
  const onScroll = useCallback(
    (event: NativeSyntheticEvent<NativeScrollEvent>) => {
      const offset = event.nativeEvent.contentOffset.y
      setFar(offset > 600)
      setLeftAt((current) => (offset < AT_BOTTOM ? null : (current ?? newestAt)))
      if (offset > 8 && topDay.current) {
        setFloatingDay(topDay.current)
        clearTimeout(hideDay.current)
        hideDay.current = setTimeout(() => setFloatingDay(null), 1500)
      }
    },
    [newestAt],
  )
  const unseen =
    leftAt === null ? 0 : messages.filter((message) => message.authorId !== meId && message.createdAt > leftAt).length
  const toBottom = useCallback(() => list.current?.scrollToOffset({ offset: 0, animated: true }), [])
  // Własna wiadomość zawsze pokazuje się na dole, także gdy ktoś czytał wyżej.
  const onSent = useCallback(() => {
    setFar(false)
    setLeftAt(null)
    setTimeout(() => list.current?.scrollToOffset({ offset: 0, animated: false }), 50)
  }, [])

  // ---------------------------------------------------------------- odczyt

  const markRead = read.mutate
  const markedUnread = first?.conversation.markedUnread ?? false
  const myRead = first?.reads.find((entry) => entry.userId === meId)?.lastReadAt
  const newestMine = newest?.authorId === meId
  useEffect(() => {
    if (!newestAt) return
    if (!markedUnread && (newestMine || (myRead && myRead >= newestAt))) return
    markRead(id)
  }, [id, newestAt, newestMine, myRead, markedUnread, markRead])

  // ---------------------------------------------------------------- czynności

  const [mode, setMode] = useState<Mode | null>(null)
  const selection = mode?.kind === 'select' ? mode.ids : null
  const [menu, setMenu] = useState<MenuTarget | null>(null)
  const [threadMenu, setThreadMenu] = useState(false)
  const [votesFor, setVotesFor] = useState<string | null>(null)
  const [mediaId, setMediaId] = useState<string | null>(null)
  const closeMenu = useCallback(() => setMenu(null), [])

  const reactMutate = react.mutate
  const on = useMemo<RowHandlers>(
    () => ({
      openMenu: (message) => setMenu({ message, openedAt: Date.now() }),
      reply: (message) => setMode({ kind: 'reply', message }),
      react: (message, emoji) =>
        reactMutate({ messageId: message.id, emoji }, { onError: showError('Nie udało się zareagować') }),
      jump: setTarget,
      openMedia: (attachment) => setMediaId(attachment.id),
      openVotes: (message) => setVotesFor(message.id),
      outbox: onOutboxPress,
      toggle: (messageId) =>
        setMode((current) => {
          if (current?.kind !== 'select') return current
          const ids = new Set(current.ids)
          if (!ids.delete(messageId)) ids.add(messageId)
          return { kind: 'select', ids }
        }),
    }),
    [reactMutate],
  )

  // „Wstecz” na Androidzie najpierw kończy zaznaczanie.
  const selecting = selection !== null
  useEffect(() => {
    if (!selecting) return
    const subscription = BackHandler.addEventListener('hardwareBackPress', () => {
      setMode(null)
      return true
    })
    return () => subscription.remove()
  }, [selecting])

  const [now] = useState(() => Date.now())
  const gallery = useMemo<GalleryItem[]>(
    () =>
      messages
        .filter((message) => !message.retracted)
        .flatMap((message) =>
          message.attachments
            .filter((file) => (file.kind === 'IMAGE' || file.kind === 'VIDEO') && !isExpired(file, now))
            .map((attachment) => ({
              attachment,
              authorName: message.authorId === meId ? 'Ty' : message.authorName,
              createdAt: message.createdAt,
            })),
        ),
    [messages, meId, now],
  )
  const options = useMemo(
    () => (first ? mentionOptions(first.members, first.departments, first.canMentionAll, meId) : []),
    [first, meId],
  )

  const group = first?.conversation.kind === 'STORE' || first?.conversation.kind === 'GROUP'
  const canPost = first?.conversation.canPost ?? false
  const renderItem = useCallback(
    ({ item }: { item: MessageRowData }) => (
      <MessageRow
        row={item}
        theme={t}
        colors={c}
        dark={dark}
        meId={meId}
        group={group}
        canPost={canPost}
        selected={selection ? selection.has(item.message.id) : null}
        highlighted={item.message.id === highlight}
        on={on}
      />
    ),
    [t, c, dark, meId, group, canPost, selection, highlight, on],
  )

  if (thread.isPending) return <Loading />
  if (!first) {
    return (
      <View style={{ padding: 20 }}>
        <ErrorText>{thread.error?.message ?? 'Nie udało się wczytać rozmowy.'}</ErrorText>
      </View>
    )
  }

  const conversation = first.conversation
  const typing = mergeTyping(first.typing, liveTyping.get(id) ?? [], meId)
  const title = conversationTitle(conversation)
  const peer = conversation.kind === 'DIRECT' && !conversation.self ? conversation.peer : null
  const profile = peer ? (info.data?.peer ?? null) : null
  const mutedUsers = new Set((settings?.mutedUsers ?? []).map((person) => person.id))
  // W rozmowie dwóch osób wycisza się osobę (wszędzie), w czacie sklepu i grupie samą rozmowę.
  const muted = peer ? mutedUsers.has(peer.id) : !!settings?.mutedConversations.includes(id)
  const status = profile
    ? profile.online || !profile.lastSeenAt
      ? lastSeen(profile.lastSeenAt, profile.online)
      : `ostatnio ${lastSeen(profile.lastSeenAt, false)}`
    : subtitle(conversation, first.members, meId)
  const backdrop = chatThemeColors(first.theme, dark)
  const chosen = selection ? messages.filter((message) => selection.has(message.id)) : []
  // Aktualna wersja wiadomości: menu pokazuje stan po ostatniej zmianie, a nie z chwili narysowania dymka.
  const current = (message: ChatMessage) => messages.find((item) => item.id === message.id) ?? message
  const forward = (ids: string[]) => {
    setMode(null)
    router.push({ pathname: '/chat/forward', params: { ids: ids.join(',') } })
  }
  const writeTo = (userId: string) =>
    direct.mutate(
      { userId, storeId: store?.id },
      {
        onSuccess: (openedChat) => router.push({ pathname: '/chat/[id]', params: { id: openedChat.id } }),
        onError: showError('Nie udało się otworzyć rozmowy'),
      },
    )

  return (
    <KeyboardScreen>
      <Stack.Screen
        options={{
          title,
          headerTitle: () => (
            <Pressable
              onPress={() => router.push({ pathname: '/chat/info', params: { id } })}
              accessibilityRole="button"
              accessibilityLabel={`${title}, informacje o rozmowie`}
              hitSlop={6}
              style={({ pressed }) => [styles.headerButton, { opacity: pressed ? 0.7 : 1 }]}
            >
              <ConversationIcon conversation={conversation} title={title} size={36} theme={t} />
              <View style={{ flexShrink: 1 }}>
                <View style={{ flexDirection: 'row', alignItems: 'center', gap: 5 }}>
                  <Text numberOfLines={1} style={[styles.headerTitle, { color: t.text }]}>
                    {title}
                  </Text>
                  {muted ? <BellOffIcon color={t.mutedText} size={14} /> : null}
                </View>
                {typing.length > 0 ? (
                  <Text numberOfLines={1} style={[styles.headerSub, { color: c.accent }]}>
                    {typingLabel(typing, group)}
                  </Text>
                ) : status ? (
                  <Text
                    numberOfLines={1}
                    style={[styles.headerSub, { color: profile?.online ? c.accent : t.mutedText }]}
                  >
                    {status}
                  </Text>
                ) : null}
              </View>
            </Pressable>
          ),
          headerRight: () => (
            <Pressable
              onPress={() => setThreadMenu(true)}
              accessibilityRole="button"
              accessibilityLabel="Opcje rozmowy"
              hitSlop={6}
              style={({ pressed }) => [styles.headerMenu, { opacity: pressed ? 0.6 : 1 }]}
            >
              <MoreVerticalIcon color={t.text} size={22} />
            </Pressable>
          ),
        }}
      />
      <ChatBackdrop background={backdrop.background} doodle={backdrop.doodle} />
      <PinnedBar
        pins={first.pins}
        canPin={first.canPin}
        colors={c}
        theme={t}
        onJump={setTarget}
        onUnpin={actions.unpinMessage}
      />
      <View style={{ flex: 1 }}>
        {/* Pusta rozmowa poza odwróconą listą: Android odwraca ją w obu osiach, więc napis wychodził lustrzany. */}
        {rows.length === 0 ? (
          <View style={styles.emptyWrap}>
            <Text style={[styles.empty, { backgroundColor: c.in, color: t.mutedText }]}>
              {conversation.self
                ? 'Tu zapiszesz notatki, zdjęcia i pliki tylko dla siebie.'
                : 'Nie ma jeszcze wiadomości. Napisz pierwszą.'}
            </Text>
          </View>
        ) : null}
        <FlatList
          ref={list}
          style={rows.length === 0 ? { display: 'none' } : { flex: 1 }}
          inverted
          data={rows}
          onViewableItemsChanged={onViewableItemsChanged}
          viewabilityConfig={VIEWABILITY}
          onScroll={onScroll}
          // Ostatnie zdarzenie przewijania bywa pominięte przez ograniczenie częstotliwości.
          onMomentumScrollEnd={onScroll}
          scrollEventThrottle={100}
          maintainVisibleContentPosition={KEEP_POSITION}
          onScrollToIndexFailed={({ index, averageItemLength }) => {
            // Wiersz jeszcze nienarysowany: najpierw w przybliżone miejsce, potem dokładnie.
            list.current?.scrollToOffset({ offset: index * averageItemLength, animated: false })
            setTimeout(() => list.current?.scrollToIndex({ index, viewPosition: 0.5, animated: true }), 120)
          }}
          keyExtractor={(item) => item.message.id}
          renderItem={renderItem}
          contentContainerStyle={{ paddingHorizontal: 10, paddingVertical: 10 }}
          onEndReached={() => {
            if (thread.hasNextPage && !thread.isFetchingNextPage) void thread.fetchNextPage()
          }}
          onEndReachedThreshold={0.3}
          ListFooterComponent={
            thread.isFetchingNextPage ? <ActivityIndicator color={t.mutedText} style={{ margin: 12 }} /> : undefined
          }
          // Odwrócona lista: nagłówek stoi na samym dole, pod najnowszą wiadomością.
          ListHeaderComponent={
            typing.length > 0 ? <TypingDots colors={c} label={typingLabel(typing, group)} indent={group} /> : undefined
          }
          keyboardDismissMode="interactive"
          keyboardShouldPersistTaps="handled"
        />
        {floatingDay || target || seekingUnread ? (
          <View pointerEvents="none" style={styles.floatingWrap}>
            <Text
              style={[
                styles.floating,
                target || seekingUnread
                  ? { backgroundColor: t.primary, color: t.primaryText }
                  : { backgroundColor: c.in, color: t.mutedText },
              ]}
            >
              {target || seekingUnread ? 'Szukam wiadomości…' : floatingDay}
            </Text>
          </View>
        ) : null}
        {unreadSince.count > 0 && !unreadSeen && !seekingUnread && !target ? (
          <Pressable
            onPress={() => setSeekingUnread(true)}
            accessibilityRole="button"
            accessibilityLabel={`${unreadLabel(unreadSince.count)}. Przewiń do pierwszej`}
            hitSlop={8}
            style={({ pressed }) => [
              styles.unread,
              { backgroundColor: c.in },
              pressed ? { transform: [{ scale: 0.96 }] } : null,
            ]}
          >
            <ArrowUpIcon color={c.accent} size={16} />
            <Text style={{ color: c.accent, fontSize: 13, fontWeight: '600' }}>{unreadLabel(unreadSince.count)}</Text>
          </Pressable>
        ) : null}
        {far || unseen > 0 ? (
          <Pressable
            onPress={toBottom}
            accessibilityRole="button"
            accessibilityLabel={unseen > 0 ? `Nowe wiadomości: ${unseen}. Przewiń na dół` : 'Przewiń na dół'}
            hitSlop={6}
            style={({ pressed }) => [
              styles.down,
              { backgroundColor: c.in },
              pressed ? { transform: [{ scale: 0.95 }] } : null,
            ]}
          >
            <ArrowDownIcon color={t.mutedText} size={20} />
            {unseen > 0 ? (
              <Text style={[styles.downCount, { backgroundColor: c.accent, color: c.accentText }]}>
                {unseen > 99 ? '99+' : unseen}
              </Text>
            ) : null}
          </Pressable>
        ) : null}
        <SnackHost bottom={8} />
      </View>
      {selection ? (
        <SelectionBar
          chosen={chosen}
          actions={actions}
          bottom={bottom}
          onForward={() => forward(chosen.map((message) => message.id))}
          onClose={() => setMode(null)}
        />
      ) : null}
      {mode?.kind === 'edit' ? (
        <EditComposer
          key={mode.message.id}
          message={mode.message}
          theme={t}
          colors={c}
          bottom={bottom}
          options={options}
          onDone={() => setMode(null)}
        />
      ) : null}
      {canPost ? (
        // Schowane na czas zaznaczania i zmiany treści: wpisany tekst i wybrane pliki czekają.
        <View style={mode?.kind === 'select' || mode?.kind === 'edit' ? { display: 'none' } : undefined}>
          <Composer
            conversationId={id}
            theme={t}
            colors={c}
            bottom={bottom}
            options={options}
            reply={mode?.kind === 'reply' ? replyOf(mode.message) : null}
            onReplyDone={() => setMode(null)}
            onSent={onSent}
          />
        </View>
      ) : selection ? null : (
        <Text
          style={[
            styles.readOnly,
            { backgroundColor: t.card, color: t.mutedText, paddingBottom: Math.max(bottom, 14) },
          ]}
        >
          {conversation.kind === 'SYSTEM'
            ? 'Tu pisze tylko aplikacja, gdy coś czeka na Ciebie w sklepie.'
            : 'W tej grupie piszą tylko osoby, które nią zarządzają.'}
        </Text>
      )}
      <MediaViewer items={gallery} openId={mediaId} onClose={() => setMediaId(null)} />
      <PollVotesSheet
        message={messages.find((message) => message.id === votesFor) ?? null}
        onClose={() => setVotesFor(null)}
      />
      <ThreadMenu
        visible={threadMenu}
        conversation={conversation}
        muted={muted}
        onClose={() => setThreadMenu(false)}
        onInfo={() => router.push({ pathname: '/chat/info', params: { id } })}
        onSearch={() => router.push({ pathname: '/chat/info', params: { id, view: 'search' } })}
        onSelect={() => setMode({ kind: 'select', ids: new Set() })}
        onLeft={() => router.back()}
      />
      <MessageMenu
        target={menu}
        colors={c}
        onClose={closeMenu}
        mine={menu?.message.authorId === meId}
        group={group}
        pinned={!!menu && first.pins.some((pin) => pin.messageId === menu.message.id)}
        canPin={first.canPin}
        canPost={canPost}
        muted={!!menu?.message.authorId && mutedUsers.has(menu.message.authorId)}
        actions={actions}
        onReact={on.react}
        onReply={on.reply}
        onEdit={(message) => setMode({ kind: 'edit', message: current(message) })}
        onForward={(message) => forward([message.id])}
        onShare={(message) =>
          void shareAttachment(message.attachments[0]).catch(showError('Nie udało się udostępnić pliku'))
        }
        onSelect={(message) => setMode({ kind: 'select', ids: new Set([message.id]) })}
        onInfo={(message) => router.push({ pathname: '/chat/message', params: { id, messageId: message.id } })}
        onWrite={(message) => message.authorId && writeTo(message.authorId)}
        onMuteAuthor={muteAuthor}
      />
    </KeyboardScreen>
  )
}

const styles = StyleSheet.create({
  headerButton: { flexDirection: 'row', alignItems: 'center', gap: 10, maxWidth: 250 },
  headerTitle: { fontSize: 16, fontWeight: '600', flexShrink: 1 },
  headerSub: { fontSize: 12 },
  headerMenu: { width: 40, height: 40, alignItems: 'center', justifyContent: 'center' },
  floatingWrap: { position: 'absolute', top: 8, left: 0, right: 0, alignItems: 'center' },
  floating: {
    fontSize: 12.5,
    fontWeight: '600',
    paddingHorizontal: 12,
    paddingVertical: 5,
    borderRadius: 8,
    overflow: 'hidden',
  },
  emptyWrap: { flex: 1, alignItems: 'center', justifyContent: 'center', paddingHorizontal: 32 },
  empty: {
    textAlign: 'center',
    fontSize: 14,
    lineHeight: 20,
    paddingHorizontal: 14,
    paddingVertical: 8,
    borderRadius: 10,
    overflow: 'hidden',
  },
  unread: {
    position: 'absolute',
    top: 8,
    right: 10,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 5,
    height: 34,
    paddingHorizontal: 12,
    borderRadius: 17,
    boxShadow: '0 1px 5px rgba(0, 0, 0, 0.2)',
  },
  down: {
    position: 'absolute',
    right: 10,
    bottom: 10,
    width: 42,
    height: 42,
    borderRadius: 21,
    alignItems: 'center',
    justifyContent: 'center',
    boxShadow: '0 1px 5px rgba(0, 0, 0, 0.2)',
  },
  downCount: {
    position: 'absolute',
    top: -8,
    minWidth: 20,
    textAlign: 'center',
    fontSize: 12,
    lineHeight: 20,
    fontWeight: '700',
    paddingHorizontal: 5,
    borderRadius: 10,
    overflow: 'hidden',
    fontVariant: ['tabular-nums'],
  },
  readOnly: { textAlign: 'center', fontSize: 14, lineHeight: 20, paddingHorizontal: 20, paddingTop: 14 },
})

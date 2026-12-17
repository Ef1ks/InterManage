import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  useSyncExternalStore,
  type CSSProperties,
  type ReactNode,
} from 'react'
import { useTheme } from 'next-themes'
import {
  ArrowDownIcon,
  ArrowLeftIcon,
  ArrowUpIcon,
  BellIcon,
  BellOffIcon,
  CheckCheckIcon,
  CheckIcon,
  CircleAlertIcon,
  ClockIcon,
  CopyIcon,
  EllipsisVerticalIcon,
  FileTextIcon,
  LoaderCircleIcon,
  PaperclipIcon,
  ReplyIcon,
  SendHorizonalIcon,
  Undo2Icon,
  UsersIcon,
  XIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { UserAvatar } from '@/components/UserAvatar'
import { ApiError, downloadFile } from '@/lib/api'
import type { ChatConversation, ChatMessage, ChatPerson, ChatThread as Thread } from '@/lib/types'
import { cn } from '@/lib/utils'

import {
  attachmentUrl,
  MAX_CHAT_FILE_BYTES,
  MAX_CHAT_FILES,
  sendTyping,
  useChatActions,
  useChatSettings,
  useChatProfile,
  useChatSettingsActions,
  useThread,
} from './api'
import { useCurrentStore } from '@/features/stores/current-store'
import { useCurrentUser } from '@/features/auth/api'

import { ConversationIcon } from './ConversationIcon'
import {
  enqueueMessage,
  onDraftRequest,
  removeMessage,
  requestDraft,
  retryMessage,
  useOutbox,
  type OutboxEntry,
} from './outbox'
import { composerDraft, saveComposerDraft } from './composer-drafts'
import { clearJump, MAX_JUMP_PAGES, pendingJumpOf, requestJump, subscribeJump } from './jump'
import { chatThemeStyle } from './themes'
import {
  conversationTitle,
  dayLabel,
  emojiOnly,
  fileSize,
  filesLabel,
  isSameDay,
  lastSeen,
  messageTime,
} from './format'
import { ProfileTrigger } from './profile'
import { ContactCard, ContactPickerButton } from './contacts'
import { EmojiGifPicker, ReactionPicker } from './EmojiGifPicker'
import { clipboardFiles, isChatImage, prepareChatFiles } from './image-files'
import { LocalImages, MessageImages, PendingImage } from './images'
import { MentionText, mentionOptions, useMentionPicker, type MentionOption } from './mentions'

/** Kolejne wiadomości tej samej osoby w tym czasie stoją razem, bez powtarzania imienia. */
const RUN_GAP_MS = 5 * 60_000
const TYPING_EVERY_MS = 3_000

type Props = {
  conversationId: string
  meId: string
  /** Kto teraz pisze (z wiadomości na żywo), poza tym, co podała odpowiedź. */
  typingNow: ChatPerson[]
  onBack: () => void
  onTogglePeople?: () => void
  /** Klik w nazwę albo zdjęcie rozmowy: panel informacji (jak w WhatsAppie). */
  onOpenInfo: () => void
  /** W okienku czatu w rogu: strzałka do listy zawsze widoczna, a obok przyciski okienka. */
  compact?: boolean
  headerActions?: ReactNode
}

export function ChatThread({
  conversationId,
  meId,
  typingNow,
  onBack,
  onTogglePeople,
  onOpenInfo,
  compact = false,
  headerActions,
}: Props) {
  const thread = useThread(conversationId)
  const { read } = useChatActions()
  const pages = thread.data?.pages
  const first: Thread | undefined = pages?.[0]
  const sent = useMemo(() => (pages ? [...pages].reverse().flatMap((page) => page.messages) : []), [pages])
  const newest = sent.at(-1)
  // Kolejka wysyłki: wiadomości tej rozmowy jeszcze nie na serwerze stoją na końcu, aż rozmowa dostanie zapisaną.
  const outboxEntries = useOutbox()
  const { messages, outbox } = useMemo(() => {
    const known = new Set(sent.map((message) => message.clientId).filter(Boolean))
    const queued = outboxEntries.filter(
      (entry) => entry.conversationId === conversationId && !known.has(entry.clientId),
    )
    return {
      messages: [...sent, ...queued.map(queuedMessage)],
      outbox: new Map(queued.map((entry) => [queuedId(entry), entry])),
    }
  }, [sent, outboxEntries, conversationId])
  // Odpowiedź należy do rozmowy: po przejściu do innej pasek odpowiedzi znika sam.
  const [reply, setReply] = useState<{ conversationId: string; message: ChatMessage } | null>(null)
  const replyTo = reply?.conversationId === conversationId ? reply.message : null
  const { data: settings } = useChatSettings()
  const { muteUser, muteConversation } = useChatSettingsActions()
  const { resolvedTheme } = useTheme()
  const storeId = useCurrentStore()?.id
  const directPeerId = first?.conversation.kind === 'DIRECT' ? (first.conversation.peer?.id ?? null) : null
  // Ostatnia aktywność drugiej osoby pod nazwą (profil odświeża się z resztą czatu).
  const { data: peerProfile } = useChatProfile(directPeerId, storeId)

  // Odczyt: gdy rozmowa jest na ekranie i przyszło coś nowego od kogoś innego.
  const jump = useSyncExternalStore(subscribeJump, pendingJumpOf)
  const pageCount = pages?.length ?? 0
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = thread
  useEffect(() => {
    if (!jump || (jump.conversationId !== null && jump.conversationId !== conversationId) || !pages) return
    if (messages.some((message) => message.id === jump.messageId)) {
      clearJump()
      // Po narysowaniu (doczytane starsze przesuwają widok w efekcie listy).
      requestAnimationFrame(() => requestAnimationFrame(() => flashMessage(jump.messageId)))
      return
    }
    if (isFetchingNextPage) return
    if (hasNextPage && pageCount < MAX_JUMP_PAGES) {
      void fetchNextPage()
      return
    }
    clearJump()
    toast.message('Nie znaleziono tej wiadomości', { description: 'Mogła zostać cofnięta albo jest bardzo stara.' })
  }, [jump, conversationId, pages, messages, isFetchingNextPage, hasNextPage, pageCount, fetchNextPage])
  const jumping = !!jump && (jump.conversationId === null || jump.conversationId === conversationId)

  const markRead = read.mutate
  useEffect(() => {
    if (!newest || document.visibilityState !== 'visible') return
    const myRead = first?.reads.find((entry) => entry.userId === meId)?.lastReadAt
    if (newest.authorId === meId || (myRead && myRead >= newest.createdAt)) return
    markRead(conversationId)
  }, [conversationId, newest, first?.reads, meId, markRead])

  if (thread.isPending || !first) {
    return <LoadingPanel className="h-full rounded-none" />
  }
  if (thread.isError) {
    return <p className="p-6 text-sm text-destructive">Nie udało się wczytać rozmowy.</p>
  }

  const conversation = first.conversation
  const typing = mergeTyping(first.typing, typingNow, meId)
  const othersCount = Math.max(0, first.members.filter((member) => member.id !== meId).length)
  const mutedUsers = new Set((settings?.mutedUsers ?? []).map((person) => person.id))
  const peerId = conversation.kind === 'DIRECT' ? conversation.peer?.id : undefined
  // W rozmowie dwóch osób dzwonek wycisza osobę (wszędzie), w czacie sklepu i grupie samą rozmowę.
  const muted = peerId ? mutedUsers.has(peerId) : !!settings?.mutedConversations.includes(conversationId)
  const toggleMute = () => {
    const next = !muted
    const onSuccess = () =>
      toast.success(next ? (peerId ? 'Osoba wyciszona' : 'Rozmowa wyciszona') : 'Powiadomienia włączone', {
        description: next
          ? peerId
            ? 'Jej wiadomości nie dają powiadomień ani dźwięku, także w grupach.'
            : 'Bez powiadomień i poza licznikiem. Oznaczenie albo odpowiedź na Twoją wiadomość dalej powiadamia.'
          : undefined,
      })
    const onError = (error: unknown) =>
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się zmienić wyciszenia')
    if (peerId) muteUser.mutate({ userId: peerId, muted: next }, { onSuccess, onError })
    else muteConversation.mutate({ conversationId, muted: next }, { onSuccess, onError })
  }
  const muteAuthor = (message: ChatMessage) => {
    if (!message.authorId) return
    const userId = message.authorId
    muteUser.mutate(
      { userId, muted: true },
      {
        onSuccess: () =>
          toast.success(`Wyciszono: ${message.authorName ?? 'osoba'}`, {
            description: 'Jej wiadomości nie dają powiadomień ani dźwięku.',
            action: { label: 'Cofnij', onClick: () => muteUser.mutate({ userId, muted: false }) },
          }),
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się wyciszyć osoby'),
      },
    )
  }

  return (
    <div className="flex h-full min-h-0 flex-col">
      <header className="flex items-center gap-2 border-b px-3 py-2.5">
        <Button
          variant="ghost"
          size="icon"
          className={cn(!compact && 'lg:hidden')}
          aria-label="Wróć do rozmów"
          onClick={onBack}
        >
          <ArrowLeftIcon />
        </Button>
        <button
          type="button"
          onClick={onOpenInfo}
          title={conversation.kind === 'DIRECT' ? 'Informacje o kontakcie' : 'Informacje o grupie'}
          className="-my-1 flex min-w-0 flex-1 items-center gap-2.5 rounded-lg py-1 pr-2 text-left hover:bg-muted/60"
        >
          <ConversationIcon conversation={conversation} title={conversationTitle(conversation)} />
          <span className="min-w-0 flex-1">
            <span className="block truncate text-[0.95rem] font-semibold">{conversationTitle(conversation)}</span>
            <span className="block truncate text-xs text-muted-foreground">
              {typing.length > 0 ? (
                <span className="text-emerald-700 dark:text-emerald-400">{typingLabel(typing)}</span>
              ) : peerProfile ? (
                <span className={cn(peerProfile.online && 'text-emerald-700 dark:text-emerald-400')}>
                  {peerProfile.online ? 'online' : `ostatnio ${lastSeen(peerProfile.lastSeenAt, false)}`}
                </span>
              ) : (
                subtitle(conversation, first.members.length)
              )}
            </span>
          </span>
        </button>
        <Button
          variant="ghost"
          size="icon"
          aria-pressed={muted}
          aria-label={muted ? 'Włącz powiadomienia' : peerId ? 'Wycisz osobę' : 'Wycisz rozmowę'}
          title={muted ? 'Wyciszona: kliknij, żeby włączyć powiadomienia' : peerId ? 'Wycisz osobę' : 'Wycisz rozmowę'}
          onClick={toggleMute}
        >
          {muted ? <BellOffIcon className="text-muted-foreground" /> : <BellIcon />}
        </Button>
        {onTogglePeople && (
          <Button variant="ghost" size="icon" aria-label="Osoby w rozmowie" onClick={onTogglePeople}>
            <UsersIcon />
          </Button>
        )}
        {headerActions}
      </header>
      {/* Klucze rodzeństwa muszą być różne: ten sam klucz zostawiał stare listy przy każdym przejściu. */}
      <MessageList
        key={`list:${conversationId}`}
        messages={messages}
        meId={meId}
        thread={first}
        othersCount={othersCount}
        showAuthors={conversation.kind !== 'DIRECT'}
        hasMore={thread.hasNextPage}
        loadingMore={thread.isFetchingNextPage}
        onLoadMore={() => void thread.fetchNextPage()}
        typing={typing}
        outbox={outbox}
        mutedUsers={mutedUsers}
        onReply={(message) => setReply({ conversationId, message })}
        onMuteAuthor={conversation.kind === 'DIRECT' ? undefined : muteAuthor}
        background={chatThemeStyle(first.theme, resolvedTheme === 'dark')}
        searching={jumping}
      />
      <Composer
        key={`composer:${conversationId}`}
        conversationId={conversationId}
        mentionable={mentionOptions(first.members, first.departments, first.canMentionAll, meId)}
        replyTo={replyTo}
        meId={meId}
        onCancelReply={() => setReply(null)}
        pasteScope={compact ? 'thread' : 'page'}
      />
    </div>
  )
}

const queuedId = (entry: OutboxEntry) => `pending:${entry.clientId}`

/** Wiadomość z kolejki jako dymek w rozmowie (pliki pokazuje sam dymek z `OutboxEntry`). */
function queuedMessage(entry: OutboxEntry): ChatMessage {
  return {
    id: queuedId(entry),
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
    reactions: [],
    replyTo: entry.replyTo
      ? {
          id: entry.replyTo.id,
          authorId: entry.replyTo.authorId,
          authorName: entry.replyTo.authorName,
          preview: entry.replyTo.body,
          attachmentCount: entry.replyTo.attachments.length,
          retracted: entry.replyTo.retracted,
        }
      : null,
    clientId: entry.clientId,
  }
}

function subtitle(conversation: ChatConversation, members: number): string {
  if (conversation.kind === 'DIRECT') return conversation.storeName ?? 'Rozmowa'
  if (conversation.kind === 'STORE') return `${conversation.storeName ?? 'Sklep'} · ${members} osób`
  const where = conversation.storeNumber ? `Sklep ${conversation.storeNumber}` : 'Niezależna od sklepu'
  return `${where} · ${members} osób`
}

function mergeTyping(fromServer: ChatPerson[], live: ChatPerson[], meId: string): ChatPerson[] {
  const byId = new Map<string, ChatPerson>()
  ;[...fromServer, ...live].filter((person) => person.id !== meId).forEach((person) => byId.set(person.id, person))
  return [...byId.values()]
}

function typingLabel(people: ChatPerson[]): string {
  const names = people.map((person) => person.name.split(' ')[0])
  if (names.length === 1) return `${names[0]} pisze…`
  if (names.length === 2) return `${names[0]} i ${names[1]} piszą…`
  return `${names.length} osoby piszą…`
}

// ---------------------------------------------------------------- wiadomości

type ListProps = {
  /** Tło motywu czatu (bez niego tło karty). */
  background?: CSSProperties
  /** Trwa doczytywanie starszych wiadomości, żeby przejść do szukanej. */
  searching: boolean
  messages: ChatMessage[]
  meId: string
  thread: Thread
  othersCount: number
  showAuthors: boolean
  hasMore: boolean
  loadingMore: boolean
  onLoadMore: () => void
  typing: ChatPerson[]
  /** Wiadomości z kolejki wysyłki (po id dymka). */
  outbox: Map<string, OutboxEntry>
  mutedUsers: Set<string>
  onReply: (message: ChatMessage) => void
  /** Bez niego (rozmowa dwóch osób) osobę wycisza dzwonek w nagłówku. */
  onMuteAuthor?: (message: ChatMessage) => void
}

const messageElementId = (id: string) => `chat-message-${id}`

type ScrollAnchor = { id: string; offset: number }

/** Pierwsza wiadomość widoczna w liście i odległość jej górnej krawędzi od góry listy. */
function firstVisible(element: HTMLElement) {
  const top = element.getBoundingClientRect().top
  for (const item of element.querySelectorAll<HTMLElement>('li[data-at]')) {
    const box = item.getBoundingClientRect()
    if (box.bottom > top + 8) return { item, offset: box.top - top }
  }
  return null
}

/** Stawia zapamiętaną wiadomość z powrotem w tym samym miejscu; {@code false}: nie ma jej już na liście. */
function restoreAnchor(element: HTMLElement, anchor: ScrollAnchor | null) {
  const item = anchor && document.getElementById(anchor.id)
  if (!anchor || !item || !element.contains(item)) return false
  const shift = item.getBoundingClientRect().top - element.getBoundingClientRect().top - anchor.offset
  if (Math.abs(shift) >= 1) element.scrollTop += shift
  return true
}

/** Przewija do wczytanej wiadomości i na chwilę ją podświetla. */
function flashMessage(messageId: string) {
  const element = document.getElementById(messageElementId(messageId))
  if (!element) return
  const smooth = !window.matchMedia('(prefers-reduced-motion: reduce)').matches
  element.scrollIntoView({ block: 'center', behavior: smooth ? 'smooth' : 'auto' })
  element.classList.remove('chat-message-flash')
  void element.offsetWidth
  element.classList.add('chat-message-flash')
}

function MessageList({
  messages,
  meId,
  thread,
  othersCount,
  showAuthors,
  hasMore,
  loadingMore,
  onLoadMore,
  typing,
  outbox,
  mutedUsers,
  onReply,
  onMuteAuthor,
  background,
  searching,
}: ListProps) {
  const scroller = useRef<HTMLDivElement>(null)
  // Data na górze przy przewijaniu (jak w WhatsAppie): dzień pierwszej widocznej wiadomości, znika po chwili spokoju.
  const [floatingDay, setFloatingDay] = useState<string | null>(null)
  const hideDay = useRef<number | undefined>(undefined)
  // Pierwsza widoczna wiadomość i jej odległość od góry listy: po zmianie treści nad nią (doczytane starsze, najstarsza
  // wypadła po odświeżeniu, zdjęcie bez wymiarów) widok wraca do niej, zamiast skakać o różnicę wysokości.
  const anchor = useRef<ScrollAnchor | null>(null)
  const rememberAnchor = (element: HTMLDivElement) => {
    const visible = firstVisible(element)
    anchor.current = visible ? { id: visible.item.id, offset: visible.offset } : null
    return visible?.item
  }
  const showFloatingDay = (visible: HTMLElement | undefined) => {
    if (!visible?.dataset.at) return
    setFloatingDay(dayLabel(visible.dataset.at))
    window.clearTimeout(hideDay.current)
    hideDay.current = window.setTimeout(() => setFloatingDay(null), 1500)
  }
  useEffect(() => () => window.clearTimeout(hideDay.current), [])
  const content = useRef<HTMLDivElement>(null)
  const divider = useRef<HTMLDivElement>(null)
  // Widok trzyma się dołu, dopóki ktoś sam nie przewinie w górę. Samo „daleko od dołu” tego nie zmienia: zdarzenie
  // przewinięcia potrafi przyjść, gdy treść już urosła (zdjęcia, odświeżona rozmowa), a lista jeszcze nie dojechała
  // na dół, i wtedy rozmowa przy wejściu zostawała wyżej.
  const stickToBottom = useRef(true)
  const lastScrollTop = useRef(0)

  // Nieprzeczytane z chwili otwarcia (jak w WhatsAppie): kreska przed pierwszą i przycisk skoku do niej. Stan odczytu
  // zapamiętany przy otwarciu, bo zaraz potem rozmowa oznacza się jako przeczytana.
  const [opened] = useState(() => {
    const readAt = thread.reads.find((entry) => entry.userId === meId)?.lastReadAt ?? null
    const newestAt = messages.filter((message) => !outbox.has(message.id)).at(-1)?.createdAt ?? null
    return { readAt, newestAt, unread: thread.conversation.unread }
  })
  const isUnread = (message: ChatMessage) =>
    !!opened.readAt &&
    !!opened.newestAt &&
    message.authorId !== meId &&
    !outbox.has(message.id) &&
    message.createdAt > opened.readAt &&
    message.createdAt <= opened.newestAt
  const firstUnreadIndex = messages.findIndex(isUnread)
  // Pierwsza wczytana może nie być pierwszą nieprzeczytaną: kreska dopiero, gdy wcześniejsze też są wczytane.
  const dividerIndex = firstUnreadIndex > 0 || (firstUnreadIndex === 0 && !hasMore) ? firstUnreadIndex : -1
  const unreadCount = Math.max(opened.unread, messages.filter(isUnread).length)
  // Przycisk „↑ nieprzeczytane” znika, gdy kreska raz pokaże się na ekranie (albo po kliknięciu).
  const [unreadSeen, setUnreadSeen] = useState(false)
  const [seekingUnread, setSeekingUnread] = useState(false)
  // Daleko od dołu: okrągły przycisk „na dół”.
  const [farFromBottom, setFarFromBottom] = useState(false)
  // Płynny skok do kreski nie doczytuje po drodze: dopisanie starszych przesuwa widok i przerywa przewijanie.
  const autoLoadPausedUntil = useRef(0)
  const loadMoreWhenNearTop = (element: HTMLDivElement) => {
    if (Date.now() < autoLoadPausedUntil.current) return
    if (element.scrollTop < 400 && hasMore && !loadingMore && !searching) onLoadMore()
  }

  const checkDivider = () => {
    const element = scroller.current
    const line = divider.current
    if (!element || !line || unreadSeen) return
    if (line.getBoundingClientRect().bottom > element.getBoundingClientRect().top) setUnreadSeen(true)
  }
  const previousFirst = useRef<string | undefined>(undefined)
  const previousLast = useRef<string | undefined>(undefined)
  const previousHeight = useRef(0)
  // Nowe wiadomości, które przyszły, gdy ktoś czytał wyżej: przycisk „Nowe wiadomości” na dole.
  const [unseen, setUnseen] = useState(0)

  const toBottom = (smooth = false) => {
    const element = scroller.current
    if (!element) return
    stickToBottom.current = true
    setUnseen(0)
    const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    element.scrollTo({ top: element.scrollHeight, behavior: smooth && !reduce ? 'smooth' : 'auto' })
  }

  // Nowe wiadomości: na dół, gdy ktoś był na dole albo to moja wiadomość. Starsze doczytane u góry: widok zostaje
  // w tym samym miejscu.
  useLayoutEffect(() => {
    const element = scroller.current
    if (!element) return
    const firstId = messages[0]?.id
    const last = messages.at(-1)
    const newLast = !!last && previousLast.current !== undefined && last.id !== previousLast.current
    // Pierwsza wiadomość zmienia się też bez doczytania starszych: po nowej wiadomości odświeżone strony liczą się od
    // najnowszej, więc najstarsza wypada. Kto jest na dole, zostaje na dole (przeglądarka sama przycina przewinięcie,
    // a dodatkowe przesunięcie wyrzucało widok w górę).
    if (newLast && last.authorId === meId) {
      toBottom()
    } else if (stickToBottom.current) {
      element.scrollTop = element.scrollHeight
    } else {
      // Ktoś czyta wyżej: ta sama wiadomość zostaje w tym samym miejscu ekranu.
      if (
        !restoreAnchor(element, anchor.current) &&
        previousFirst.current &&
        firstId !== previousFirst.current &&
        !newLast
      ) {
        element.scrollTop += element.scrollHeight - previousHeight.current
      }
      if (newLast) setUnseen((count) => count + 1)
    }
    lastScrollTop.current = element.scrollTop
    previousFirst.current = firstId
    previousLast.current = last?.id
    previousHeight.current = element.scrollHeight
    // toBottom czyta tylko refy i stan przez setter.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [messages, typing.length, meId])

  // Treść rośnie też bez nowej wiadomości (dopisek „Wyświetlona”, „pisze…”, cytat, pole pisania po wysłaniu
  // się zwęża): kto jest na dole, zostaje na dole.
  useEffect(() => {
    const element = scroller.current
    const inner = content.current
    if (!element || !inner || typeof ResizeObserver === 'undefined') return
    const observer = new ResizeObserver(() => {
      if (stickToBottom.current) element.scrollTop = element.scrollHeight
      else restoreAnchor(element, anchor.current)
      lastScrollTop.current = element.scrollTop
      previousHeight.current = element.scrollHeight
    })
    observer.observe(inner)
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

  // Kreska widoczna od razu po otwarciu (mało nieprzeczytanych): przycisk niepotrzebny.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => checkDivider(), [dividerIndex])

  // Skok do nieprzeczytanych: doczytuje starsze porcje, aż kreska stanie, i przewija do niej.
  useEffect(() => {
    if (!seekingUnread) return
    const element = scroller.current
    const line = divider.current
    if (element && line) {
      setSeekingUnread(false)
      setUnreadSeen(true)
      stickToBottom.current = false
      const top = element.scrollTop + line.getBoundingClientRect().top - element.getBoundingClientRect().top - 8
      const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches
      autoLoadPausedUntil.current = Date.now() + 1200
      element.scrollTo({ top, behavior: reduce ? 'auto' : 'smooth' })
      return
    }
    if (!hasMore || firstUnreadIndex < 0) {
      setSeekingUnread(false)
      return
    }
    if (!loadingMore) onLoadMore()
  }, [seekingUnread, dividerIndex, firstUnreadIndex, hasMore, loadingMore, onLoadMore])

  const readers = (message: ChatMessage) =>
    thread.reads.filter((entry) => entry.userId !== meId && entry.lastReadAt >= message.createdAt)
  const lastMine = [...messages].reverse().find((message) => message.authorId === meId && !outbox.has(message.id))
  const names = new Map(thread.members.map((member) => [member.id, member.name]))

  return (
    <div className="relative flex min-h-0 flex-1 flex-col">
      <div
        ref={scroller}
        onScroll={(event) => {
          const element = event.currentTarget
          const fromBottom = element.scrollHeight - element.scrollTop - element.clientHeight
          if (fromBottom < 80) stickToBottom.current = true
          else if (element.scrollTop < lastScrollTop.current - 1) stickToBottom.current = false
          lastScrollTop.current = element.scrollTop
          if (stickToBottom.current) setUnseen(0)
          setFarFromBottom(fromBottom > 600)
          previousHeight.current = element.scrollHeight
          showFloatingDay(rememberAnchor(element))
          checkDivider()
          // Starsze wiadomości doczytują się same przy górze (widok zostaje w miejscu, efekt wyżej).
          loadMoreWhenNearTop(element)
        }}
        style={background}
        className="min-h-0 flex-1 overflow-x-hidden overflow-y-auto px-3 py-4 [overflow-anchor:none] sm:px-5"
      >
        <div ref={content}>
          {hasMore && (
            <div className="mb-4 flex h-8 items-center justify-center" aria-live="polite">
              {loadingMore ? (
                <span className="flex items-center gap-2 rounded-full bg-card/90 px-3 py-1 text-xs text-muted-foreground shadow-xs">
                  <LoaderCircleIcon className="size-3.5 animate-spin motion-reduce:animate-none" />
                  Wczytuję starsze…
                </span>
              ) : (
                <Button variant="ghost" size="sm" onClick={onLoadMore}>
                  Starsze wiadomości
                </Button>
              )}
            </div>
          )}
          {messages.length === 0 && (
            <p className="mt-16 text-center text-sm text-muted-foreground">
              Nie ma jeszcze wiadomości. Napisz pierwszą.
            </p>
          )}
          <ol className="space-y-0.5">
            {messages.map((message, index) => {
              const previous = messages[index - 1]
              const newDay = !previous || !isSameDay(previous.createdAt, message.createdAt)
              const startsRun =
                newDay ||
                previous.authorId !== message.authorId ||
                new Date(message.createdAt).getTime() - new Date(previous.createdAt).getTime() > RUN_GAP_MS
              const mine = message.authorId === meId
              const seenBy = mine ? readers(message) : []
              return (
                <li
                  key={message.id}
                  id={messageElementId(message.id)}
                  data-at={message.createdAt}
                  className="rounded-xl"
                >
                  {index === dividerIndex && (
                    <div ref={divider} className="my-4 flex items-center gap-3" role="separator">
                      <span className="h-px flex-1 bg-sky-400 dark:bg-sky-600" />
                      <span className="rounded-full bg-sky-200 px-3 py-0.5 text-xs font-semibold text-sky-950 dark:bg-sky-900 dark:text-sky-50">
                        {unreadLabel(unreadCount)}
                      </span>
                      <span className="h-px flex-1 bg-sky-400 dark:bg-sky-600" />
                    </div>
                  )}
                  {newDay && (
                    <div className="my-4 flex justify-center">
                      <span className="rounded-full bg-muted px-3 py-0.5 text-xs font-medium text-muted-foreground first-letter:uppercase">
                        {dayLabel(message.createdAt)}
                      </span>
                    </div>
                  )}
                  <Bubble
                    message={message}
                    mine={mine}
                    startsRun={startsRun}
                    showAuthor={showAuthors && !mine && startsRun}
                    read={mine && othersCount > 0 && seenBy.length >= othersCount}
                    meId={meId}
                    outbox={outbox.get(message.id)}
                    onReply={onReply}
                    onMuteAuthor={
                      onMuteAuthor && !mine && message.authorId && !mutedUsers.has(message.authorId)
                        ? onMuteAuthor
                        : undefined
                    }
                  />
                  {message.id === lastMine?.id && othersCount > 0 && (
                    <SeenLine seenBy={seenBy.map((entry) => names.get(entry.userId) ?? '')} total={othersCount} />
                  )}
                </li>
              )
            })}
          </ol>
          {typing.length > 0 && <TypingDots />}
        </div>
      </div>
      {floatingDay && (
        <span
          aria-hidden
          className="pointer-events-none absolute top-2 left-1/2 z-10 -translate-x-1/2 rounded-full bg-card/95 px-3 py-0.5 text-xs font-medium text-muted-foreground shadow-sm ring-1 ring-border first-letter:uppercase animate-in fade-in-0 duration-150 motion-reduce:animate-none"
        >
          {floatingDay}
        </span>
      )}
      {searching && (
        <span className="absolute top-2 left-1/2 z-10 -translate-x-1/2 rounded-full bg-primary px-3 py-1 text-xs font-medium text-primary-foreground shadow-md">
          Szukam wiadomości…
        </span>
      )}
      {unreadCount > 0 && !unreadSeen && !searching && (
        <Button
          size="sm"
          variant="secondary"
          className="absolute top-2 right-3 z-10 rounded-full shadow-md ring-1 ring-border animate-in fade-in-0 slide-in-from-top-2 duration-200 motion-reduce:animate-none"
          loading={seekingUnread}
          onClick={() => setSeekingUnread(true)}
          title="Przewiń do pierwszej nieprzeczytanej"
        >
          {!seekingUnread && <ArrowUpIcon data-icon="inline-start" />}
          {unreadLabel(unreadCount)}
        </Button>
      )}
      {unseen === 0 && farFromBottom && (
        <Button
          size="icon"
          variant="secondary"
          aria-label="Przewiń na dół"
          title="Przewiń do najnowszych"
          className="absolute right-3 bottom-3 z-10 rounded-full shadow-md ring-1 ring-border animate-in fade-in-0 zoom-in-95 duration-150 motion-reduce:animate-none"
          onClick={() => toBottom(true)}
        >
          <ArrowDownIcon />
        </Button>
      )}
      {unseen > 0 && (
        <Button
          size="sm"
          className="absolute bottom-3 left-1/2 -translate-x-1/2 rounded-full shadow-md animate-in fade-in-0 slide-in-from-bottom-2 duration-200 motion-reduce:animate-none"
          onClick={() => toBottom(true)}
        >
          <ArrowDownIcon data-icon="inline-start" />
          {unseen === 1 ? 'Nowa wiadomość' : `Nowe wiadomości: ${unseen}`}
        </Button>
      )}
    </div>
  )
}

function Bubble({
  message,
  mine,
  startsRun,
  showAuthor,
  read,
  meId,
  outbox,
  onReply,
  onMuteAuthor,
}: {
  message: ChatMessage
  mine: boolean
  startsRun: boolean
  showAuthor: boolean
  read: boolean
  meId: string
  /** Wiadomość jeszcze w kolejce wysyłki: stan zamiast godziny i ptaszków, bez menu. */
  outbox?: OutboxEntry
  onReply: (message: ChatMessage) => void
  onMuteAuthor?: (message: ChatMessage) => void
}) {
  const { retract, restore, react } = useChatActions()
  const hidden = message.retracted && message.body === null
  const images = message.attachments.filter((file) => file.kind === 'IMAGE')
  const documents = message.attachments.filter((file) => file.kind !== 'IMAGE')
  // Wiadomość w kolejce: zdjęcia z plików w przeglądarce w tym samym miejscu i rozmiarze co po wysłaniu.
  const queuedImages = useMemo(() => outbox?.files.filter(isChatImage) ?? [], [outbox?.files])
  const queuedDocuments = useMemo(() => outbox?.files.filter((file) => !isChatImage(file)) ?? [], [outbox?.files])
  const failed = outbox?.state === 'failed'
  const canReply = !message.retracted && !outbox
  const canCopy = !message.retracted && !!message.body
  const canReact = !message.retracted && !outbox
  const toggleReaction = (emoji: string) =>
    react.mutate(
      { messageId: message.id, emoji },
      { onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zareagować') },
    )
  const reactions = message.retracted ? [] : (message.reactions ?? [])
  // Same emotki (bez plików, cytatu i oznaczeń) stoją duże, bez tła dymka.
  const bigEmoji =
    !message.retracted &&
    !message.replyTo &&
    message.attachments.length === 0 &&
    message.mentions.length === 0 &&
    !message.contact &&
    !outbox?.files.length &&
    emojiOnly(message.body)

  const onRetract = () =>
    retract.mutate(message.id, {
      onSuccess: () =>
        toast.success('Wiadomość cofnięta dla wszystkich', {
          action: { label: 'Przywróć', onClick: () => restore.mutate(message.id) },
        }),
      onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się cofnąć wiadomości'),
    })

  return (
    <div className={cn('group flex items-end gap-2', mine && 'flex-row-reverse', startsRun && 'mt-3')}>
      {!mine && (
        <div className="w-8 shrink-0">
          {startsRun && (
            <ProfileTrigger
              userId={message.authorId}
              className="rounded-full focus-visible:outline-2 focus-visible:outline-ring"
            >
              <UserAvatar name={message.authorName ?? '?'} url={message.authorAvatarUrl} className="size-8 text-xs" />
            </ProfileTrigger>
          )}
        </div>
      )}
      <div className={cn('flex max-w-[min(36rem,78%)] min-w-0 flex-col', mine ? 'items-end' : 'items-start')}>
        {showAuthor && (
          <ProfileTrigger
            userId={message.authorId}
            className="mb-0.5 px-1 text-xs font-medium text-muted-foreground hover:text-foreground hover:underline"
          >
            {message.authorName}
          </ProfileTrigger>
        )}
        <div
          className={cn(
            'chat-bubble max-w-full rounded-2xl px-3 py-1.5 text-[0.9rem] leading-snug wrap-anywhere whitespace-pre-wrap',
            mine ? 'bg-primary text-primary-foreground' : 'bg-muted text-foreground',
            // Wiadomość, która mnie oznacza, odróżnia się od reszty jak w Slacku.
            message.mentionsMe &&
              !mine &&
              'bg-amber-200 text-amber-950 ring-2 ring-amber-400 dark:bg-amber-900/70 dark:text-amber-50',
            mine && startsRun && 'rounded-tr-md',
            !mine && startsRun && 'rounded-tl-md',
            hidden && 'border border-dashed bg-transparent text-muted-foreground italic',
            message.retracted && !hidden && 'bg-muted/60 text-muted-foreground line-through decoration-1',
            outbox && !failed && 'opacity-75',
            failed && 'ring-2 ring-red-500 dark:ring-red-400',
            bigEmoji && 'bg-transparent px-1 py-0 text-[2.5rem] leading-tight ring-0',
          )}
        >
          {hidden ? (
            'Wiadomość cofnięta'
          ) : (
            <>
              {message.replyTo && <ReplyQuote reply={message.replyTo} mine={mine} meId={meId} />}
              {(images.length > 0 || queuedImages.length > 0) && (
                <span
                  className={cn(
                    '-mx-1.5 mt-0.5 block',
                    (message.body || documents.length > 0 || queuedDocuments.length > 0) && 'mb-1.5',
                  )}
                >
                  {images.length > 0 ? (
                    <MessageImages images={images} mine={mine} />
                  ) : (
                    <LocalImages files={queuedImages} />
                  )}
                </span>
              )}
              {message.body && (
                <span>
                  <MentionText body={message.body} mentions={message.mentions} mine={mine} />
                </span>
              )}
              {message.contact && (
                <span className={cn('block', message.body && 'mt-1.5')}>
                  <ContactCard person={message.contact} mine={mine && !message.retracted} meId={meId} />
                </span>
              )}
              {queuedDocuments.length > 0 && (
                <span className={cn('-mx-1.5 block', message.body && 'mt-1.5')}>
                  <QueuedFiles files={queuedDocuments} mine={mine} />
                </span>
              )}
              {documents.length > 0 && (
                <span className={cn('flex flex-col gap-1', message.body && 'mt-1.5')}>
                  {documents.map((file) => (
                    <button
                      key={file.id}
                      type="button"
                      onClick={() =>
                        void downloadFile(attachmentUrl(file.id), file.fileName).catch(() =>
                          toast.error('Nie udało się pobrać pliku'),
                        )
                      }
                      className={cn(
                        'flex items-center gap-2 rounded-lg px-2 py-1.5 text-left text-sm no-underline not-italic',
                        mine
                          ? 'bg-primary-foreground/15 hover:bg-primary-foreground/25'
                          : 'bg-background/70 hover:bg-background',
                      )}
                    >
                      <FileTextIcon className="size-4 shrink-0" />
                      <span className="min-w-0 flex-1 truncate">{file.fileName}</span>
                      <span className="shrink-0 text-xs opacity-75 tabular-nums">{fileSize(file.sizeBytes)}</span>
                    </button>
                  ))}
                </span>
              )}
            </>
          )}
          {/* Duże emotki nie mają dymka: godzina idzie pod nie, w osobnym wierszu na własnym tle, bo kolor tekstu
              dymka (jasny przy moich) znikał na tle czatu, a opływanie odsuwało emotkę o szerokość godziny. */}
          <span
            className={cn(
              'inline-flex items-center gap-0.5 text-[0.68rem] leading-tight tabular-nums no-underline not-italic',
              bigEmoji
                ? cn(
                    'mt-0.5 flex w-fit rounded-full bg-background/85 px-1.5 py-0.5 text-muted-foreground shadow-xs',
                    mine && 'ml-auto',
                  )
                : cn(
                    'float-right mt-1 ml-2 translate-y-0.5',
                    mine && !message.retracted ? 'text-primary-foreground/75' : 'text-muted-foreground',
                  ),
            )}
          >
            {outbox ? <OutboxStatus state={outbox.state} /> : messageTime(message.createdAt)}
            {mine &&
              !message.retracted &&
              !outbox &&
              (read ? (
                <CheckCheckIcon
                  aria-label="Wyświetlona"
                  className={cn(
                    'size-3.5',
                    bigEmoji ? 'text-sky-600 dark:text-sky-400' : 'text-sky-300 dark:text-sky-600',
                  )}
                />
              ) : (
                <CheckIcon aria-label="Wysłana" className="size-3.5" />
              ))}
          </span>
        </div>
        {reactions.length > 0 && (
          // Reakcje pod dymkiem, lekko na nim (jak w Messengerze); klik dodaje albo zdejmuje moją.
          <div className={cn('relative z-10 -mt-1.5 flex flex-wrap gap-1 px-1', mine && 'justify-end')}>
            {reactions.map((reaction) => (
              <button
                key={reaction.emoji}
                type="button"
                aria-pressed={reaction.mine}
                disabled={!canReact || react.isPending}
                onClick={() => toggleReaction(reaction.emoji)}
                title={`${reaction.names.join(', ')}${reaction.mine ? ' (klik zdejmuje Twoją reakcję)' : ''}`}
                className={cn(
                  'flex h-6 items-center gap-1 rounded-full border bg-background px-1.5 text-sm leading-none shadow-xs transition-[background-color,scale] duration-100 hover:bg-muted active:scale-95 disabled:pointer-events-none motion-reduce:transition-none',
                  reaction.mine && 'border-sky-400 bg-sky-100 hover:bg-sky-200 dark:border-sky-700 dark:bg-sky-950/70',
                )}
              >
                <span aria-hidden>{reaction.emoji}</span>
                {reaction.count > 1 && (
                  <span className="text-xs font-medium text-muted-foreground tabular-nums">{reaction.count}</span>
                )}
                <span className="sr-only">
                  {reaction.emoji}: {reaction.names.join(', ')}
                </span>
              </button>
            ))}
          </div>
        )}
        {failed && outbox && <FailedActions entry={outbox} />}
        {message.retracted && !hidden && (
          <span className="mt-0.5 px-1 text-[0.7rem] text-muted-foreground">
            Cofnięta{message.retractedByName ? ` przez ${message.retractedByName}` : ''} · inni widzą „Wiadomość
            cofnięta”
          </span>
        )}
      </div>
      {(canReply || canCopy || canReact || onMuteAuthor || message.canRetract || message.canRestore) && (
        // Widać je po najechaniu (na dotyku zawsze), a otwarte menu trzyma przycisk widoczny.
        <div
          className={cn(
            'flex shrink-0 items-center self-center opacity-0 transition-opacity duration-150 group-hover:opacity-100 focus-within:opacity-100 has-data-popup-open:opacity-100 [@media(hover:none)]:opacity-100',
            mine && 'flex-row-reverse',
          )}
        >
          {canReact && (
            <ReactionPicker
              align={mine ? 'end' : 'start'}
              mine={reactions.filter((reaction) => reaction.mine).map((reaction) => reaction.emoji)}
              onEmoji={toggleReaction}
            />
          )}
          <DropdownMenu>
            <DropdownMenuTrigger
              render={<Button variant="ghost" size="icon-sm" aria-label="Opcje wiadomości" title="Opcje wiadomości" />}
            >
              <EllipsisVerticalIcon />
            </DropdownMenuTrigger>
            <DropdownMenuContent align={mine ? 'end' : 'start'} className="w-56">
              {canReply && (
                <DropdownMenuItem onClick={() => onReply(message)}>
                  <ReplyIcon />
                  Odpowiedz
                </DropdownMenuItem>
              )}
              {canCopy && (
                <DropdownMenuItem
                  onClick={() =>
                    void navigator.clipboard
                      .writeText(message.body ?? '')
                      .then(() => toast.success('Skopiowano treść wiadomości'))
                      .catch(() => toast.error('Nie udało się skopiować'))
                  }
                >
                  <CopyIcon />
                  Kopiuj tekst
                </DropdownMenuItem>
              )}
              {onMuteAuthor && (
                <DropdownMenuItem onClick={() => onMuteAuthor(message)}>
                  <BellOffIcon />
                  Wycisz: {message.authorName ?? 'osoba'}
                </DropdownMenuItem>
              )}
              {message.canRestore && (
                <DropdownMenuItem onClick={() => restore.mutate(message.id)}>
                  <Undo2Icon className="-scale-x-100" />
                  Przywróć wiadomość
                </DropdownMenuItem>
              )}
              {message.canRetract && (
                <>
                  {(canReply || canCopy || onMuteAuthor) && <DropdownMenuSeparator />}
                  <DropdownMenuItem variant="destructive" onClick={onRetract}>
                    <Undo2Icon />
                    Cofnij dla wszystkich
                  </DropdownMenuItem>
                </>
              )}
            </DropdownMenuContent>
          </DropdownMenu>
        </div>
      )}
    </div>
  )
}

const OUTBOX_LABELS: Record<OutboxEntry['state'], string> = {
  sending: 'wysyłanie…',
  waiting: 'czeka na sieć',
  failed: 'nie wysłano',
}

function OutboxStatus({ state }: { state: OutboxEntry['state'] }) {
  return (
    <span className="inline-flex items-center gap-1" title={OUTBOX_LABELS[state]}>
      {state === 'failed' ? <CircleAlertIcon className="size-3.5" /> : <ClockIcon className="size-3.5" />}
      {OUTBOX_LABELS[state]}
    </span>
  )
}

/** Odrzucona przez serwer: powód i „Ponów” albo „Usuń” (tekst wraca wtedy do pola wiadomości). */
function FailedActions({ entry }: { entry: OutboxEntry }) {
  return (
    <span className="mt-0.5 flex flex-wrap items-center justify-end gap-x-2 px-1 text-[0.7rem] text-red-700 dark:text-red-300">
      <span>{entry.error ?? 'Nie udało się wysłać.'}</span>
      <button type="button" className="font-semibold underline" onClick={() => retryMessage(entry.clientId)}>
        Ponów
      </button>
      <button
        type="button"
        className="font-semibold underline"
        onClick={() => {
          const removed = removeMessage(entry.clientId)
          if (removed?.body) requestDraft(removed.conversationId, removed.body)
        }}
      >
        Usuń
      </button>
    </span>
  )
}

/** Pliki wiadomości z kolejki, prosto z przeglądarki (zdjęcia jako miniatury). */
function QueuedFiles({ files, mine }: { files: File[]; mine: boolean }) {
  return (
    <span className="flex flex-wrap gap-1">
      {files.map((file, index) => (
        <span
          key={index}
          className={cn(
            'flex max-w-60 items-center gap-1.5 rounded-lg px-2 py-1 text-xs',
            mine ? 'bg-primary-foreground/15' : 'bg-background/70',
          )}
        >
          <FileTextIcon className="size-3.5 shrink-0" />
          <span className="min-w-0 truncate">{file.name}</span>
        </span>
      ))}
    </span>
  )
}

function replyText(reply: { preview: string | null; attachmentCount: number; retracted: boolean }): string {
  if (reply.retracted) return 'Wiadomość cofnięta'
  return reply.preview || filesLabel(reply.attachmentCount)
}

/** Cytat wiadomości, na którą ktoś odpowiada; klik przewija do niej. */
function ReplyQuote({
  reply,
  mine,
  meId,
}: {
  reply: NonNullable<ChatMessage['replyTo']>
  mine: boolean
  meId: string
}) {
  return (
    <button
      type="button"
      onClick={() => requestJump(null, reply.id)}
      className={cn(
        'mb-1 flex w-full flex-col rounded-lg border-l-4 px-2 py-1 text-left text-xs no-underline not-italic',
        mine
          ? 'border-primary-foreground/60 bg-primary-foreground/15 hover:bg-primary-foreground/25'
          : 'border-primary bg-background/70 hover:bg-background',
      )}
    >
      <span className="font-semibold">{reply.authorId === meId ? 'Ty' : (reply.authorName ?? 'Ktoś')}</span>
      <span className={cn('line-clamp-2 opacity-85', reply.retracted && 'italic')}>{replyText(reply)}</span>
    </button>
  )
}

function unreadLabel(count: number): string {
  if (count === 1) return '1 nieprzeczytana wiadomość'
  const tens = count % 100
  const few = count % 10 >= 2 && count % 10 <= 4 && (tens < 12 || tens > 14)
  return `${count} ${few ? 'nieprzeczytane wiadomości' : 'nieprzeczytanych wiadomości'}`
}

function SeenLine({ seenBy, total }: { seenBy: string[]; total: number }) {
  if (seenBy.length === 0) return null
  const text =
    total === 1
      ? 'Wyświetlona'
      : seenBy.length >= total
        ? 'Wyświetlili wszyscy'
        : `Wyświetlili: ${seenBy.length} z ${total}`
  return (
    <p className="mt-0.5 pr-1 text-right text-[0.7rem] text-muted-foreground" title={seenBy.join(', ')}>
      {text}
    </p>
  )
}

function TypingDots() {
  return (
    <div
      className="mt-3 ml-10 inline-flex items-center gap-1 rounded-2xl rounded-tl-md bg-muted px-3 py-2.5"
      aria-label="Ktoś pisze"
    >
      {[0, 1, 2].map((dot) => (
        <span
          key={dot}
          className="chat-typing-dot size-1.5 rounded-full bg-muted-foreground"
          style={{ animationDelay: `${dot * 160}ms` }}
        />
      ))}
    </div>
  )
}

// ---------------------------------------------------------------- pisanie

const COMPOSER_MAX_HEIGHT = 160
const FIELD_SIZING = typeof CSS !== 'undefined' && CSS.supports('field-sizing', 'content')

function Composer({
  conversationId,
  mentionable,
  replyTo,
  meId,
  onCancelReply,
  pasteScope,
}: {
  conversationId: string
  mentionable: MentionOption[]
  replyTo: ChatMessage | null
  meId: string
  onCancelReply: () => void
  /** Skąd Ctrl+V ze zdjęciem trafia do wiadomości: cała strona (strona czatu) albo tylko okienko czatu w rogu. */
  pasteScope: 'page' | 'thread'
}) {
  // Pole startuje ze szkicu tej rozmowy: zwinięcie okienka albo przejście do innej rozmowy nic nie gubi.
  const [text, setText] = useState(() => composerDraft(conversationId).text)
  const [files, setFiles] = useState<File[]>(() => composerDraft(conversationId).files)
  const [preparing, setPreparing] = useState(false)
  const [dragging, setDragging] = useState(false)
  // Pliki z chwili kliknięcia: zdjęcia przygotowują się asynchronicznie, a w tym czasie lista może się zmienić.
  const filesRef = useRef(files)
  const input = useRef<HTMLTextAreaElement>(null)
  const row = useRef<HTMLDivElement>(null)
  const filePicker = useRef<HTMLInputElement>(null)
  const lastTyping = useRef(0)
  const me = useCurrentUser()
  const mentions = useMentionPicker(input, text, setText, mentionable)

  // „Usuń” przy niewysłanej wiadomości oddaje jej tekst do pola (gdy pole jest puste).
  useEffect(
    () =>
      onDraftRequest((target, body) => {
        if (target !== conversationId) return
        setText((current) => (current.trim() ? current : body))
        input.current?.focus()
      }),
    [conversationId],
  )

  // „Odpowiedz” przenosi kursor do pola, żeby od razu pisać.
  useEffect(() => {
    if (replyTo) input.current?.focus()
  }, [replyTo])

  // Pole rośnie z treścią do kilku linii; pasek przewijania dopiero ponad nimi (inaczej stoją strzałki przy jednej linii).
  // Przeglądarka z `field-sizing: content` robi to sama w CSS. Liczenie w JS (wysokość `auto` i odczyt scrollHeight)
  // wymusza przy każdym znaku dwa pełne przeliczenia układu strony z całą rozmową, a to przy szybkim pisaniu
  // i trzymanym Backspace dawało lagi, więc zostaje tylko dla przeglądarek bez tej właściwości.
  useLayoutEffect(() => {
    const element = input.current
    if (!element || FIELD_SIZING) return
    element.style.height = 'auto'
    element.style.height = `${Math.min(element.scrollHeight, COMPOSER_MAX_HEIGHT)}px`
    element.style.overflowY = element.scrollHeight > COMPOSER_MAX_HEIGHT ? 'auto' : 'hidden'
  }, [text])

  useLayoutEffect(() => {
    filesRef.current = files
  }, [files])

  useEffect(() => saveComposerDraft(conversationId, { text, files }), [conversationId, text, files])

  // Zdjęcia zmniejszają się przed dołączeniem, więc limit 10 MB liczy się już z mniejszych plików.
  const addFiles = useCallback(async (list: FileList | File[]) => {
    const incoming = Array.from(list)
    if (incoming.length === 0) return
    if (filesRef.current.length + incoming.length > MAX_CHAT_FILES) {
      toast.error(`Do jednej wiadomości dołączysz najwyżej ${MAX_CHAT_FILES} plików`)
      return
    }
    setPreparing(true)
    let prepared: File[]
    try {
      prepared = await prepareChatFiles(incoming)
    } finally {
      setPreparing(false)
    }
    const next = [...filesRef.current, ...prepared]
    if (next.reduce((sum, file) => sum + file.size, 0) > MAX_CHAT_FILE_BYTES) {
      toast.error('Pliki jednej wiadomości mogą mieć razem najwyżej 10 MB', {
        description: 'Większe wyślij w kilku wiadomościach.',
      })
      return
    }
    filesRef.current = next
    setFiles(next)
  }, [])

  // Ctrl+V ze zrzutem albo skopiowanym zdjęciem działa też poza polem wiadomości (np. po kliknięciu w rozmowę).
  useEffect(() => {
    const onPaste = (event: ClipboardEvent) => {
      const target = event.target instanceof Element ? event.target : null
      if (target?.closest('input, textarea, select, [contenteditable="true"], [role="dialog"]')) return
      // W okienku w rogu zdjęcie wklejone gdzie indziej na stronie należy do tamtej strony, nie do czatu.
      if (pasteScope === 'thread' && !target?.closest('[data-chat-dock]')) return
      const pasted = event.clipboardData ? clipboardFiles(event.clipboardData) : []
      if (pasted.length === 0) return
      event.preventDefault()
      void addFiles(pasted)
      input.current?.focus()
    }
    document.addEventListener('paste', onPaste)
    return () => document.removeEventListener('paste', onPaste)
  }, [addFiles, pasteScope])

  // Emotka staje w miejscu kursora (albo zamiast zaznaczenia), a kursor za nią.
  const insertEmoji = (emoji: string) => {
    const element = input.current
    const start = element?.selectionStart ?? text.length
    const end = element?.selectionEnd ?? text.length
    const next = text.slice(0, start) + emoji + text.slice(end)
    setText(next)
    requestAnimationFrame(() => {
      if (!element) return
      const caret = start + emoji.length
      element.setSelectionRange(caret, caret)
    })
  }

  // GIF idzie od razu jako osobna wiadomość (jak w WhatsAppie); wpisany tekst i dołączone pliki zostają w polu.
  const sendGif = (file: File) => {
    enqueueMessage({
      conversationId,
      body: '',
      files: [file],
      mentions: [],
      replyTo,
      author: { id: me.id, name: me.displayName, avatarUrl: me.avatar?.url ?? null },
    })
    onCancelReply()
  }

  // Wiadomość trafia do kolejki: od razu stoi w rozmowie, a wyjdzie, gdy będzie sieć (features/chat/outbox).
  const submit = () => {
    const body = text.trim()
    if ((!body && files.length === 0) || preparing) return
    enqueueMessage({
      conversationId,
      body,
      files,
      mentions: mentions.tokens(body),
      replyTo,
      author: { id: me.id, name: me.displayName, avatarUrl: me.avatar?.url ?? null },
    })
    setText('')
    setFiles([])
    onCancelReply()
    mentions.reset()
    lastTyping.current = 0
  }

  return (
    <div
      className={cn('border-t p-2 sm:p-3', dragging && 'bg-primary/5')}
      onDragOver={(event) => {
        if (!event.dataTransfer.types.includes('Files')) return
        event.preventDefault()
        setDragging(true)
      }}
      onDragLeave={() => setDragging(false)}
      onDrop={(event) => {
        if (event.dataTransfer.files.length === 0) return
        event.preventDefault()
        setDragging(false)
        void addFiles(event.dataTransfer.files)
      }}
    >
      {replyTo && (
        <div className="mb-2 flex items-center gap-2 rounded-lg border-l-4 border-primary bg-muted py-1.5 pr-1 pl-3 text-xs">
          <ReplyIcon className="size-4 shrink-0 text-muted-foreground" />
          <span className="min-w-0 flex-1">
            <span className="block font-semibold">
              Odpowiedź do: {replyTo.authorId === meId ? 'siebie' : (replyTo.authorName ?? 'Ktoś')}
            </span>
            <span className="block truncate text-muted-foreground">
              {replyText({
                preview: replyTo.body,
                attachmentCount: replyTo.attachments.length,
                retracted: replyTo.retracted,
              })}
            </span>
          </span>
          <button
            type="button"
            aria-label="Nie odpowiadaj"
            title="Nie odpowiadaj (Esc)"
            className="rounded p-1 hover:bg-background"
            onClick={onCancelReply}
          >
            <XIcon className="size-4" />
          </button>
        </div>
      )}
      {(files.length > 0 || preparing) && (
        <ul className="mb-2 flex flex-wrap items-center gap-1.5">
          {files.map((file, index) =>
            isChatImage(file) ? (
              <PendingImage
                key={`${file.name}-${index}`}
                file={file}
                onRemove={() => setFiles(files.filter((_, i) => i !== index))}
              />
            ) : (
              <li
                key={`${file.name}-${index}`}
                className="flex max-w-60 items-center gap-1.5 rounded-lg bg-muted py-1 pr-1 pl-2 text-xs"
              >
                <FileTextIcon className="size-3.5 shrink-0" />
                <span className="min-w-0 truncate">{file.name}</span>
                <span className="shrink-0 text-muted-foreground tabular-nums">{fileSize(file.size)}</span>
                <button
                  type="button"
                  aria-label={`Usuń ${file.name}`}
                  className="rounded p-0.5 hover:bg-background"
                  onClick={() => setFiles(files.filter((_, i) => i !== index))}
                >
                  <XIcon className="size-3.5" />
                </button>
              </li>
            ),
          )}
          {preparing && (
            <li className="loading-shimmer size-16 rounded-lg bg-muted" aria-label="Przygotowuję zdjęcie" />
          )}
        </ul>
      )}
      <div ref={row} className="relative flex items-end gap-1.5">
        {mentions.list}
        <input
          ref={filePicker}
          type="file"
          multiple
          className="hidden"
          onChange={(event) => {
            if (event.target.files) void addFiles(Array.from(event.target.files))
            event.target.value = ''
          }}
        />
        <Button
          variant="ghost"
          size="icon-lg"
          aria-label="Dołącz zdjęcie albo plik"
          title="Dołącz zdjęcie albo plik (możesz też wkleić zrzut: Ctrl+V)"
          onClick={() => filePicker.current?.click()}
        >
          <PaperclipIcon />
        </Button>
        <ContactPickerButton conversationId={conversationId} />
        <EmojiGifPicker anchor={row} returnFocus={input} onEmoji={insertEmoji} onGif={sendGif} />
        <textarea
          ref={input}
          rows={1}
          autoFocus
          value={text}
          placeholder="Napisz wiadomość"
          aria-label="Wiadomość"
          onChange={(event) => {
            setText(event.target.value)
            mentions.update(event.target.value, event.target.selectionStart)
            const now = Date.now()
            if (event.target.value.trim() && now - lastTyping.current > TYPING_EVERY_MS) {
              lastTyping.current = now
              sendTyping(conversationId)
            }
          }}
          onSelect={(event) => mentions.update(event.currentTarget.value, event.currentTarget.selectionStart)}
          onBlur={() => mentions.update('', 0)}
          aria-expanded={mentions.open}
          onKeyDown={(event) => {
            if (event.nativeEvent.isComposing || mentions.onKeyDown(event)) return
            if (event.key === 'Escape' && replyTo) {
              event.preventDefault()
              onCancelReply()
              return
            }
            if (event.key === 'Enter' && !event.shiftKey) {
              event.preventDefault()
              submit()
            }
          }}
          onPaste={(event) => {
            const pasted = clipboardFiles(event.clipboardData)
            if (pasted.length > 0) {
              event.preventDefault()
              void addFiles(pasted)
            }
          }}
          className="max-h-40 min-h-9 flex-1 resize-none field-sizing-content overflow-y-auto rounded-2xl border border-input bg-background px-3.5 py-2 text-[0.9rem] leading-snug outline-none placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 dark:bg-input/30"
        />
        <Button
          size="icon-lg"
          className="rounded-full active:scale-95"
          aria-label="Wyślij"
          disabled={preparing || (!text.trim() && files.length === 0)}
          onClick={submit}
        >
          <SendHorizonalIcon />
        </Button>
      </div>
    </div>
  )
}

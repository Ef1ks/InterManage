import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import {
  ArrowDownIcon,
  ArrowLeftIcon,
  BellIcon,
  BellOffIcon,
  CheckCheckIcon,
  CheckIcon,
  CopyIcon,
  EllipsisVerticalIcon,
  FileTextIcon,
  ImageIcon,
  PaperclipIcon,
  ReplyIcon,
  SendHorizonalIcon,
  SettingsIcon,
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
  useChatSettingsActions,
  useThread,
} from './api'
import { conversationTitle, dayLabel, fileSize, filesLabel, isSameDay, messageTime } from './format'
import { ChatSettingsDialog } from './ChatSettingsDialog'
import { ProfileTrigger } from './profile'
import { clipboardFiles, isChatImage, prepareChatFiles } from './image-files'
import { MessageImages, PendingImage } from './images'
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
  onManage: (conversation: ChatConversation, members: ChatPerson[]) => void
  onTogglePeople?: () => void
}

export function ChatThread({ conversationId, meId, typingNow, onBack, onManage, onTogglePeople }: Props) {
  const thread = useThread(conversationId)
  const { read } = useChatActions()
  const pages = thread.data?.pages
  const first: Thread | undefined = pages?.[0]
  const messages = useMemo(() => (pages ? [...pages].reverse().flatMap((page) => page.messages) : []), [pages])
  const newest = messages.at(-1)
  const [editing, setEditing] = useState(false)
  // Odpowiedź należy do rozmowy: po przejściu do innej pasek odpowiedzi znika sam.
  const [reply, setReply] = useState<{ conversationId: string; message: ChatMessage } | null>(null)
  const replyTo = reply?.conversationId === conversationId ? reply.message : null
  const { data: settings } = useChatSettings()
  const { muteUser, muteConversation } = useChatSettingsActions()

  // Odczyt: gdy rozmowa jest na ekranie i przyszło coś nowego od kogoś innego.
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
        <Button variant="ghost" size="icon" className="lg:hidden" aria-label="Wróć do rozmów" onClick={onBack}>
          <ArrowLeftIcon />
        </Button>
        <div className="min-w-0 flex-1">
          <h2 className="truncate text-[0.95rem] font-semibold">
            {/* W rozmowie dwóch osób nazwa to druga osoba: klik pokazuje jej profil. */}
            <ProfileTrigger userId={peerId ?? null} className="max-w-full truncate hover:underline">
              {conversationTitle(conversation)}
            </ProfileTrigger>
          </h2>
          <p className="truncate text-xs text-muted-foreground">
            {typing.length > 0 ? (
              <span className="text-emerald-700 dark:text-emerald-400">{typingLabel(typing)}</span>
            ) : (
              subtitle(conversation, first.members.length)
            )}
          </p>
        </div>
        {conversation.canEdit && (
          <Button variant="ghost" size="sm" onClick={() => setEditing(true)}>
            <ImageIcon data-icon="inline-start" />
            Nazwa i logo
          </Button>
        )}
        {conversation.canManage && (
          <Button variant="outline" size="sm" onClick={() => onManage(conversation, first.members)}>
            <SettingsIcon data-icon="inline-start" />
            Członkowie
          </Button>
        )}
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
        mutedUsers={mutedUsers}
        onReply={(message) => setReply({ conversationId, message })}
        onMuteAuthor={conversation.kind === 'DIRECT' ? undefined : muteAuthor}
      />
      {editing && <ChatSettingsDialog conversation={conversation} open={editing} onOpenChange={setEditing} />}
      <Composer
        key={`composer:${conversationId}`}
        conversationId={conversationId}
        mentionable={mentionOptions(first.members, first.departments, first.canMentionAll, meId)}
        replyTo={replyTo}
        meId={meId}
        onCancelReply={() => setReply(null)}
      />
    </div>
  )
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
  messages: ChatMessage[]
  meId: string
  thread: Thread
  othersCount: number
  showAuthors: boolean
  hasMore: boolean
  loadingMore: boolean
  onLoadMore: () => void
  typing: ChatPerson[]
  mutedUsers: Set<string>
  onReply: (message: ChatMessage) => void
  /** Bez niego (rozmowa dwóch osób) osobę wycisza dzwonek w nagłówku. */
  onMuteAuthor?: (message: ChatMessage) => void
}

const messageElementId = (id: string) => `chat-message-${id}`

/** Klik w cytat: przewija do wiadomości i na chwilę ją podświetla; starszej niż wczytane nie znajdzie. */
function jumpTo(messageId: string) {
  const element = document.getElementById(messageElementId(messageId))
  if (!element) {
    toast.message('To starsza wiadomość', { description: 'Wczytaj starsze wiadomości, żeby do niej przejść.' })
    return
  }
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
  mutedUsers,
  onReply,
  onMuteAuthor,
}: ListProps) {
  const scroller = useRef<HTMLDivElement>(null)
  const content = useRef<HTMLDivElement>(null)
  const stickToBottom = useRef(true)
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
    if (previousFirst.current && firstId !== previousFirst.current && !newLast) {
      element.scrollTop += element.scrollHeight - previousHeight.current
    } else if (newLast && last.authorId === meId) {
      toBottom()
    } else if (stickToBottom.current) {
      element.scrollTop = element.scrollHeight
    } else if (newLast) {
      setUnseen((count) => count + 1)
    }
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
      previousHeight.current = element.scrollHeight
    })
    observer.observe(inner)
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

  const readers = (message: ChatMessage) =>
    thread.reads.filter((entry) => entry.userId !== meId && entry.lastReadAt >= message.createdAt)
  const lastMine = [...messages].reverse().find((message) => message.authorId === meId)
  const names = new Map(thread.members.map((member) => [member.id, member.name]))

  return (
    <div className="relative flex min-h-0 flex-1 flex-col">
      <div
        ref={scroller}
        onScroll={(event) => {
          const element = event.currentTarget
          stickToBottom.current = element.scrollHeight - element.scrollTop - element.clientHeight < 80
          if (stickToBottom.current) setUnseen(0)
          previousHeight.current = element.scrollHeight
        }}
        className="min-h-0 flex-1 overflow-y-auto px-3 py-4 [overflow-anchor:none] sm:px-5"
      >
        <div ref={content}>
          {hasMore && (
            <div className="mb-4 flex justify-center">
              <Button variant="outline" size="sm" loading={loadingMore} onClick={onLoadMore}>
                Starsze wiadomości
              </Button>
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
                <li key={message.id} id={messageElementId(message.id)} className="rounded-xl">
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
  onReply,
  onMuteAuthor,
}: {
  message: ChatMessage
  mine: boolean
  startsRun: boolean
  showAuthor: boolean
  read: boolean
  meId: string
  onReply: (message: ChatMessage) => void
  onMuteAuthor?: (message: ChatMessage) => void
}) {
  const { retract, restore } = useChatActions()
  const hidden = message.retracted && message.body === null
  const images = message.attachments.filter((file) => file.kind === 'IMAGE')
  const documents = message.attachments.filter((file) => file.kind !== 'IMAGE')
  const canReply = !message.retracted
  const canCopy = !message.retracted && !!message.body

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
      <div className={cn('flex max-w-[min(36rem,78%)] flex-col', mine ? 'items-end' : 'items-start')}>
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
            'chat-bubble rounded-2xl px-3 py-1.5 text-[0.9rem] leading-snug break-words whitespace-pre-wrap',
            mine ? 'bg-primary text-primary-foreground' : 'bg-muted text-foreground',
            // Wiadomość, która mnie oznacza, odróżnia się od reszty jak w Slacku.
            message.mentionsMe &&
              !mine &&
              'bg-amber-200 text-amber-950 ring-2 ring-amber-400 dark:bg-amber-900/70 dark:text-amber-50',
            mine && startsRun && 'rounded-tr-md',
            !mine && startsRun && 'rounded-tl-md',
            hidden && 'border border-dashed bg-transparent text-muted-foreground italic',
            message.retracted && !hidden && 'bg-muted/60 text-muted-foreground line-through decoration-1',
          )}
        >
          {hidden ? (
            'Wiadomość cofnięta'
          ) : (
            <>
              {message.replyTo && <ReplyQuote reply={message.replyTo} mine={mine} meId={meId} />}
              {images.length > 0 && (
                <span className={cn('-mx-1.5 mt-0.5 block', (message.body || documents.length > 0) && 'mb-1.5')}>
                  <MessageImages images={images} mine={mine} />
                </span>
              )}
              {message.body && (
                <span>
                  <MentionText body={message.body} mentions={message.mentions} mine={mine} />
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
          <span
            className={cn(
              'float-right mt-1 ml-2 inline-flex translate-y-0.5 items-center gap-0.5 text-[0.68rem] tabular-nums no-underline not-italic',
              mine && !message.retracted ? 'text-primary-foreground/75' : 'text-muted-foreground',
            )}
          >
            {messageTime(message.createdAt)}
            {mine &&
              !message.retracted &&
              (read ? (
                <CheckCheckIcon aria-label="Wyświetlona" className="size-3.5 text-sky-300 dark:text-sky-600" />
              ) : (
                <CheckIcon aria-label="Wysłana" className="size-3.5" />
              ))}
          </span>
        </div>
        {message.retracted && !hidden && (
          <span className="mt-0.5 px-1 text-[0.7rem] text-muted-foreground">
            Cofnięta{message.retractedByName ? ` przez ${message.retractedByName}` : ''} · inni widzą „Wiadomość
            cofnięta”
          </span>
        )}
      </div>
      {(canReply || canCopy || onMuteAuthor || message.canRetract || message.canRestore) && (
        // Widać je po najechaniu (na dotyku zawsze), a otwarte menu trzyma przycisk widoczny.
        <div className="flex shrink-0 self-center opacity-0 transition-opacity duration-150 group-hover:opacity-100 focus-within:opacity-100 has-data-popup-open:opacity-100 [@media(hover:none)]:opacity-100">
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
      onClick={() => jumpTo(reply.id)}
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

function Composer({
  conversationId,
  mentionable,
  replyTo,
  meId,
  onCancelReply,
}: {
  conversationId: string
  mentionable: MentionOption[]
  replyTo: ChatMessage | null
  meId: string
  onCancelReply: () => void
}) {
  const [text, setText] = useState('')
  const [files, setFiles] = useState<File[]>([])
  const [preparing, setPreparing] = useState(false)
  const [dragging, setDragging] = useState(false)
  // Pliki z chwili kliknięcia: zdjęcia przygotowują się asynchronicznie, a w tym czasie lista może się zmienić.
  const filesRef = useRef(files)
  const input = useRef<HTMLTextAreaElement>(null)
  const filePicker = useRef<HTMLInputElement>(null)
  const lastTyping = useRef(0)
  const { send } = useChatActions()
  const mentions = useMentionPicker(input, text, setText, mentionable)

  // „Odpowiedz” przenosi kursor do pola, żeby od razu pisać.
  useEffect(() => {
    if (replyTo) input.current?.focus()
  }, [replyTo])

  // Pole rośnie z treścią do kilku linii; pasek przewijania dopiero ponad nimi (inaczej stoją strzałki przy jednej linii).
  useLayoutEffect(() => {
    const element = input.current
    if (!element) return
    element.style.height = 'auto'
    element.style.height = `${Math.min(element.scrollHeight, COMPOSER_MAX_HEIGHT)}px`
    element.style.overflowY = element.scrollHeight > COMPOSER_MAX_HEIGHT ? 'auto' : 'hidden'
  }, [text])

  useLayoutEffect(() => {
    filesRef.current = files
  }, [files])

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
      const pasted = event.clipboardData ? clipboardFiles(event.clipboardData) : []
      if (pasted.length === 0) return
      event.preventDefault()
      void addFiles(pasted)
      input.current?.focus()
    }
    document.addEventListener('paste', onPaste)
    return () => document.removeEventListener('paste', onPaste)
  }, [addFiles])

  const submit = () => {
    const body = text.trim()
    if ((!body && files.length === 0) || send.isPending || preparing) return
    send.mutate(
      { conversationId, body, files, mentions: mentions.tokens(body), replyToId: replyTo?.id },
      {
        onSuccess: () => {
          setText('')
          setFiles([])
          onCancelReply()
          mentions.reset()
          lastTyping.current = 0
        },
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się wysłać wiadomości'),
      },
    )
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
      <div className="relative flex items-end gap-1.5">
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
          className="max-h-40 min-h-9 flex-1 resize-none rounded-2xl border border-input bg-background px-3.5 py-2 text-[0.9rem] leading-snug outline-none placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 dark:bg-input/30"
        />
        <Button
          size="icon-lg"
          className="rounded-full active:scale-95"
          aria-label="Wyślij"
          loading={send.isPending}
          disabled={preparing || (!text.trim() && files.length === 0)}
          onClick={submit}
        >
          <SendHorizonalIcon />
        </Button>
      </div>
    </div>
  )
}

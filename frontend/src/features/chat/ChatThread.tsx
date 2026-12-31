import { useCallback, useEffect, useMemo, useState, useSyncExternalStore, type ReactNode } from 'react'
import { useTheme } from 'next-themes'
import {
  ArrowLeftIcon,
  BellOffIcon,
  CheckSquareIcon,
  CopyIcon,
  EllipsisVerticalIcon,
  ForwardIcon,
  InfoIcon,
  LogOutIcon,
  SearchIcon,
  StarIcon,
  StarOffIcon,
  Trash2Icon,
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
import type { ChatConversation, ChatMessage, ChatPerson, ChatThread as Thread } from '@/lib/types'
import { cn } from '@/lib/utils'
import { useCurrentStore } from '@/features/stores/current-store'

import { useChatActions, useChatProfile, useChatSettings, useChatSettingsActions, useThread } from './api'
import { Composer } from './Composer'
import { ConversationIcon } from './ConversationIcon'
import { ReactionPicker } from './EmojiGifPicker'
import { showError } from './errors'
import { ForwardDialog } from './ForwardDialog'
import { conversationTitle, counted, lastSeen } from './format'
import { expired, MediaLightbox, type GalleryItem } from './images'
import { clearJump, MAX_JUMP_PAGES, pendingJumpOf, subscribeJump } from './jump'
import { useLeaveGroup } from './leave'
import { mentionOptions } from './mentions'
import { useMessageActions, type MessageActions } from './message-actions'
import { MessageMenu, type MenuTarget } from './message-menu'
import { MessageInfoDialog } from './MessageInfoDialog'
import { flashMessage, MessageList } from './MessageList'
import { MuteMenuItems } from './mute'
import { useOutbox, type OutboxEntry } from './outbox'
import { PinnedBar } from './PinnedBar'
import { PollVotesDialog } from './poll'
import { chatThemeStyle } from './themes'
import { ThreadActionsContext, type MenuAnchor, type ThreadActions } from './thread-context'

/** Widok panelu informacji, od którego ma się otworzyć („Szukaj” w nagłówku otwiera od razu szukanie). */
export type InfoView = 'main' | 'search'

type Props = {
  conversationId: string
  meId: string
  /** Kto teraz pisze (z wiadomości na żywo), poza tym, co podała odpowiedź. */
  typingNow: ChatPerson[]
  onBack: () => void
  onTogglePeople?: () => void
  /** Klik w nazwę albo zdjęcie rozmowy: panel informacji (jak w WhatsAppie). */
  onOpenInfo: (view: InfoView) => void
  onOpenConversation: (conversationId: string) => void
  /** W okienku czatu w rogu: strzałka do listy zawsze widoczna, a obok przyciski okienka. */
  compact?: boolean
  headerActions?: ReactNode
}

/** Odpowiedź, zmiana i zaznaczanie należą do rozmowy: po przejściu do innej znikają same. */
type Mode = { conversationId: string } & (
  { kind: 'reply' | 'edit'; message: ChatMessage } | { kind: 'select'; ids: ReadonlySet<string> }
)

export function ChatThread({
  conversationId,
  meId,
  typingNow,
  onBack,
  onTogglePeople,
  onOpenInfo,
  onOpenConversation,
  compact = false,
  headerActions,
}: Props) {
  const thread = useThread(conversationId)
  const { read, react, direct } = useChatActions()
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
  const [anyMode, setMode] = useState<Mode | null>(null)
  const mode = anyMode?.conversationId === conversationId ? anyMode : null
  const replyTo = mode?.kind === 'reply' ? mode.message : null
  const editing = mode?.kind === 'edit' ? mode.message : null
  const selection = mode?.kind === 'select' ? mode.ids : null

  // Menu, okna i powiększenie: jedne na rozmowę. Zamknięte menu zostaje w stanie, żeby nie zniknęło przed animacją.
  const [menu, setMenu] = useState<(MenuTarget & { open: boolean }) | null>(null)
  const [reactions, setReactions] = useState<{ message: ChatMessage; anchor: MenuAnchor; open: boolean } | null>(null)
  const [mediaId, setMediaId] = useState<string | null>(null)
  const [votesFor, setVotesFor] = useState<string | null>(null)
  const [infoAbout, setInfoAbout] = useState<ChatMessage | null>(null)
  const [forwarding, setForwarding] = useState<string[] | null>(null)

  const { data: settings } = useChatSettings()
  const { muteUser } = useChatSettingsActions()
  const actions = useMessageActions()
  const { resolvedTheme } = useTheme()
  const storeId = useCurrentStore()?.id
  const peer = first?.conversation.kind === 'DIRECT' && !first.conversation.self ? first.conversation.peer : null
  // Ostatnia aktywność drugiej osoby pod nazwą (profil odświeża się z resztą czatu).
  const { data: peerProfile } = useChatProfile(peer?.id ?? null, storeId)

  // Przejście do wiadomości (cytat, szukanie, przypięta): doczytuje starsze, aż ją znajdzie.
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
    toast.message('Nie znaleziono tej wiadomości', { description: 'Mogła zostać usunięta albo jest bardzo stara.' })
  }, [jump, conversationId, pages, messages, isFetchingNextPage, hasNextPage, pageCount, fetchNextPage])
  const jumping = !!jump && (jump.conversationId === null || jump.conversationId === conversationId)

  // Odczyt: gdy rozmowa jest na ekranie i przyszło coś nowego od kogoś innego albo ktoś oznaczył ją jako nieprzeczytaną.
  const markRead = read.mutate
  const markedUnread = first?.conversation.markedUnread ?? false
  useEffect(() => {
    if (!newest || document.visibilityState !== 'visible') return
    const myRead = first?.reads.find((entry) => entry.userId === meId)?.lastReadAt
    if (!markedUnread && (newest.authorId === meId || (myRead && myRead >= newest.createdAt))) return
    markRead(conversationId)
  }, [conversationId, newest, first?.reads, meId, markRead, markedUnread])

  const reactTo = useCallback(
    (messageId: string, emoji: string) =>
      react.mutate({ messageId, emoji }, { onError: showError('Nie udało się zareagować') }),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [react.mutate],
  )
  const threadActions = useMemo<ThreadActions>(
    () => ({
      meId,
      openMenu: (message, anchor) => setMenu({ message, anchor, openedAt: Date.now(), open: true }),
      openReactions: (message, anchor) => setReactions({ message, anchor, open: true }),
      openMedia: setMediaId,
      openVotes: setVotesFor,
      react: reactTo,
      reply: (message) => setMode({ conversationId, kind: 'reply', message }),
      toggleSelected: (id) =>
        setMode((current) => {
          if (current?.kind !== 'select') return current
          const ids = new Set(current.ids)
          if (!ids.delete(id)) ids.add(id)
          return { ...current, ids }
        }),
    }),
    [conversationId, meId, reactTo],
  )
  const gallery = useMemo<GalleryItem[]>(
    () =>
      sent
        .filter((message) => !message.retracted)
        .flatMap((message) =>
          message.attachments
            .filter((file) => (file.kind === 'IMAGE' || file.kind === 'VIDEO') && !expired(file))
            .map((attachment) => ({
              attachment,
              authorName: message.authorId === meId ? 'Ty' : message.authorName,
              createdAt: message.createdAt,
            })),
        ),
    [sent, meId],
  )

  // Esc kończy zaznaczanie z każdego miejsca rozmowy.
  const selecting = selection !== null
  useEffect(() => {
    if (!selecting) return
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !event.defaultPrevented) setMode(null)
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [selecting])

  if (thread.isError && !first) {
    return <p className="p-6 text-sm text-destructive">Nie udało się wczytać rozmowy.</p>
  }
  if (!first) {
    return <LoadingPanel className="h-full rounded-none" />
  }

  const conversation = first.conversation
  const group = conversation.kind === 'STORE' || conversation.kind === 'GROUP'
  const typing = mergeTyping(first.typing, typingNow, meId)
  const mutedUsers = new Set((settings?.mutedUsers ?? []).map((person) => person.id))
  // W rozmowie dwóch osób wycisza się osobę (wszędzie), w czacie sklepu i grupie samą rozmowę.
  const muted = peer ? mutedUsers.has(peer.id) : !!settings?.mutedConversations.includes(conversationId)
  const muteAuthor = (message: ChatMessage) => {
    if (!message.authorId) return
    const userId = message.authorId
    muteUser.mutate(
      { userId, muted: true },
      {
        onSuccess: () =>
          toast.success(`Wyciszono: ${message.authorName ?? 'osoba'}`, {
            description: 'Wiadomości tej osoby nie dają powiadomień ani dźwięku.',
            action: { label: 'Cofnij', onClick: () => muteUser.mutate({ userId, muted: false }) },
          }),
        onError: showError('Nie udało się wyciszyć osoby'),
      },
    )
  }
  const writeTo = (userId: string) =>
    direct.mutate(
      { userId, storeId },
      {
        onSuccess: (opened) => onOpenConversation(opened.id),
        onError: showError('Nie udało się otworzyć rozmowy'),
      },
    )
  const editLast = () => {
    const last = [...sent].reverse().find((message) => message.authorId === meId && !message.retracted)
    if (last?.editableUntil && new Date(last.editableUntil).getTime() > Date.now()) {
      setMode({ conversationId, kind: 'edit', message: last })
    }
  }
  const pinnedIds = new Set(first.pins.map((pin) => pin.messageId))
  const chosen = selection ? sent.filter((message) => selection.has(message.id)) : []
  // Aktualna wersja wiadomości: menu i głosy pokazują stan po ostatniej zmianie, a nie z chwili otwarcia.
  const current = (message: ChatMessage) => sent.find((item) => item.id === message.id) ?? message

  return (
    <div className="flex h-full min-h-0 flex-col">
      <header className="flex items-center gap-1 border-b bg-card px-2 py-1.5 sm:px-3">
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
          onClick={() => onOpenInfo('main')}
          title={group ? 'Informacje o grupie' : 'Informacje o kontakcie'}
          className="flex min-w-0 flex-1 items-center gap-2.5 rounded-lg py-1 pr-2 pl-1 text-left hover:bg-muted/60"
        >
          <ConversationIcon conversation={conversation} title={conversationTitle(conversation)} />
          <span className="min-w-0 flex-1">
            <span className="flex items-center gap-1.5">
              <span className="truncate text-[0.95rem] font-semibold">{conversationTitle(conversation)}</span>
              {muted && <BellOffIcon aria-label="Wyciszona" className="size-3.5 shrink-0 text-muted-foreground" />}
            </span>
            <span className="block truncate text-xs text-muted-foreground">
              {typing.length > 0 ? (
                <span className="text-chat-accent">{typingLabel(typing, group)}</span>
              ) : peerProfile ? (
                <span className={cn(peerProfile.online && 'text-chat-accent')}>
                  {peerProfile.online || !peerProfile.lastSeenAt
                    ? lastSeen(peerProfile.lastSeenAt, peerProfile.online)
                    : `ostatnio ${lastSeen(peerProfile.lastSeenAt, false)}`}
                </span>
              ) : (
                subtitle(conversation, first.members, meId)
              )}
            </span>
          </span>
        </button>
        {!compact && (
          <Button
            variant="ghost"
            size="icon"
            aria-label="Szukaj w rozmowie"
            title="Szukaj w rozmowie"
            onClick={() => onOpenInfo('search')}
          >
            <SearchIcon />
          </Button>
        )}
        <ThreadMenu
          conversation={conversation}
          muted={muted}
          onInfo={() => onOpenInfo('main')}
          onSelect={() => setMode({ conversationId, kind: 'select', ids: new Set() })}
          onPeople={onTogglePeople}
          onLeft={onBack}
        />
        {headerActions}
      </header>
      <PinnedBar
        conversationId={conversationId}
        pins={first.pins}
        canPin={first.canPin}
        onUnpin={actions.unpinMessage}
      />
      <ThreadActionsContext value={threadActions}>
        {/* Klucze rodzeństwa muszą być różne: ten sam klucz zostawiał stare listy przy każdym przejściu. */}
        <MessageList
          key={`list:${conversationId}`}
          messages={messages}
          meId={meId}
          thread={first}
          group={group}
          hasMore={thread.hasNextPage}
          loadingMore={thread.isFetchingNextPage}
          onLoadMore={() => void thread.fetchNextPage()}
          typing={typing}
          outbox={outbox}
          selection={selection}
          background={chatThemeStyle(first.theme, resolvedTheme === 'dark')}
          searching={jumping}
        />
      </ThreadActionsContext>
      {selection ? (
        <SelectionBar
          chosen={chosen}
          actions={actions}
          onForward={() => setForwarding(chosen.map((message) => message.id))}
          onClose={() => setMode(null)}
        />
      ) : conversation.canPost ? (
        <Composer
          // Zmiana wiadomości to osobne pole: szkic nowej czeka w tym czasie i wraca.
          key={`composer:${conversationId}:${editing?.id ?? ''}`}
          conversationId={conversationId}
          mentionable={mentionOptions(first.members, first.departments, first.canMentionAll, meId)}
          replyTo={replyTo}
          editing={editing}
          meId={meId}
          onCancel={() => setMode(null)}
          onEditLast={editLast}
          pasteScope={compact ? 'thread' : 'page'}
        />
      ) : (
        <p className="bg-muted px-4 py-3.5 text-center text-sm text-muted-foreground">
          {conversation.kind === 'SYSTEM'
            ? 'Tu pisze tylko aplikacja, gdy coś czeka na Ciebie w sklepie.'
            : 'W tej grupie piszą tylko osoby, które nią zarządzają.'}
        </p>
      )}

      <MessageMenu
        target={menu && { ...menu, message: current(menu.message) }}
        open={menu?.open ?? false}
        onClose={() => setMenu((value) => value && { ...value, open: false })}
        mine={menu?.message.authorId === meId}
        group={group}
        pinned={!!menu && pinnedIds.has(menu.message.id)}
        canPin={first.canPin}
        canPost={conversation.canPost}
        muted={!!menu?.message.authorId && mutedUsers.has(menu.message.authorId)}
        actions={actions}
        onReact={(emoji) => menu && reactTo(menu.message.id, emoji)}
        onMoreReactions={(anchor) => menu && setReactions({ message: menu.message, anchor, open: true })}
        onReply={() => menu && setMode({ conversationId, kind: 'reply', message: menu.message })}
        onEdit={() => menu && setMode({ conversationId, kind: 'edit', message: current(menu.message) })}
        onForward={() => menu && setForwarding([menu.message.id])}
        onSelect={() => menu && setMode({ conversationId, kind: 'select', ids: new Set([menu.message.id]) })}
        onInfo={() => menu && setInfoAbout(menu.message)}
        onWrite={() => menu?.message.authorId && writeTo(menu.message.authorId)}
        onMuteAuthor={() => menu && muteAuthor(menu.message)}
      />
      <ReactionPicker
        open={reactions?.open ?? false}
        anchor={reactions?.anchor ?? null}
        align={reactions?.message.authorId === meId ? 'end' : 'start'}
        mine={
          reactions
            ? (current(reactions.message).reactions ?? []).filter((item) => item.mine).map((item) => item.emoji)
            : []
        }
        onEmoji={(emoji) => reactions && reactTo(reactions.message.id, emoji)}
        onClose={() => setReactions((value) => value && { ...value, open: false })}
      />
      <MediaLightbox items={gallery} openId={mediaId} onChange={setMediaId} />
      <PollVotesDialog
        message={sent.find((message) => message.id === votesFor) ?? null}
        onClose={() => setVotesFor(null)}
      />
      <MessageInfoDialog message={infoAbout && current(infoAbout)} thread={first} onClose={() => setInfoAbout(null)} />
      <ForwardDialog
        messageIds={forwarding}
        meId={meId}
        onClose={() => setForwarding(null)}
        onDone={(target) => {
          setForwarding(null)
          setMode(null)
          if (target && target !== conversationId) onOpenConversation(target)
        }}
      />
    </div>
  )
}

function ThreadMenu({
  conversation,
  muted,
  onInfo,
  onSelect,
  onPeople,
  onLeft,
}: {
  conversation: ChatConversation
  muted: boolean
  onInfo: () => void
  onSelect: () => void
  onPeople?: () => void
  onLeft: () => void
}) {
  const leave = useLeaveGroup()
  return (
    <DropdownMenu>
      <DropdownMenuTrigger
        render={<Button variant="ghost" size="icon" aria-label="Opcje rozmowy" title="Opcje rozmowy" />}
      >
        <EllipsisVerticalIcon />
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="w-60">
        <DropdownMenuItem onClick={onInfo}>
          <InfoIcon />
          {conversation.kind === 'DIRECT'
            ? 'Informacje o kontakcie'
            : conversation.kind === 'SYSTEM'
              ? 'Informacje o rozmowie'
              : 'Informacje o grupie'}
        </DropdownMenuItem>
        {onPeople && (
          <DropdownMenuItem className="xl:hidden" onClick={onPeople}>
            <UsersIcon />
            Osoby w rozmowie
          </DropdownMenuItem>
        )}
        <DropdownMenuItem onClick={onSelect}>
          <CheckSquareIcon />
          Zaznacz wiadomości
        </DropdownMenuItem>
        <MuteMenuItems conversation={conversation} muted={muted} />
        {conversation.kind === 'GROUP' && (
          <>
            <DropdownMenuSeparator />
            <DropdownMenuItem variant="destructive" onClick={() => leave(conversation, onLeft)}>
              <LogOutIcon />
              Opuść grupę
            </DropdownMenuItem>
          </>
        )}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

/** Pasek zamiast pola wiadomości, gdy trwa zaznaczanie: ile zaznaczono i co z nimi zrobić. */
function SelectionBar({
  chosen,
  actions,
  onForward,
  onClose,
}: {
  chosen: ChatMessage[]
  actions: MessageActions
  onForward: () => void
  onClose: () => void
}) {
  const ids = chosen.map((message) => message.id)
  const alive = chosen.length > 0 && chosen.every((message) => !message.retracted)
  const starred = chosen.length > 0 && chosen.every((message) => message.starred)
  const done = (action: () => void) => () => {
    action()
    onClose()
  }
  return (
    <div
      className="flex items-center gap-1 bg-muted px-2 py-2 sm:px-3"
      role="toolbar"
      aria-label="Zaznaczone wiadomości"
    >
      <Button variant="ghost" size="icon-lg" aria-label="Zakończ zaznaczanie" title="Zakończ (Esc)" onClick={onClose}>
        <XIcon />
      </Button>
      <span className="min-w-0 flex-1 truncate text-sm font-medium" aria-live="polite">
        {chosen.length === 0
          ? 'Kliknij wiadomości, żeby je zaznaczyć'
          : `Zaznaczono: ${counted(chosen.length, 'wiadomość', 'wiadomości', 'wiadomości')}`}
      </span>
      <Button
        variant="ghost"
        size="icon-lg"
        disabled={!alive || !chosen.some((message) => message.body)}
        aria-label="Kopiuj"
        title="Kopiuj"
        onClick={done(() => actions.copy(chosen))}
      >
        <CopyIcon />
      </Button>
      <Button
        variant="ghost"
        size="icon-lg"
        disabled={!alive}
        aria-label={starred ? 'Zdejmij gwiazdki' : 'Oznacz gwiazdką'}
        title={starred ? 'Zdejmij gwiazdki' : 'Oznacz gwiazdką'}
        onClick={done(() => actions.setStarred(ids, !starred))}
      >
        {starred ? <StarOffIcon /> : <StarIcon />}
      </Button>
      <Button variant="ghost" size="icon-lg" disabled={!alive} aria-label="Przekaż" title="Przekaż" onClick={onForward}>
        <ForwardIcon />
      </Button>
      <DropdownMenu>
        <DropdownMenuTrigger
          disabled={chosen.length === 0}
          render={<Button variant="ghost" size="icon-lg" aria-label="Usuń" title="Usuń" />}
        >
          <Trash2Icon />
        </DropdownMenuTrigger>
        <DropdownMenuContent side="top" align="end" className="w-52">
          <DropdownMenuItem onClick={done(() => actions.hideForMe(ids))}>
            <Trash2Icon />
            Usuń u mnie
          </DropdownMenuItem>
          {chosen.length > 0 && chosen.every((message) => message.canRetract) && (
            <DropdownMenuItem variant="destructive" onClick={done(() => void actions.removeForAll(ids))}>
              <Trash2Icon />
              Usuń u wszystkich
            </DropdownMenuItem>
          )}
        </DropdownMenuContent>
      </DropdownMenu>
    </div>
  )
}

const queuedId = (entry: OutboxEntry) => `pending:${entry.clientId}`

/** Wiadomość z kolejki jako dymek w rozmowie (pliki pokazuje sam dymek z `OutboxEntry`). */
function queuedMessage(entry: OutboxEntry): ChatMessage {
  const quoted = entry.replyTo?.attachments[0]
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
          attachmentKind: quoted?.kind ?? null,
          durationMs: quoted?.durationMs ?? null,
          imageId: quoted?.kind === 'IMAGE' && !expired(quoted) ? quoted.id : null,
        }
      : null,
    clientId: entry.clientId,
  }
}

/** Pod nazwą grupy imiona członków (jak w WhatsAppie), pod rozmową dwóch osób sklep. */
function subtitle(conversation: ChatConversation, members: ChatPerson[], meId: string): string {
  if (conversation.self) return 'Wiadomości do siebie'
  if (conversation.kind === 'SYSTEM') return 'Sprawy do załatwienia'
  if (conversation.kind === 'DIRECT') return conversation.storeName ?? 'Rozmowa'
  const names = members.filter((member) => member.id !== meId).map((member) => member.name.split(' ')[0])
  const shown = [...names.slice(0, 12), 'Ty'].join(', ')
  return `${counted(members.length, 'osoba', 'osoby', 'osób')} · ${shown}`
}

function mergeTyping(fromServer: ChatPerson[], live: ChatPerson[], meId: string): ChatPerson[] {
  const byId = new Map<string, ChatPerson>()
  ;[...fromServer, ...live].filter((person) => person.id !== meId).forEach((person) => byId.set(person.id, person))
  return [...byId.values()]
}

function typingLabel(people: ChatPerson[], group: boolean): string {
  if (!group) return 'pisze…'
  const names = people.map((person) => person.name.split(' ')[0])
  if (names.length === 1) return `${names[0]} pisze…`
  if (names.length === 2) return `${names[0]} i ${names[1]} piszą…`
  return `${counted(names.length, 'osoba', 'osoby', 'osób')} pisze…`
}

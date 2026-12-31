import { useMemo, useState, type ReactNode } from 'react'
import {
  ArchiveIcon,
  ArchiveRestoreIcon,
  ArrowLeftIcon,
  EllipsisVerticalIcon,
  LogOutIcon,
  MailOpenIcon,
  MessageSquareDotIcon,
  MessageSquarePlusIcon,
  PinIcon,
  PinOffIcon,
  SettingsIcon,
  StarIcon,
  UsersRoundIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { UserAvatar } from '@/components/UserAvatar'
import { useCurrentUser } from '@/features/auth/api'
import type { ChatConversation, ChatMessage, ChatPerson, ChatSearchHit } from '@/lib/types'
import { useDebouncedValue } from '@/lib/use-debounced-value'
import { cn } from '@/lib/utils'

import { useCandidates, useChatActions, useChatSearchAll, useConversations, useStarredMessages } from './api'
import { ConversationRows, isMuted, sortConversations, useMutedChats, type Muted } from './conversation-list'
import { showError } from './errors'
import { conversationTitle, listTime, replyText } from './format'
import { requestJump } from './jump'
import { useLeaveGroup } from './leave'
import { plainText } from './markup'
import { MuteMenuItems } from './mute'
import type { MenuAnchor } from './thread-context'

type View = 'list' | 'archived' | 'starred' | 'new'
type Filter = 'all' | 'unread' | 'groups'

const FILTERS: { key: Filter; label: string; empty: string }[] = [
  { key: 'all', label: 'Wszystkie', empty: 'Nie masz jeszcze rozmów.' },
  { key: 'unread', label: 'Nieprzeczytane', empty: 'Wszystko przeczytane.' },
  { key: 'groups', label: 'Grupy', empty: 'Nie masz jeszcze grup.' },
]

type Props = {
  storeId: string | undefined
  selected: string | null
  typing: Map<string, ChatPerson[]>
  onSelect: (id: string | null) => void
  /** Bez niego nie ma „Nowa grupa” (brak uprawnienia albo okienko w rogu). */
  onNewGroup?: () => void
  onPreferences?: () => void
  onPeople?: () => void
  /** Przyciski okienka czatu (zwiń, pełny czat, zamknij). */
  headerActions?: ReactNode
}

/**
 * Lewa strona czatu jak w WhatsAppie: rozmowy z filtrami i szukaniem (także w treści wiadomości), a w tym samym miejscu
 * archiwum, wiadomości z gwiazdką i nowa rozmowa. Ta sama na stronie czatu i w okienku w rogu.
 */
export function ChatSidebar({ storeId, selected, typing, onSelect, headerActions, ...props }: Props) {
  const me = useCurrentUser()
  const { data: conversations, isPending } = useConversations(storeId)
  const muted = useMutedChats()
  const { read } = useChatActions()
  const [view, setView] = useState<View>('list')
  const [filter, setFilter] = useState<Filter>('all')
  const [query, setQuery] = useState('')
  const [menu, setMenu] = useState<{ conversation: ChatConversation; anchor: MenuAnchor; open: boolean } | null>(null)

  const all = useMemo(() => sortConversations(conversations ?? []), [conversations])
  const archived = useMemo(() => all.filter((conversation) => conversation.archived), [all])
  const text = query.trim()

  const open = (id: string) => {
    const conversation = all.find((item) => item.id === id)
    // Oznaczona ręcznie jako nieprzeczytana: samo otwarcie zdejmuje kropkę (nowych wiadomości w niej nie ma).
    if (conversation?.markedUnread) read.mutate(id)
    onSelect(id)
  }
  const rows = (list: ChatConversation[]) => (
    <ConversationRows
      conversations={list}
      meId={me.id}
      selected={selected}
      typing={typing}
      muted={muted}
      onSelect={open}
      onMenu={(conversation, anchor) => setMenu({ conversation, anchor, open: true })}
    />
  )
  const jumpTo = (conversationId: string, messageId: string) => {
    open(conversationId)
    requestJump(conversationId, messageId)
  }

  const shown = all.filter(
    (conversation) =>
      !conversation.archived &&
      (filter === 'all' ||
        (filter === 'unread'
          ? conversation.unread > 0 || conversation.markedUnread || conversation.id === selected
          : conversation.kind === 'STORE' || conversation.kind === 'GROUP')),
  )
  const archivedUnread = archived.filter((item) => item.unread > 0 || item.markedUnread).length

  return (
    <div className="flex h-full min-h-0 flex-col">
      {view === 'list' ? (
        <>
          <header className="flex items-center gap-0.5 py-2 pr-2 pl-4">
            <h1 className="flex-1 text-xl font-bold">Czat</h1>
            <Button
              variant="ghost"
              size="icon"
              aria-label="Nowa rozmowa"
              title="Nowa rozmowa"
              onClick={() => setView('new')}
            >
              <MessageSquarePlusIcon />
            </Button>
            <DropdownMenu>
              <DropdownMenuTrigger
                render={<Button variant="ghost" size="icon" aria-label="Opcje czatu" title="Opcje czatu" />}
              >
                <EllipsisVerticalIcon />
              </DropdownMenuTrigger>
              <DropdownMenuContent align="end" className="w-60">
                {props.onNewGroup && (
                  <DropdownMenuItem onClick={props.onNewGroup}>
                    <UsersRoundIcon />
                    Nowa grupa
                  </DropdownMenuItem>
                )}
                <DropdownMenuItem onClick={() => setView('starred')}>
                  <StarIcon />
                  Wiadomości z gwiazdką
                </DropdownMenuItem>
                <DropdownMenuItem onClick={() => setView('archived')}>
                  <ArchiveIcon />
                  Zarchiwizowane
                </DropdownMenuItem>
                {props.onPeople && (
                  <DropdownMenuItem className="xl:hidden" onClick={props.onPeople}>
                    <UsersRoundIcon />
                    Osoby w sklepie
                  </DropdownMenuItem>
                )}
                {props.onPreferences && (
                  <>
                    <DropdownMenuSeparator />
                    <DropdownMenuItem onClick={props.onPreferences}>
                      <SettingsIcon />
                      Ustawienia czatu
                    </DropdownMenuItem>
                  </>
                )}
              </DropdownMenuContent>
            </DropdownMenu>
            {headerActions}
          </header>
          <SearchInput
            value={query}
            onChange={setQuery}
            placeholder="Szukaj rozmowy albo wiadomości"
            className="mx-3 mb-2"
          />
          {!text && (
            <div role="group" aria-label="Pokaż" className="flex gap-1.5 px-3 pb-2">
              {FILTERS.map((item) => (
                <button
                  key={item.key}
                  type="button"
                  aria-pressed={filter === item.key}
                  onClick={() => setFilter(item.key)}
                  className={cn(
                    'rounded-full px-3 py-1 text-[0.8rem] font-medium outline-none focus-visible:ring-2 focus-visible:ring-ring',
                    filter === item.key
                      ? 'bg-chat-out text-foreground'
                      : 'bg-muted text-muted-foreground hover:text-foreground',
                  )}
                >
                  {item.label}
                </button>
              ))}
            </div>
          )}
          <div className="min-h-0 flex-1 overflow-y-auto pb-3">
            {isPending ? (
              <LoadingPanel className="mx-3 h-64 rounded-xl" />
            ) : text ? (
              <SearchResults query={text} conversations={all} rows={rows} onPick={jumpTo} />
            ) : (
              <>
                {filter === 'all' && archived.length > 0 && (
                  <button
                    type="button"
                    onClick={() => setView('archived')}
                    className="flex w-full items-center gap-3 px-3 py-2.5 text-left text-[0.95rem] font-medium hover:bg-muted"
                  >
                    <span className="flex w-12 justify-center">
                      <ArchiveIcon className="size-5 text-chat-accent" />
                    </span>
                    <span className="flex-1">Zarchiwizowane</span>
                    {archivedUnread > 0 && (
                      <span className="text-xs font-semibold text-chat-accent tabular-nums">{archivedUnread}</span>
                    )}
                  </button>
                )}
                {rows(shown)}
                {shown.length === 0 && <Empty>{FILTERS.find((item) => item.key === filter)?.empty}</Empty>}
              </>
            )}
          </div>
        </>
      ) : (
        <>
          <header className="flex items-center gap-1 px-2 py-2">
            <Button variant="ghost" size="icon" aria-label="Wróć do rozmów" onClick={() => setView('list')}>
              <ArrowLeftIcon />
            </Button>
            <h1 className="min-w-0 flex-1 truncate text-base font-semibold">
              {view === 'archived' ? 'Zarchiwizowane' : view === 'starred' ? 'Wiadomości z gwiazdką' : 'Nowa rozmowa'}
            </h1>
            {headerActions}
          </header>
          {view === 'archived' ? (
            <div className="min-h-0 flex-1 overflow-y-auto pb-3">
              <p className="px-4 pb-2 text-xs text-muted-foreground">
                Rozmowy z archiwum nie powiadamiają o nowych wiadomościach, poza oznaczeniem i odpowiedzią dla Ciebie.
              </p>
              {rows(archived)}
              {archived.length === 0 && <Empty>Archiwum jest puste. Rozmowę dodasz z jej menu na liście.</Empty>}
            </div>
          ) : view === 'starred' ? (
            <StarredList conversations={all} meId={me.id} onPick={jumpTo} />
          ) : (
            <NewChat
              storeId={storeId}
              me={{ id: me.id, name: me.displayName, avatarUrl: me.avatar?.url ?? null }}
              onNewGroup={props.onNewGroup}
              onOpened={(id) => {
                setView('list')
                onSelect(id)
              }}
            />
          )}
        </>
      )}
      <RowMenu
        target={menu}
        storeId={storeId}
        muted={muted}
        selected={selected}
        onClose={() => setMenu((value) => value && { ...value, open: false })}
        onDeselect={() => onSelect(null)}
      />
    </div>
  )
}

function Empty({ children }: { children: ReactNode }) {
  return <p className="px-4 py-8 text-center text-sm text-muted-foreground">{children}</p>
}

function RowMenu({
  target,
  storeId,
  muted,
  selected,
  onClose,
  onDeselect,
}: {
  target: { conversation: ChatConversation; anchor: MenuAnchor; open: boolean } | null
  storeId: string | undefined
  muted: Muted
  selected: string | null
  onClose: () => void
  onDeselect: () => void
}) {
  const { setState, read } = useChatActions()
  const leave = useLeaveGroup()
  if (!target) return null
  const { conversation } = target
  const unread = conversation.unread > 0 || conversation.markedUnread
  const change = (input: { pinned?: boolean; archived?: boolean; markedUnread?: boolean }, onSuccess?: () => void) =>
    setState.mutate(
      { conversationId: conversation.id, storeId, ...input },
      { onSuccess, onError: showError('Nie udało się zmienić rozmowy') },
    )
  const archive = (archived: boolean) =>
    change({ archived }, () => {
      if (archived && conversation.id === selected) onDeselect()
      toast.success(archived ? 'Rozmowa przeniesiona do archiwum' : 'Rozmowa wróciła na listę', {
        action: { label: 'Cofnij', onClick: () => change({ archived: !archived }) },
      })
    })

  return (
    <DropdownMenu open={target.open} onOpenChange={(open) => !open && onClose()}>
      <DropdownMenuContent anchor={target.anchor} align="start" className="w-60">
        <DropdownMenuItem onClick={() => archive(!conversation.archived)}>
          {conversation.archived ? <ArchiveRestoreIcon /> : <ArchiveIcon />}
          {conversation.archived ? 'Przywróć z archiwum' : 'Przenieś do archiwum'}
        </DropdownMenuItem>
        <MuteMenuItems conversation={conversation} muted={isMuted(muted, conversation)} />
        {!conversation.archived && (
          <DropdownMenuItem onClick={() => change({ pinned: !conversation.pinned })}>
            {conversation.pinned ? <PinOffIcon /> : <PinIcon />}
            {conversation.pinned ? 'Odepnij rozmowę' : 'Przypnij rozmowę'}
          </DropdownMenuItem>
        )}
        {unread ? (
          <DropdownMenuItem
            onClick={() =>
              read.mutate(conversation.id, { onError: showError('Nie udało się oznaczyć jako przeczytanej') })
            }
          >
            <MailOpenIcon />
            Oznacz jako przeczytaną
          </DropdownMenuItem>
        ) : (
          <DropdownMenuItem
            onClick={() => {
              // Otwarta rozmowa od razu by się odczytała, więc najpierw się zamyka.
              if (conversation.id === selected) onDeselect()
              change({ markedUnread: true })
            }}
          >
            <MessageSquareDotIcon />
            Oznacz jako nieprzeczytaną
          </DropdownMenuItem>
        )}
        {conversation.kind === 'GROUP' && (
          <>
            <DropdownMenuSeparator />
            <DropdownMenuItem
              variant="destructive"
              onClick={() => leave(conversation, () => conversation.id === selected && onDeselect())}
            >
              <LogOutIcon />
              Opuść grupę
            </DropdownMenuItem>
          </>
        )}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

function Heading({ children }: { children: ReactNode }) {
  return <h2 className="px-4 pt-3 pb-1 text-sm font-semibold text-chat-accent">{children}</h2>
}

/** Szukanie: rozmowy po nazwie od razu, wiadomości ze wszystkich rozmów po chwili od wpisania. */
function SearchResults({
  query,
  conversations,
  rows,
  onPick,
}: {
  query: string
  conversations: ChatConversation[]
  rows: (list: ChatConversation[]) => ReactNode
  onPick: (conversationId: string, messageId: string) => void
}) {
  const debounced = useDebouncedValue(query, 300)
  const { data, isFetching, isError } = useChatSearchAll(debounced)
  const needle = query.toLowerCase()
  const chats = conversations.filter((item) => conversationTitle(item).toLowerCase().includes(needle))
  const enough = query.length >= 2
  const waiting = enough && !isError && (isFetching || debounced !== query) && !data?.length
  const titles = new Map(conversations.map((item) => [item.id, conversationTitle(item)]))
  return (
    <>
      {chats.length > 0 && (
        <section>
          <Heading>Czaty</Heading>
          {rows(chats)}
        </section>
      )}
      {waiting && <LoadingPanel className="mx-3 mt-3 h-24 rounded-xl" label="Szukam w wiadomościach…" />}
      {!waiting && !!data?.length && (
        <section>
          <Heading>Wiadomości</Heading>
          <ul>
            {data.map((hit) => (
              <li key={hit.messageId}>
                <MessageHit
                  hit={hit}
                  title={titles.get(hit.conversationId) ?? 'Rozmowa'}
                  query={query}
                  onPick={() => onPick(hit.conversationId, hit.messageId)}
                />
              </li>
            ))}
          </ul>
        </section>
      )}
      {isError && <Empty>Nie udało się przeszukać wiadomości.</Empty>}
      {!waiting && !isError && chats.length === 0 && !data?.length && (
        <Empty>{enough ? 'Nic nie znaleziono.' : 'Wpisz co najmniej 2 znaki.'}</Empty>
      )}
    </>
  )
}

function MessageHit({
  hit,
  title,
  query,
  onPick,
}: {
  hit: ChatSearchHit
  title: string
  query: string
  onPick: () => void
}) {
  return (
    <button type="button" onClick={onPick} className="w-full px-4 py-2.5 text-left hover:bg-muted">
      <span className="flex items-baseline justify-between gap-2">
        <span className="min-w-0 truncate text-[0.95rem] font-medium">{title}</span>
        <span className="shrink-0 text-[0.7rem] text-muted-foreground tabular-nums">{listTime(hit.createdAt)}</span>
      </span>
      <span className="mt-0.5 line-clamp-2 text-[0.8rem] text-muted-foreground">
        {hit.authorName && `${hit.authorName.split(' ')[0]}: `}
        <Highlighted text={plainText(hit.preview)} query={query} />
      </span>
    </button>
  )
}

/** Szukany tekst w wyniku na zielono, jak w WhatsAppie. */
export function Highlighted({ text, query }: { text: string; query: string }) {
  const at = text.toLowerCase().indexOf(query.trim().toLowerCase())
  if (at < 0 || !query.trim()) return text
  const end = at + query.trim().length
  return (
    <>
      {text.slice(0, at)}
      <span className="font-semibold text-chat-accent">{text.slice(at, end)}</span>
      {text.slice(end)}
    </>
  )
}

function StarredList({
  conversations,
  meId,
  onPick,
}: {
  conversations: ChatConversation[]
  meId: string
  onPick: (conversationId: string, messageId: string) => void
}) {
  const { data, isPending, isError } = useStarredMessages()
  const titles = new Map(conversations.map((item) => [item.id, conversationTitle(item)]))
  if (isPending) return <LoadingPanel className="mx-3 h-48 rounded-xl" />
  if (isError) return <Empty>Nie udało się wczytać wiadomości z gwiazdką.</Empty>
  if (data.length === 0) {
    return <Empty>Oznacz wiadomość gwiazdką w jej menu, a znajdziesz ją tutaj.</Empty>
  }
  return (
    <ul className="min-h-0 flex-1 overflow-y-auto pb-3">
      {data.map(({ conversationId, message }) => (
        <li key={message.id}>
          <button
            type="button"
            onClick={() => onPick(conversationId, message.id)}
            className="flex w-full items-start gap-3 px-3 py-2.5 text-left hover:bg-muted"
          >
            <UserAvatar name={message.authorName ?? '?'} url={message.authorAvatarUrl} className="size-9 text-xs" />
            <span className="min-w-0 flex-1">
              <span className="flex items-baseline justify-between gap-2 text-sm">
                <span className="min-w-0 truncate">
                  <span className="font-medium">
                    {message.authorId === meId ? 'Ty' : (message.authorName ?? 'Ktoś')}
                  </span>
                  <span className="text-muted-foreground"> · {titles.get(conversationId) ?? 'Rozmowa'}</span>
                </span>
                <span className="shrink-0 text-[0.7rem] text-muted-foreground tabular-nums">
                  {listTime(message.createdAt)}
                </span>
              </span>
              <span className="mt-0.5 line-clamp-3 text-[0.8rem] text-muted-foreground">{messageText(message)}</span>
            </span>
          </button>
        </li>
      ))}
    </ul>
  )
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

/** Nowa rozmowa: grupa, notatki do siebie i osoby ze wszystkich moich sklepów. */
function NewChat({
  storeId,
  me,
  onNewGroup,
  onOpened,
}: {
  storeId: string | undefined
  me: ChatPerson
  onNewGroup?: () => void
  onOpened: (conversationId: string) => void
}) {
  const { data: people, isPending, isError } = useCandidates(storeId, true)
  const { direct } = useChatActions()
  const [query, setQuery] = useState('')
  const needle = query.trim().toLowerCase()
  const list = (people ?? [])
    .filter((person) => person.name.toLowerCase().includes(needle))
    .sort((a, b) => a.name.localeCompare(b.name, 'pl'))
  const openWith = (userId: string) =>
    direct.mutate(
      { userId, storeId },
      {
        onSuccess: (conversation) => onOpened(conversation.id),
        onError: showError('Nie udało się otworzyć rozmowy'),
      },
    )
  return (
    <>
      <SearchInput value={query} onChange={setQuery} placeholder="Szukaj osoby" autoFocus className="mx-3 mb-2" />
      <ul className="min-h-0 flex-1 overflow-y-auto pb-3">
        {!needle && onNewGroup && (
          <li>
            <button
              type="button"
              onClick={onNewGroup}
              className="flex w-full items-center gap-3 px-3 py-2 text-left text-[0.95rem] font-medium hover:bg-muted"
            >
              <span className="flex size-10 items-center justify-center rounded-full bg-chat-accent text-chat-accent-foreground">
                <UsersRoundIcon className="size-5" />
              </span>
              Nowa grupa
            </button>
          </li>
        )}
        {!needle && (
          <PersonRow
            person={me}
            label={`${me.name} (Ty)`}
            detail="Notatki do siebie"
            disabled={direct.isPending}
            onClick={() => openWith(me.id)}
          />
        )}
        {isPending && (
          <li>
            <LoadingPanel className="mx-3 mt-2 h-40 rounded-xl" />
          </li>
        )}
        {list.map((person) => (
          <PersonRow key={person.id} person={person} disabled={direct.isPending} onClick={() => openWith(person.id)} />
        ))}
        {!isPending && list.length === 0 && (
          <li>
            <Empty>{isError ? 'Nie udało się wczytać osób.' : 'Nikogo nie znaleziono.'}</Empty>
          </li>
        )}
      </ul>
    </>
  )
}

function PersonRow({
  person,
  label = person.name,
  detail,
  disabled,
  onClick,
}: {
  person: ChatPerson
  label?: string
  detail?: string
  disabled: boolean
  onClick: () => void
}) {
  return (
    <li>
      <button
        type="button"
        disabled={disabled}
        onClick={onClick}
        className="flex w-full items-center gap-3 px-3 py-2 text-left hover:bg-muted"
      >
        <UserAvatar name={person.name} url={person.avatarUrl} className="size-10 text-sm" />
        <span className="min-w-0 flex-1">
          <span className="block truncate text-[0.95rem] font-medium">{label}</span>
          {detail && <span className="block truncate text-xs text-muted-foreground">{detail}</span>}
        </span>
      </button>
    </li>
  )
}

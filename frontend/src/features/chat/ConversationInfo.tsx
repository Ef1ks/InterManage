import { useState, type ReactNode } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { useTheme } from 'next-themes'
import {
  ArrowLeftIcon,
  BellIcon,
  BellOffIcon,
  CheckIcon,
  ChevronRightIcon,
  FileIcon,
  ImagesIcon,
  PaletteIcon,
  PencilIcon,
  PhoneIcon,
  SearchIcon,
  UserPlusIcon,
  XIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { UserAvatar } from '@/components/UserAvatar'
import { useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import type { ChatAttachment, ChatConversation, ChatInfo, ChatMediaItem, ChatPerson, ChatTheme } from '@/lib/types'
import { cn } from '@/lib/utils'

import {
  chatKey,
  imageDownloadUrl,
  imageViewUrl,
  useChatInfo,
  useChatMedia,
  useChatSearch,
  useChatSettingsActions,
  useDescribeConversation,
  useSetChatTheme,
} from './api'
import { ChatSettingsDialog } from './ChatSettingsDialog'
import { ConversationIcon } from './ConversationIcon'
import { conversationTitle, dayLabel, fileSize, lastSeen, messageTime } from './format'
import { ImageLightbox } from './images'
import { requestJump } from './jump'
import { openProfile } from './profile'
import { CHAT_THEMES, chatThemeStyle } from './themes'

type View = 'main' | 'media' | 'search' | 'theme'

type Props = {
  conversationId: string
  onClose: () => void
  /** „Dodaj” w grupie: okno członków (dla zarządzającego). */
  onManage: (conversation: ChatConversation, members: ChatPerson[]) => void
  onOpenConversation: (conversationId: string) => void
  /** Po kliknięciu wyniku szukania (rozmowa przewija się do wiadomości); w oknie zamyka panel. */
  onJumped?: () => void
}

/**
 * Panel informacji o rozmowie jak w WhatsAppie: duże logo albo zdjęcie, nazwa, „Dodaj” i „Szukaj”, opis grupy,
 * multimedia, powiadomienia i członkowie; przy rozmowie dwóch osób telefon, opis z profilu i wspólne grupy.
 */
export function ConversationInfo({ conversationId, onClose, onManage, onOpenConversation, onJumped }: Props) {
  const storeId = useCurrentStore()?.id
  const { data: info, isPending, isError } = useChatInfo(conversationId, storeId)
  const [view, setView] = useState<View>('main')
  const direct = info?.conversation.kind === 'DIRECT'
  const heading =
    view === 'media'
      ? 'Multimedia i dokumenty'
      : view === 'search'
        ? 'Szukaj wiadomości'
        : view === 'theme'
          ? 'Motyw czatu'
          : direct
            ? 'Informacje o kontakcie'
            : info?.conversation.kind === 'STORE'
              ? 'Informacje o czacie sklepu'
              : 'Informacje o grupie'

  return (
    <div className="flex h-full min-h-0 flex-col">
      <header className="flex items-center gap-2 border-b px-3 py-2.5">
        {view === 'main' ? (
          <Button variant="ghost" size="icon-sm" aria-label="Zamknij informacje" onClick={onClose}>
            <XIcon />
          </Button>
        ) : (
          <Button variant="ghost" size="icon-sm" aria-label="Wróć do informacji" onClick={() => setView('main')}>
            <ArrowLeftIcon />
          </Button>
        )}
        <h2 className="truncate text-[0.95rem] font-semibold">{heading}</h2>
      </header>
      <div className="min-h-0 flex-1 overflow-y-auto">
        {isPending ? (
          <LoadingPanel className="m-3 h-80 rounded-xl" />
        ) : isError || !info ? (
          <p className="p-4 text-sm text-destructive">Nie udało się wczytać informacji o rozmowie.</p>
        ) : view === 'media' ? (
          <MediaView conversationId={conversationId} />
        ) : view === 'search' ? (
          <SearchView
            conversationId={conversationId}
            onPick={(messageId) => {
              requestJump(conversationId, messageId)
              onJumped?.()
            }}
          />
        ) : view === 'theme' ? (
          <ThemeView info={info} />
        ) : (
          <MainView
            info={info}
            onSearch={() => setView('search')}
            onMedia={() => setView('media')}
            onTheme={() => setView('theme')}
            onManage={onManage}
            onOpenConversation={onOpenConversation}
          />
        )}
      </div>
    </div>
  )
}

function MainView({
  info,
  onSearch,
  onMedia,
  onTheme,
  onManage,
  onOpenConversation,
}: {
  info: ChatInfo
  onSearch: () => void
  onMedia: () => void
  onTheme: () => void
  onManage: Props['onManage']
  onOpenConversation: Props['onOpenConversation']
}) {
  const conversation = info.conversation
  const title = conversationTitle(conversation)
  const [editing, setEditing] = useState(false)
  const peer = info.peer
  const phone = peer?.phone ?? null

  return (
    <div className="pb-6">
      <section className="flex flex-col items-center gap-1 px-5 pt-6 pb-5 text-center">
        <button
          type="button"
          disabled={!conversation.canEdit}
          onClick={() => setEditing(true)}
          aria-label={conversation.canEdit ? 'Zmień logo' : undefined}
          className="rounded-full enabled:cursor-pointer enabled:transition-opacity enabled:hover:opacity-85"
        >
          <ConversationIcon
            conversation={conversation}
            title={title}
            className="size-28 text-4xl"
            iconClassName="size-12"
          />
        </button>
        <div className="mt-3 flex max-w-full items-start gap-1">
          <h3 className="min-w-0 text-xl leading-tight font-semibold break-words">{phone ?? title}</h3>
          {conversation.canEdit && (
            <Button variant="ghost" size="icon-sm" aria-label="Zmień nazwę" onClick={() => setEditing(true)}>
              <PencilIcon />
            </Button>
          )}
        </div>
        {peer ? (
          <>
            {phone && <p className="text-sm text-muted-foreground">{title}</p>}
            {peer.nickname && <p className="text-sm text-muted-foreground">~{peer.nickname}</p>}
            <p className="text-xs text-muted-foreground">
              {[peer.rankName, peer.position].filter(Boolean).join(' · ')}
              {(peer.rankName || peer.position) && ' · '}
              {lastSeen(peer.lastSeenAt, peer.online)}
            </p>
          </>
        ) : (
          <p className="text-sm text-muted-foreground">
            {conversation.kind === 'STORE' ? 'Czat sklepu' : 'Grupa'} ·{' '}
            <span className="font-semibold text-emerald-700 dark:text-emerald-400">
              {membersLabel(info.members.length)}
            </span>
          </p>
        )}
        <div className="mt-4 flex gap-3">
          {phone && (
            <RoundAction label="Zadzwoń" href={`tel:${phone.replace(/[^\d+]/g, '')}`}>
              <PhoneIcon />
            </RoundAction>
          )}
          {conversation.canManage && (
            <RoundAction
              label="Dodaj"
              onClick={() =>
                onManage(
                  conversation,
                  info.members.map((member) => ({ id: member.id, name: member.name, avatarUrl: member.avatarUrl })),
                )
              }
            >
              <UserPlusIcon />
            </RoundAction>
          )}
          <RoundAction label="Szukaj" onClick={onSearch}>
            <SearchIcon />
          </RoundAction>
        </div>
      </section>

      {peer ? (
        peer.about && (
          <Section>
            <p className="text-xs font-medium text-muted-foreground">Informacje</p>
            <p className="mt-1 text-sm whitespace-pre-wrap">{peer.about}</p>
          </Section>
        )
      ) : (
        <Description info={info} />
      )}

      <MediaRow info={info} onOpen={onMedia} />

      <MuteRow info={info} />

      <Section className="px-0 py-2">
        <button
          type="button"
          onClick={onTheme}
          className="flex w-full items-center gap-4 px-5 py-2.5 text-left hover:bg-muted"
        >
          <PaletteIcon className="size-5 text-muted-foreground" />
          <span className="min-w-0 flex-1">
            <span className="block text-sm">Motyw czatu</span>
            <span className="block text-xs text-muted-foreground">
              {CHAT_THEMES.find((item) => item.key === info.theme)?.label ?? 'Domyślny'} · widzisz go tylko Ty
            </span>
          </span>
          <ChevronRightIcon className="size-4 text-muted-foreground" />
        </button>
      </Section>

      {!peer && <Members info={info} />}

      {peer && info.commonGroups.length > 0 && (
        <Section className="px-0">
          <p className="px-5 pb-1 text-xs font-medium text-muted-foreground">{commonLabel(info.commonGroups.length)}</p>
          {info.commonGroups.map((group) => {
            const name = conversationTitle(group.conversation)
            return (
              <button
                key={group.conversation.id}
                type="button"
                onClick={() => onOpenConversation(group.conversation.id)}
                className="flex w-full items-center gap-3 px-5 py-2 text-left hover:bg-muted"
              >
                <ConversationIcon conversation={group.conversation} title={name} />
                <span className="min-w-0 flex-1">
                  <span className="block truncate text-sm font-medium">{name}</span>
                  <span className="block truncate text-xs text-muted-foreground">
                    {group.memberNames.join(', ')}
                    {group.memberCount - 1 > group.memberNames.length && ' …'}
                  </span>
                </span>
              </button>
            )
          })}
        </Section>
      )}

      {editing && <ChatSettingsDialog conversation={conversation} open={editing} onOpenChange={setEditing} />}
    </div>
  )
}

function RoundAction({
  label,
  onClick,
  href,
  children,
}: {
  label: string
  onClick?: () => void
  href?: string
  children: ReactNode
}) {
  const circle = (
    <span className="flex size-12 items-center justify-center rounded-full bg-muted transition-colors group-hover:bg-accent [&_svg]:size-5">
      {children}
    </span>
  )
  const body = (
    <>
      {circle}
      <span className="text-xs">{label}</span>
    </>
  )
  return href ? (
    <a href={href} className="group flex w-16 flex-col items-center gap-1.5">
      {body}
    </a>
  ) : (
    <button type="button" onClick={onClick} className="group flex w-16 flex-col items-center gap-1.5">
      {body}
    </button>
  )
}

function Section({ children, className }: { children: ReactNode; className?: string }) {
  return <section className={cn('border-t px-5 py-4', className)}>{children}</section>
}

function Description({ info }: { info: ChatInfo }) {
  const conversation = info.conversation
  const [draft, setDraft] = useState<string | null>(null)
  const describe = useDescribeConversation()
  if (!info.description && !conversation.canEdit) return null

  const save = () => {
    if (draft === null) return
    describe.mutate(
      { conversationId: conversation.id, description: draft },
      {
        onSuccess: () => setDraft(null),
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać opisu'),
      },
    )
  }

  if (draft !== null) {
    return (
      <Section>
        <textarea
          autoFocus
          value={draft}
          maxLength={500}
          rows={4}
          onChange={(event) => setDraft(event.target.value)}
          onKeyDown={(event) => {
            if (event.key === 'Escape') setDraft(null)
            if (event.key === 'Enter' && (event.ctrlKey || event.metaKey)) save()
          }}
          placeholder="Opis grupy"
          className="w-full resize-none rounded-lg border border-input bg-background px-3 py-2 text-sm dark:bg-input/30"
        />
        <div className="mt-2 flex items-center justify-between gap-2">
          <span className="text-xs text-muted-foreground tabular-nums">{draft.length}/500</span>
          <div className="flex gap-2">
            <Button variant="ghost" size="sm" onClick={() => setDraft(null)}>
              Anuluj
            </Button>
            <Button size="sm" loading={describe.isPending} onClick={save}>
              Zapisz
            </Button>
          </div>
        </div>
      </Section>
    )
  }

  return (
    <Section className="flex items-start gap-2">
      {info.description ? (
        <p className="min-w-0 flex-1 text-sm whitespace-pre-wrap">{info.description}</p>
      ) : (
        <button
          type="button"
          onClick={() => setDraft('')}
          className="min-w-0 flex-1 text-left text-sm font-medium text-emerald-700 hover:underline dark:text-emerald-400"
        >
          Dodaj opis grupy
        </button>
      )}
      {conversation.canEdit && (
        <Button variant="ghost" size="icon-sm" aria-label="Zmień opis" onClick={() => setDraft(info.description ?? '')}>
          <PencilIcon />
        </Button>
      )}
    </Section>
  )
}

function MediaRow({ info, onOpen }: { info: ChatInfo; onOpen: () => void }) {
  const [open, setOpen] = useState<ChatAttachment | null>(null)
  const total = info.media.images + info.media.files
  return (
    <Section className="px-0 py-2">
      <button
        type="button"
        onClick={onOpen}
        className="flex w-full items-center gap-4 px-5 py-2.5 text-left hover:bg-muted"
      >
        <ImagesIcon className="size-5 text-muted-foreground" />
        <span className="flex-1 text-sm">Multimedia i dokumenty</span>
        <span className="text-sm text-muted-foreground tabular-nums">{total}</span>
        <ChevronRightIcon className="size-4 text-muted-foreground" />
      </button>
      {info.media.recent.length > 0 && (
        <div className="grid grid-cols-4 gap-1.5 px-5 pt-1 pb-2">
          {info.media.recent.slice(0, 4).map((item) => (
            <button
              key={item.attachment.id}
              type="button"
              onClick={() => setOpen(item.attachment)}
              className="aspect-square overflow-hidden rounded-lg bg-muted"
            >
              <img
                src={imageViewUrl(item.attachment.id)}
                alt={item.attachment.fileName}
                loading="lazy"
                className="size-full object-cover transition-opacity hover:opacity-85"
              />
            </button>
          ))}
        </div>
      )}
      <ImageLightbox image={open} onClose={() => setOpen(null)} />
    </Section>
  )
}

function MuteRow({ info }: { info: ChatInfo }) {
  const queryClient = useQueryClient()
  const { muteUser, muteConversation } = useChatSettingsActions()
  const peerId = info.conversation.kind === 'DIRECT' ? info.conversation.peer?.id : undefined
  const pending = muteUser.isPending || muteConversation.isPending
  const toggle = () => {
    const next = !info.muted
    const options = {
      onSuccess: () => {
        void queryClient.invalidateQueries({ queryKey: [...chatKey, 'info'] })
        toast.success(next ? (peerId ? 'Osoba wyciszona' : 'Rozmowa wyciszona') : 'Powiadomienia włączone')
      },
      onError: (error: unknown) =>
        toast.error(error instanceof ApiError ? error.message : 'Nie udało się zmienić wyciszenia'),
    }
    if (peerId) muteUser.mutate({ userId: peerId, muted: next }, options)
    else muteConversation.mutate({ conversationId: info.conversation.id, muted: next }, options)
  }
  return (
    <Section className="px-0 py-2">
      <button
        type="button"
        onClick={toggle}
        disabled={pending}
        aria-pressed={info.muted}
        className="flex w-full items-center gap-4 px-5 py-2.5 text-left hover:bg-muted disabled:opacity-60"
      >
        {info.muted ? (
          <BellOffIcon className="size-5 text-muted-foreground" />
        ) : (
          <BellIcon className="size-5 text-muted-foreground" />
        )}
        <span className="min-w-0 flex-1">
          <span className="block text-sm">Powiadomienia</span>
          <span className="block text-xs text-muted-foreground">
            {info.muted
              ? peerId
                ? 'Osoba wyciszona: bez powiadomień, oznaczenie dalej powiadamia'
                : 'Wyciszone: oznaczenie i odpowiedź dalej powiadamiają'
              : 'Włączone'}
          </span>
        </span>
      </button>
    </Section>
  )
}

function Members({ info }: { info: ChatInfo }) {
  const [query, setQuery] = useState('')
  const text = query.trim().toLowerCase()
  const shown = info.members.filter((member) => member.name.toLowerCase().includes(text))
  return (
    <Section className="px-0">
      <div className="flex items-center justify-between gap-2 px-5 pb-2">
        <p className="text-xs font-medium text-muted-foreground">{membersLabel(info.members.length)}</p>
      </div>
      {info.members.length > 8 && (
        <SearchInput value={query} onChange={setQuery} placeholder="Szukaj osoby" className="mx-5 mb-2" />
      )}
      {shown.map((member) => (
        <button
          key={member.id}
          type="button"
          onClick={() => openProfile(member.id)}
          className="flex w-full items-center gap-3 px-5 py-2 text-left hover:bg-muted"
        >
          <span className="relative">
            <UserAvatar name={member.name} url={member.avatarUrl} className="size-10 text-sm" />
            {member.online && (
              <span
                aria-hidden
                className="absolute right-0 bottom-0 size-3 rounded-full bg-emerald-500 ring-2 ring-card"
              />
            )}
          </span>
          <span className="min-w-0 flex-1">
            <span className="block truncate text-sm font-medium">{member.me ? 'Ty' : member.name}</span>
            {member.rankName && <span className="block truncate text-xs text-muted-foreground">{member.rankName}</span>}
          </span>
        </button>
      ))}
    </Section>
  )
}

function MediaView({ conversationId }: { conversationId: string }) {
  const { data, isPending } = useChatMedia(conversationId, true)
  const [open, setOpen] = useState<ChatAttachment | null>(null)
  if (isPending) return <LoadingPanel className="m-3 h-64 rounded-xl" />
  const images = (data ?? []).filter((item) => item.attachment.kind === 'IMAGE')
  const files = (data ?? []).filter((item) => item.attachment.kind !== 'IMAGE')
  if (images.length === 0 && files.length === 0) {
    return <p className="p-5 text-sm text-muted-foreground">W tej rozmowie nie ma jeszcze zdjęć ani plików.</p>
  }
  return (
    <div className="flex flex-col gap-5 p-4">
      {images.length > 0 && (
        <section>
          <p className="mb-2 text-xs font-medium text-muted-foreground">Zdjęcia · widoczne 7 dni od wysłania</p>
          <div className="grid grid-cols-3 gap-1.5">
            {images.map((item) => (
              <button
                key={item.attachment.id}
                type="button"
                onClick={() => setOpen(item.attachment)}
                title={`${item.authorName ?? ''} · ${dayLabel(item.createdAt)}`}
                className="aspect-square overflow-hidden rounded-lg bg-muted"
              >
                <img
                  src={imageViewUrl(item.attachment.id)}
                  alt={item.attachment.fileName}
                  loading="lazy"
                  className="size-full object-cover transition-opacity hover:opacity-85"
                />
              </button>
            ))}
          </div>
        </section>
      )}
      {files.length > 0 && (
        <section>
          <p className="mb-2 text-xs font-medium text-muted-foreground">Dokumenty</p>
          <ul className="flex flex-col gap-1">
            {files.map((item) => (
              <FileRow key={item.attachment.id} item={item} />
            ))}
          </ul>
        </section>
      )}
      <ImageLightbox image={open} onClose={() => setOpen(null)} />
    </div>
  )
}

function FileRow({ item }: { item: ChatMediaItem }) {
  return (
    <li>
      <a
        href={imageDownloadUrl(item.attachment.id)}
        className="flex items-center gap-3 rounded-lg px-2 py-2 hover:bg-muted"
      >
        <FileIcon className="size-5 shrink-0 text-muted-foreground" />
        <span className="min-w-0 flex-1">
          <span className="block truncate text-sm">{item.attachment.fileName}</span>
          <span className="block truncate text-xs text-muted-foreground">
            {fileSize(item.attachment.sizeBytes)} · {item.authorName ?? ''} · {dayLabel(item.createdAt)}
          </span>
        </span>
      </a>
    </li>
  )
}

function ThemeView({ info }: { info: ChatInfo }) {
  const setTheme = useSetChatTheme()
  const { resolvedTheme } = useTheme()
  const dark = resolvedTheme === 'dark'
  const choose = (theme: ChatTheme) =>
    setTheme.mutate(
      { conversationId: info.conversation.id, theme },
      { onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zmienić motywu') },
    )
  return (
    <div className="p-4">
      <p className="mb-3 text-sm text-muted-foreground">
        Tło tej rozmowy, w przeglądarce i w telefonie. Widzisz je tylko Ty.
      </p>
      <div className="grid grid-cols-3 gap-3">
        {CHAT_THEMES.map((item) => {
          const active = (setTheme.isPending ? setTheme.variables?.theme : info.theme) === item.key
          return (
            <button
              key={item.key}
              type="button"
              onClick={() => choose(item.key)}
              aria-pressed={active}
              className="flex flex-col items-center gap-1.5"
            >
              <span
                style={chatThemeStyle(item.key, dark)}
                className={cn(
                  'relative flex aspect-[3/4] w-full items-end justify-center overflow-hidden rounded-xl border bg-card p-2',
                  active && 'ring-2 ring-primary ring-offset-2 ring-offset-card',
                )}
              >
                <span className="absolute top-3 left-2 h-3 w-10 rounded-full bg-muted" />
                <span className="absolute top-8 right-2 h-3 w-8 rounded-full bg-primary" />
                {active && <CheckIcon className="size-4 text-foreground" />}
              </span>
              <span className="text-xs">{item.label}</span>
            </button>
          )
        })}
      </div>
    </div>
  )
}

function SearchView({ conversationId, onPick }: { conversationId: string; onPick: (messageId: string) => void }) {
  const [query, setQuery] = useState('')
  const { data, isFetching } = useChatSearch(conversationId, query)
  const enough = query.trim().length >= 2
  return (
    <div className="flex flex-col gap-3 p-4">
      <SearchInput value={query} onChange={setQuery} placeholder="Szukaj w tej rozmowie" autoFocus />
      {!enough ? (
        <p className="text-sm text-muted-foreground">Wpisz co najmniej 2 znaki.</p>
      ) : isFetching && !data ? (
        <LoadingPanel className="h-32 rounded-xl" />
      ) : data && data.length === 0 ? (
        <p className="text-sm text-muted-foreground">Nic nie znaleziono.</p>
      ) : (
        <ul className="flex flex-col">
          {(data ?? []).map((hit) => (
            <li key={hit.messageId} className="border-b last:border-b-0">
              <button
                type="button"
                onClick={() => onPick(hit.messageId)}
                className="w-full rounded-lg px-2 py-2.5 text-left hover:bg-muted"
              >
                <p className="flex items-baseline justify-between gap-2 text-xs text-muted-foreground">
                  <span className="truncate font-medium">{hit.authorName ?? 'Ktoś'}</span>
                  <span className="shrink-0 tabular-nums">
                    {dayLabel(hit.createdAt)} {messageTime(hit.createdAt)}
                  </span>
                </p>
                <p className="mt-0.5 text-sm">{hit.preview}</p>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}

function membersLabel(count: number) {
  return count === 1 ? '1 członek' : `${count} członków`
}

function commonLabel(count: number) {
  if (count === 1) return '1 wspólna grupa'
  const last = count % 10
  const lastTwo = count % 100
  return last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14) ? `${count} wspólne grupy` : `${count} wspólnych grup`
}

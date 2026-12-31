import { useState, type ReactNode } from 'react'
import { useTheme } from 'next-themes'
import {
  ArrowLeftIcon,
  BellIcon,
  BellOffIcon,
  CheckIcon,
  ChevronRightIcon,
  FileIcon,
  ImagesIcon,
  LogOutIcon,
  MegaphoneIcon,
  PaletteIcon,
  PencilIcon,
  PhoneIcon,
  PlayIcon,
  SearchIcon,
  StarIcon,
  UserPlusIcon,
  XIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { DropdownMenu, DropdownMenuContent, DropdownMenuTrigger } from '@/components/ui/dropdown-menu'
import { Switch } from '@/components/ui/switch'
import { UserAvatar } from '@/components/UserAvatar'
import { useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import type { ChatConversation, ChatInfo, ChatMediaItem, ChatPerson, ChatTheme } from '@/lib/types'
import { useDebouncedValue } from '@/lib/use-debounced-value'
import { cn } from '@/lib/utils'

import {
  imageDownloadUrl,
  imageViewUrl,
  useChatActions,
  useChatInfo,
  useChatMedia,
  useChatSearch,
  useDescribeConversation,
  useSetChatTheme,
  useStarredMessages,
} from './api'
import { ChatSettingsDialog } from './ChatSettingsDialog'
import { Highlighted, messageText } from './ChatSidebar'
import type { InfoView } from './ChatThread'
import { ConversationIcon } from './ConversationIcon'
import { showError } from './errors'
import { conversationTitle, counted, dayLabel, fileSize, lastSeen, messageTime, untilLabel } from './format'
import { MediaLightbox } from './images'
import { requestJump } from './jump'
import { useLeaveGroup } from './leave'
import { plainText } from './markup'
import { MuteMenuItems } from './mute'
import { openProfile } from './profile'
import { CHAT_THEMES, chatThemeStyle } from './themes'

type View = InfoView | 'media' | 'theme' | 'starred'

type Props = {
  conversationId: string
  /** Od czego zacząć („Szukaj” w nagłówku rozmowy otwiera od razu szukanie). */
  initialView?: InfoView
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
export function ConversationInfo({
  conversationId,
  initialView = 'main',
  onClose,
  onManage,
  onOpenConversation,
  onJumped,
}: Props) {
  const storeId = useCurrentStore()?.id
  const { data: info, isPending, isError } = useChatInfo(conversationId, storeId)
  const [view, setView] = useState<View>(initialView)
  const direct = info?.conversation.kind === 'DIRECT'
  const heading =
    view === 'media'
      ? 'Multimedia i dokumenty'
      : view === 'search'
        ? 'Szukaj wiadomości'
        : view === 'theme'
          ? 'Motyw czatu'
          : view === 'starred'
            ? 'Wiadomości z gwiazdką'
            : direct
              ? 'Informacje o kontakcie'
              : info?.conversation.kind === 'STORE'
                ? 'Informacje o czacie sklepu'
                : info?.conversation.kind === 'SYSTEM'
                  ? 'Informacje o rozmowie'
                  : 'Informacje o grupie'

  const jumpTo = (messageId: string) => {
    requestJump(conversationId, messageId)
    onJumped?.()
  }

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
          <SearchView conversationId={conversationId} onPick={jumpTo} />
        ) : view === 'starred' ? (
          <StarredView conversationId={conversationId} onPick={jumpTo} />
        ) : view === 'theme' ? (
          <ThemeView info={info} />
        ) : (
          <MainView
            info={info}
            onSearch={() => setView('search')}
            onMedia={() => setView('media')}
            onTheme={() => setView('theme')}
            onStarred={() => setView('starred')}
            onLeft={onClose}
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
  onStarred,
  onLeft,
  onManage,
  onOpenConversation,
}: {
  info: ChatInfo
  onSearch: () => void
  onMedia: () => void
  onTheme: () => void
  onStarred: () => void
  onLeft: () => void
  onManage: Props['onManage']
  onOpenConversation: Props['onOpenConversation']
}) {
  const conversation = info.conversation
  const title = conversationTitle(conversation)
  const [editing, setEditing] = useState(false)
  const peer = info.peer
  const phone = peer?.phone ?? null
  const leave = useLeaveGroup()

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
        ) : conversation.kind === 'SYSTEM' ? (
          <p className="max-w-xs text-center text-sm text-balance text-muted-foreground">
            Aplikacja pisze tu o sprawach, które ktoś w sklepie musi załatwić. Widzisz je tylko Ty.
          </p>
        ) : (
          <p className="text-sm text-muted-foreground">
            {conversation.kind === 'STORE' ? 'Czat sklepu' : 'Grupa'} ·{' '}
            <span className="font-semibold text-chat-accent">{membersLabel(info.members.length)}</span>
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

      {peer
        ? peer.about && (
            <Section>
              <p className="text-xs font-medium text-muted-foreground">Informacje</p>
              <p className="mt-1 text-sm whitespace-pre-wrap">{peer.about}</p>
            </Section>
          )
        : conversation.kind !== 'SYSTEM' && <Description info={info} />}

      {conversation.kind !== 'SYSTEM' && <MediaRow info={info} onOpen={onMedia} />}

      <Section className="px-0 py-2">
        <button
          type="button"
          onClick={onStarred}
          className="flex w-full items-center gap-4 px-5 py-2.5 text-left hover:bg-muted"
        >
          <StarIcon className="size-5 text-muted-foreground" />
          <span className="flex-1 text-sm">Wiadomości z gwiazdką</span>
          <ChevronRightIcon className="size-4 text-muted-foreground" />
        </button>
        {!conversation.self && <MuteRow info={info} />}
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

      {conversation.kind !== 'DIRECT' && conversation.canManage && <PostingRow conversation={conversation} />}

      {(conversation.kind === 'STORE' || conversation.kind === 'GROUP') && <Members info={info} />}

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

      {conversation.kind === 'GROUP' && (
        <Section className="px-0 py-2">
          <button
            type="button"
            onClick={() => leave(conversation, onLeft)}
            className="flex w-full items-center gap-4 px-5 py-2.5 text-left text-sm text-red-700 hover:bg-muted dark:text-red-300"
          >
            <LogOutIcon className="size-5" />
            Opuść grupę
          </button>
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
          className="min-w-0 flex-1 text-left text-sm font-medium text-chat-accent hover:underline"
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
  const [open, setOpen] = useState<string | null>(null)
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
              onClick={() => setOpen(item.attachment.id)}
              aria-label={`Powiększ zdjęcie: ${item.attachment.fileName}`}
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
      <MediaLightbox items={info.media.recent} openId={open} onChange={setOpen} />
    </Section>
  )
}

function MuteRow({ info }: { info: ChatInfo }) {
  const person = info.conversation.kind === 'DIRECT'
  return (
    <DropdownMenu>
      <DropdownMenuTrigger className="flex w-full items-center gap-4 px-5 py-2.5 text-left hover:bg-muted">
        {info.muted ? (
          <BellOffIcon className="size-5 text-muted-foreground" />
        ) : (
          <BellIcon className="size-5 text-muted-foreground" />
        )}
        <span className="min-w-0 flex-1">
          <span className="block text-sm">Powiadomienia</span>
          <span className="block text-xs text-muted-foreground">
            {!info.muted
              ? 'Włączone'
              : `${person ? 'Osoba wyciszona' : 'Wyciszone'} ${info.mutedUntil ? untilLabel(info.mutedUntil) : 'na zawsze'}`}
          </span>
        </span>
        <ChevronRightIcon className="size-4 text-muted-foreground" />
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="w-60">
        <MuteMenuItems conversation={info.conversation} muted={info.muted} />
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

/** Grupa informacyjna: piszą tylko osoby zarządzające czatem, reszta czyta i reaguje. */
function PostingRow({ conversation }: { conversation: ChatConversation }) {
  const { setPosting } = useChatActions()
  const adminsOnly = setPosting.isPending ? setPosting.variables.adminsOnly : conversation.adminsOnly
  return (
    <Section className="px-0 py-2">
      <label className="flex cursor-pointer items-center gap-4 px-5 py-2.5 hover:bg-muted">
        <MegaphoneIcon className="size-5 shrink-0 text-muted-foreground" />
        <span className="min-w-0 flex-1">
          <span className="block text-sm">Piszą tylko osoby zarządzające</span>
          <span className="block text-xs text-muted-foreground">Pozostali czytają, reagują i głosują w ankietach.</span>
        </span>
        <Switch
          checked={adminsOnly}
          disabled={setPosting.isPending}
          onCheckedChange={(next) =>
            setPosting.mutate(
              { conversationId: conversation.id, adminsOnly: next },
              { onError: showError('Nie udało się zmienić ustawienia') },
            )
          }
        />
      </label>
    </Section>
  )
}

function StarredView({ conversationId, onPick }: { conversationId: string; onPick: (messageId: string) => void }) {
  const { data, isPending, isError } = useStarredMessages()
  if (isPending) return <LoadingPanel className="m-3 h-40 rounded-xl" />
  if (isError) return <p className="p-5 text-sm text-destructive">Nie udało się wczytać wiadomości z gwiazdką.</p>
  const here = data.filter((item) => item.conversationId === conversationId)
  if (here.length === 0) {
    return (
      <p className="p-5 text-sm text-muted-foreground">
        Oznacz wiadomość gwiazdką w jej menu, a znajdziesz ją tutaj. Gwiazdki widzisz tylko Ty.
      </p>
    )
  }
  return (
    <ul className="p-2">
      {here.map(({ message }) => (
        <li key={message.id}>
          <MessageRow
            author={message.authorName}
            at={message.createdAt}
            text={messageText(message)}
            onClick={() => onPick(message.id)}
          />
        </li>
      ))}
    </ul>
  )
}

function MessageRow({
  author,
  at,
  text,
  onClick,
}: {
  author: string | null
  at: string
  text: ReactNode
  onClick: () => void
}) {
  return (
    <button type="button" onClick={onClick} className="w-full rounded-lg px-3 py-2.5 text-left hover:bg-muted">
      <span className="flex items-baseline justify-between gap-2 text-xs text-muted-foreground">
        <span className="truncate font-medium">{author ?? 'Ktoś'}</span>
        <span className="shrink-0 tabular-nums">
          {dayLabel(at)} {messageTime(at)}
        </span>
      </span>
      <span className="mt-0.5 line-clamp-3 text-sm wrap-anywhere">{text}</span>
    </button>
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
  const [open, setOpen] = useState<string | null>(null)
  if (isPending) return <LoadingPanel className="m-3 h-64 rounded-xl" />
  const images = (data ?? []).filter((item) => item.attachment.kind === 'IMAGE' || item.attachment.kind === 'VIDEO')
  const files = (data ?? []).filter((item) => item.attachment.kind === 'FILE')
  if (images.length === 0 && files.length === 0) {
    return <p className="p-5 text-sm text-muted-foreground">W tej rozmowie nie ma jeszcze zdjęć, filmów ani plików.</p>
  }
  return (
    <div className="flex flex-col gap-5 p-4">
      {images.length > 0 && (
        <section>
          <p className="mb-2 text-xs font-medium text-muted-foreground">Zdjęcia i filmy · widoczne 7 dni od wysłania</p>
          <div className="grid grid-cols-3 gap-1.5">
            {images.map((item) => (
              <button
                key={item.attachment.id}
                type="button"
                onClick={() => setOpen(item.attachment.id)}
                title={`${item.authorName ?? ''} · ${dayLabel(item.createdAt)}`}
                className="relative aspect-square overflow-hidden rounded-lg bg-muted"
              >
                {item.attachment.kind === 'VIDEO' ? (
                  <>
                    <video
                      src={`${imageViewUrl(item.attachment.id)}#t=0.1`}
                      preload="metadata"
                      muted
                      playsInline
                      aria-label={item.attachment.fileName}
                      className="size-full object-cover"
                    />
                    <span className="absolute inset-0 flex items-center justify-center">
                      <span className="flex size-9 items-center justify-center rounded-full bg-black/55 text-white">
                        <PlayIcon className="size-4 fill-current" />
                      </span>
                    </span>
                  </>
                ) : (
                  <img
                    src={imageViewUrl(item.attachment.id)}
                    alt={item.attachment.fileName}
                    loading="lazy"
                    className="size-full object-cover transition-opacity hover:opacity-85"
                  />
                )}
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
      <MediaLightbox items={images} openId={open} onChange={setOpen} />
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
                  'chat-wallpaper relative flex aspect-3/4 w-full items-end justify-center overflow-hidden rounded-xl border p-2',
                  active && 'ring-2 ring-chat-accent ring-offset-2 ring-offset-card',
                )}
              >
                <span className="absolute top-3 left-2 h-3.5 w-10 rounded bg-chat-in shadow-xs" />
                <span className="absolute top-8.5 right-2 h-3.5 w-8 rounded bg-chat-out shadow-xs" />
                {active && <CheckIcon className="relative size-5 text-foreground" strokeWidth={3} />}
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
  const text = useDebouncedValue(query, 300)
  const { data, isFetching } = useChatSearch(conversationId, text)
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
        <ul className="-mx-2 flex flex-col">
          {(data ?? []).map((hit) => (
            <li key={hit.messageId}>
              <MessageRow
                author={hit.authorName}
                at={hit.createdAt}
                text={<Highlighted text={plainText(hit.preview)} query={text} />}
                onClick={() => onPick(hit.messageId)}
              />
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}

function membersLabel(count: number) {
  return counted(count, 'osoba', 'osoby', 'osób')
}

function commonLabel(count: number) {
  return counted(count, 'wspólna grupa', 'wspólne grupy', 'wspólnych grup')
}

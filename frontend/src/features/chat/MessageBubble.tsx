import { memo, useLayoutEffect, useMemo, useRef, useState, type MouseEvent, type ReactNode } from 'react'
import {
  BanIcon,
  CheckIcon,
  ChevronDownIcon,
  CircleAlertIcon,
  ClockIcon,
  FileTextIcon,
  ForwardIcon,
  MicIcon,
  SmilePlusIcon,
  StarIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { UserAvatar } from '@/components/UserAvatar'
import { downloadFile } from '@/lib/api'
import type { ChatMessage, ChatMessageStatus } from '@/lib/types'
import { cn } from '@/lib/utils'

import { attachmentUrl, imageViewUrl } from './api'
import { ContactCard } from './contacts'
import { DELETED_MESSAGE, emojiOnly, fileSize, messageTime, replyText } from './format'
import { FormattedText } from './formatted-text'
import { isChatMedia } from './image-files'
import { LocalMedia, MessageMedia } from './images'
import { requestJump } from './jump'
import { plainText } from './markup'
import { removeMessage, requestDraft, retryMessage, type OutboxEntry } from './outbox'
import { NoticeCard } from './NoticeCard'
import { PollCard } from './poll'
import { ProfileTrigger } from './profile'
import { useThreadActions } from './thread-context'
import { Ticks } from './Ticks'
import { VoiceMessage } from './voice'

type Props = {
  message: ChatMessage
  mine: boolean
  startsRun: boolean
  /** Grupa: przy cudzych zdjęcie i imię osoby (w rozmowie dwóch osób wiadomo, kto pisze). */
  group: boolean
  status: ChatMessageStatus
  /** Wiadomość jeszcze w kolejce wysyłki: zegar zamiast ptaszków, bez menu. */
  outbox?: OutboxEntry
  /** Trwa zaznaczanie wielu wiadomości: `null` = nie. */
  selected: boolean | null
}

/** Kolory imion w grupie (jak w WhatsAppie każda osoba ma swój, zawsze ten sam). */
const NAME_COLORS = [
  'text-rose-700 dark:text-rose-300',
  'text-orange-700 dark:text-orange-300',
  'text-emerald-700 dark:text-emerald-300',
  'text-teal-700 dark:text-teal-300',
  'text-sky-700 dark:text-sky-300',
  'text-indigo-700 dark:text-indigo-300',
  'text-violet-700 dark:text-violet-300',
  'text-fuchsia-700 dark:text-fuchsia-300',
]

function nameColor(id: string | null): string {
  let hash = 0
  for (const char of id ?? '') hash = (hash * 31 + char.charCodeAt(0)) >>> 0
  return NAME_COLORS[hash % NAME_COLORS.length]
}

export const MessageBubble = memo(function MessageBubble(props: Props) {
  const { message, mine, startsRun, group, outbox, selected } = props
  const { meId, openMenu, openReactions, reply, toggleSelected } = useThreadActions()
  const failed = outbox?.state === 'failed'
  const hasMenu = !outbox && selected === null

  const onContextMenu = (event: MouseEvent<HTMLElement>) => {
    // Na zaznaczonym tekście i na linku zostaje menu przeglądarki (kopiuj zaznaczenie, otwórz link).
    const chosen = window.getSelection()
    if (!hasMenu || (event.target as Element).closest('a')) return
    if (chosen && !chosen.isCollapsed && chosen.containsNode(event.currentTarget, true)) return
    event.preventDefault()
    const point = new DOMRect(event.clientX, event.clientY, 0, 0)
    openMenu(message, { getBoundingClientRect: () => point })
  }

  const row = (
    <div
      className={cn(
        'group/message flex items-start gap-1.5',
        mine ? 'justify-end' : 'justify-start',
        startsRun ? 'mt-2.5' : message.notice && 'mt-2',
      )}
      onDoubleClick={(event) => {
        // Dwuklik obok dymka to odpowiedź (jak w WhatsAppie); w dymku dwuklik zaznacza słowo.
        if (hasMenu && !message.retracted && event.target === event.currentTarget) reply(message)
      }}
    >
      {group && !mine && (
        <div className="w-7 shrink-0">
          {startsRun && (
            <ProfileTrigger
              userId={message.authorId}
              className="rounded-full focus-visible:outline-2 focus-visible:outline-ring"
            >
              <UserAvatar
                name={message.authorName ?? '?'}
                url={message.authorAvatarUrl}
                className="size-7 bg-card text-[0.65rem]"
              />
            </ProfileTrigger>
          )}
        </div>
      )}
      <div
        className={cn(
          'flex max-w-[min(38rem,82%)] min-w-0 items-center gap-1',
          mine ? 'flex-row-reverse' : 'flex-row',
          selected !== null && 'pointer-events-none',
        )}
      >
        <div className={cn('flex min-w-0 flex-col', mine ? 'items-end' : 'items-start')}>
          <Body {...props} onContextMenu={onContextMenu} openMenu={hasMenu ? openMenu : undefined} />
          <Reactions message={message} mine={mine} />
          {failed && outbox && <FailedActions entry={outbox} />}
          {message.retracted && message.body !== null && (
            <span className="mt-0.5 rounded-md bg-card/90 px-1.5 py-0.5 text-[0.7rem] text-muted-foreground">
              Usunięta{message.retractedByName ? ` przez: ${message.retractedByName}` : ''} · treść widzą tylko osoby
              zarządzające czatem
            </span>
          )}
        </div>
        {hasMenu && !message.retracted && !message.notice && (
          <button
            type="button"
            aria-label="Zareaguj"
            title="Zareaguj"
            onClick={(event) => openReactions(message, event.currentTarget)}
            className="flex size-7 shrink-0 items-center justify-center rounded-full bg-card/80 text-muted-foreground opacity-0 transition-opacity duration-150 group-hover/message:opacity-100 hover:text-foreground focus-visible:opacity-100 [@media(hover:none)]:hidden"
          >
            <SmilePlusIcon className="size-4" />
          </button>
        )}
      </div>
    </div>
  )

  if (selected === null) return row
  const selectable = !outbox
  return (
    <div
      role="checkbox"
      aria-checked={selected}
      aria-disabled={!selectable || undefined}
      aria-label={`${message.authorId === meId ? 'Ty' : (message.authorName ?? 'Ktoś')}: ${message.body ?? 'wiadomość'}`}
      tabIndex={0}
      onClick={() => selectable && toggleSelected(message.id)}
      onKeyDown={(event) => {
        if (event.key !== ' ' && event.key !== 'Enter') return
        event.preventDefault()
        if (selectable) toggleSelected(message.id)
      }}
      className={cn(
        '-mx-3 flex cursor-pointer items-center gap-3 px-3 py-0.5 outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset sm:-mx-5 sm:px-5',
        selected ? 'bg-chat-accent/20' : 'hover:bg-chat-accent/10',
        !selectable && 'cursor-default opacity-60',
      )}
    >
      <span
        aria-hidden
        className={cn(
          'flex size-5 shrink-0 items-center justify-center rounded border-2 bg-card',
          selected ? 'border-chat-accent bg-chat-accent text-chat-accent-foreground' : 'border-muted-foreground',
        )}
      >
        {selected && <CheckIcon className="size-3.5" strokeWidth={3} />}
      </span>
      <div className="min-w-0 flex-1">{row}</div>
    </div>
  )
})

function Body({
  message,
  mine,
  startsRun,
  group,
  status,
  outbox,
  onContextMenu,
  openMenu,
}: Props & {
  onContextMenu: (event: MouseEvent<HTMLElement>) => void
  openMenu?: (message: ChatMessage, anchor: Element) => void
}) {
  const { meId, openMedia } = useThreadActions()
  const hidden = message.retracted && message.body === null && message.attachments.length === 0
  const voice = message.attachments.find((file) => file.kind === 'AUDIO')
  const media = message.attachments.filter((file) => file.kind === 'IMAGE' || file.kind === 'VIDEO')
  const documents = message.attachments.filter((file) => file.kind === 'FILE')
  // Wiadomość w kolejce: zdjęcia z plików w przeglądarce w tym samym miejscu i rozmiarze co po wysłaniu.
  const files = outbox?.files
  const queuedVoice = outbox?.voice ?? null
  const queuedMedia = useMemo(() => (queuedVoice ? [] : (files?.filter(isChatMedia) ?? [])), [files, queuedVoice])
  const queuedDocuments = useMemo(
    () => (queuedVoice ? [] : (files?.filter((file) => !isChatMedia(file)) ?? [])),
    [files, queuedVoice],
  )
  const hasMedia = media.length > 0 || queuedMedia.length > 0
  const hasDocuments = documents.length > 0 || queuedDocuments.length > 0
  const failed = outbox?.state === 'failed'
  // Same emotki (bez plików, cytatu i oznaczeń) stoją duże, bez tła dymka.
  const bigEmoji =
    !message.retracted &&
    !message.replyTo &&
    !message.forwarded &&
    message.attachments.length === 0 &&
    message.mentions.length === 0 &&
    !message.contact &&
    !message.poll &&
    !files?.length &&
    emojiOnly(message.body)
  // Samo zdjęcie: godzina na zdjęciu (jak w WhatsAppie), a nie w osobnym pasku pod nim.
  const onPicture = hasMedia && !message.body && !hasDocuments && !message.contact && !message.retracted
  const showAuthor = group && !mine && startsRun
  const author = { name: message.authorName ?? '?', avatarUrl: message.authorAvatarUrl }

  const meta = (
    <span
      className={cn(
        'inline-flex items-center gap-0.75 text-[0.68rem] leading-none text-chat-meta tabular-nums no-underline not-italic select-none',
        bigEmoji && 'mt-0.5 ml-auto flex w-fit rounded-full bg-card/90 px-1.5 py-1',
        onPicture &&
          'pointer-events-none absolute right-1.5 bottom-1.5 rounded-full bg-black/50 px-1.5 py-1 text-white [&_.text-chat-tick]:text-sky-300',
        !bigEmoji && !onPicture && 'float-right ml-2 translate-y-0.5',
        // Przy głosówce godzina stoi w tej samej linii co długość nagrania.
        !bigEmoji && !onPicture && (voice || queuedVoice ? '-mt-4' : 'mt-2'),
      )}
    >
      {message.starred && <StarIcon aria-label="Z gwiazdką" className="size-3 fill-current" />}
      {message.editedAt && !message.retracted && (
        <span title={`Zmieniona o ${messageTime(message.editedAt)}`}>edytowano</span>
      )}
      {outbox ? <OutboxStatus state={outbox.state} /> : messageTime(message.createdAt)}
      {mine && !message.retracted && !outbox && <Ticks status={status} className="size-3.75" />}
    </span>
  )

  return (
    <div
      onContextMenu={onContextMenu}
      className={cn(
        'chat-bubble relative max-w-full min-w-0 rounded-lg px-2.25 py-1.5 text-[0.9rem] leading-snug text-foreground wrap-anywhere whitespace-pre-wrap shadow-[0_1px_0.5px_rgb(11_20_26/0.13)]',
        mine ? 'bg-chat-out' : 'bg-chat-in',
        startsRun && !bigEmoji && (mine ? 'chat-tail-out rounded-tr-none' : 'chat-tail-in rounded-tl-none'),
        hasMedia && 'px-0.75 py-0.75',
        hidden && 'text-chat-meta italic',
        message.retracted && !hidden && 'text-chat-meta',
        outbox && !failed && 'opacity-80',
        failed && 'ring-2 ring-red-500 dark:ring-red-400',
        bigEmoji && 'bg-transparent px-0 py-0 text-[2.75rem] leading-tight shadow-none',
      )}
    >
      {showAuthor && (
        <span className={cn('block', hasMedia && 'px-1.5 pt-0.75')}>
          <ProfileTrigger
            userId={message.authorId}
            className={cn(
              'mb-0.5 block max-w-full truncate pr-5 text-left text-[0.8rem] font-semibold not-italic hover:underline',
              nameColor(message.authorId),
            )}
          >
            {message.authorName}
          </ProfileTrigger>
        </span>
      )}
      {hidden ? (
        <span className="inline-flex items-center gap-1.5">
          <BanIcon aria-hidden className="size-4 shrink-0" />
          {DELETED_MESSAGE}
        </span>
      ) : (
        <>
          {message.forwarded && !message.retracted && (
            <span
              className={cn(
                'mb-0.5 flex items-center gap-1 text-xs text-chat-meta italic',
                hasMedia && 'px-1.5 pt-0.75',
              )}
            >
              <ForwardIcon aria-hidden className="size-3.5" />
              Przekazana
            </span>
          )}
          {message.replyTo && <ReplyQuote reply={message.replyTo} meId={meId} />}
          {hasMedia && (
            <span className="relative block">
              {media.length > 0 ? (
                <MessageMedia media={media} onOpen={openMedia} />
              ) : (
                <LocalMedia files={queuedMedia} />
              )}
              {onPicture && meta}
            </span>
          )}
          {voice && (
            <VoiceMessage
              attachmentId={message.retracted ? null : voice.id}
              durationMs={voice.durationMs}
              waveform={voice.waveform}
              author={author}
            />
          )}
          {queuedVoice && (
            <VoiceMessage
              attachmentId={null}
              durationMs={queuedVoice.durationMs}
              waveform={queuedVoice.waveform}
              author={author}
            />
          )}
          <div className={cn('contents', hasMedia && !onPicture && 'block px-1.5 pt-1 pb-0.75')}>
            {message.notice && !message.retracted ? (
              <NoticeCard message={message} notice={message.notice} />
            ) : message.poll && !message.retracted ? (
              <PollCard message={message} poll={message.poll} />
            ) : (
              message.body && (
                <Collapsible text={message.body} className={cn(message.retracted && 'line-through decoration-1')}>
                  <FormattedText
                    body={message.body}
                    mentions={message.mentions}
                    meId={meId}
                    mentionsMe={message.mentionsMe}
                  />
                </Collapsible>
              )
            )}
            {message.contact && (
              <span className={cn('block', message.body && 'mt-1.5')}>
                <ContactCard person={message.contact} meId={meId} />
              </span>
            )}
            {queuedDocuments.length > 0 && (
              <span className={cn('flex flex-col gap-1', message.body && 'mt-1.5')}>
                {queuedDocuments.map((file, index) => (
                  <DocumentRow key={index} name={file.name} size={file.size} />
                ))}
              </span>
            )}
            {documents.length > 0 && (
              <span className={cn('flex flex-col gap-1', message.body && 'mt-1.5')}>
                {documents.map((file) => (
                  <DocumentRow
                    key={file.id}
                    name={file.fileName}
                    size={file.sizeBytes}
                    onClick={() =>
                      void downloadFile(attachmentUrl(file.id), file.fileName).catch(() =>
                        toast.error('Nie udało się pobrać pliku'),
                      )
                    }
                  />
                ))}
              </span>
            )}
            {!onPicture && meta}
          </div>
        </>
      )}
      {hidden && meta}
      {openMenu && (
        // Strzałka w rogu dymka (jak w WhatsAppie): po najechaniu, na dotyku zawsze.
        <button
          type="button"
          aria-label="Opcje wiadomości"
          title="Opcje wiadomości"
          aria-haspopup="menu"
          onClick={(event) => openMenu(message, event.currentTarget)}
          className={cn(
            'absolute top-0.5 right-0.5 flex size-6 items-center justify-center rounded-full text-chat-meta opacity-0 transition-opacity duration-150 group-hover/message:opacity-100 hover:text-foreground focus-visible:opacity-100 focus-visible:outline-2 focus-visible:outline-ring [@media(hover:none)]:opacity-70',
            hasMedia && !showAuthor && !message.forwarded && !message.replyTo
              ? 'bg-black/45 text-white hover:text-white'
              : mine
                ? 'bg-chat-out'
                : 'bg-chat-in',
            bigEmoji && 'bg-card/90',
          )}
        >
          <ChevronDownIcon className="size-4" />
        </button>
      )}
    </div>
  )
}

/** Najwyższa wysokość tekstu przed „Czytaj więcej” (rem): dłuższa wiadomość nie zajmuje całego ekranu. */
const COLLAPSED_REM = 24

function Collapsible({ text, className, children }: { text: string; className?: string; children: ReactNode }) {
  const [open, setOpen] = useState(false)
  // Krótkiej wiadomości nie mierzymy: pomiar każdej zwalniałby otwarcie rozmowy.
  const long = text.length > 700 || text.split('\n').length > 16
  const content = useRef<HTMLSpanElement>(null)
  const [tall, setTall] = useState(long)
  useLayoutEffect(() => {
    const element = content.current
    if (!long || !element) return
    const rem = Number.parseFloat(getComputedStyle(document.documentElement).fontSize) || 16
    setTall(element.scrollHeight > (COLLAPSED_REM + 3) * rem)
  }, [long, text])
  if (!long || !tall || open) {
    return (
      <span ref={content} className={className}>
        {children}
      </span>
    )
  }
  return (
    <span className="block">
      <span
        ref={content}
        style={{ maxHeight: `${COLLAPSED_REM}rem` }}
        className={cn('block overflow-hidden mask-[linear-gradient(to_bottom,black_80%,transparent)]', className)}
      >
        {children}
      </span>
      <button
        type="button"
        onClick={() => setOpen(true)}
        className="font-medium text-sky-800 hover:underline dark:text-sky-300"
      >
        Czytaj więcej
      </button>
    </span>
  )
}

function DocumentRow({ name, size, onClick }: { name: string; size: number; onClick?: () => void }) {
  const extension = /\.([a-z0-9]{1,5})$/i.exec(name)?.[1]
  return (
    <button
      type="button"
      disabled={!onClick}
      onClick={onClick}
      title={onClick ? `Pobierz ${name}` : undefined}
      className="flex w-full max-w-72 items-center gap-2.5 rounded-md bg-black/5 px-2.5 py-2 text-left text-sm no-underline not-italic enabled:hover:bg-black/10 dark:bg-white/8 dark:enabled:hover:bg-white/14"
    >
      <FileTextIcon className="size-7 shrink-0 text-chat-accent" strokeWidth={1.5} />
      <span className="min-w-0 flex-1">
        <span className="block truncate font-medium">{name}</span>
        <span className="block text-xs text-chat-meta tabular-nums">
          {extension && `${extension.toUpperCase()} · `}
          {fileSize(size)}
        </span>
      </span>
    </button>
  )
}

/** Reakcje pod dymkiem, lekko na nim; klik dodaje albo zdejmuje moją. */
function Reactions({ message, mine }: { message: ChatMessage; mine: boolean }) {
  const { react } = useThreadActions()
  const reactions = message.retracted ? [] : (message.reactions ?? [])
  if (reactions.length === 0) return null
  return (
    <div className={cn('relative z-10 -mt-1 flex flex-wrap gap-1 px-1.5 pb-0.5', mine && 'justify-end')}>
      {reactions.map((reaction) => (
        <button
          key={reaction.emoji}
          type="button"
          aria-pressed={reaction.mine}
          onClick={() => react(message.id, reaction.emoji)}
          title={`${reaction.names.join(', ')}${reaction.mine ? ' (klik zdejmuje Twoją reakcję)' : ''}`}
          className={cn(
            'flex h-6 items-center gap-1 rounded-full border bg-card px-1.5 text-sm leading-none shadow-xs transition-[background-color,scale] duration-100 hover:bg-muted active:scale-95 motion-reduce:transition-none',
            reaction.mine && 'border-chat-accent bg-chat-out hover:bg-chat-out',
          )}
        >
          <span aria-hidden>{reaction.emoji}</span>
          {reaction.count > 1 && <span className="text-xs font-medium tabular-nums">{reaction.count}</span>}
          <span className="sr-only">
            {reaction.emoji}: {reaction.names.join(', ')}
          </span>
        </button>
      ))}
    </div>
  )
}

/** Cytat wiadomości, na którą ktoś odpowiada; klik przewija do niej. */
function ReplyQuote({ reply, meId }: { reply: NonNullable<ChatMessage['replyTo']>; meId: string }) {
  return (
    <button
      type="button"
      onClick={() => requestJump(null, reply.id)}
      className="mb-1 flex w-full min-w-40 items-stretch overflow-hidden rounded-md border-l-4 border-chat-accent bg-black/5 text-left text-xs no-underline not-italic hover:bg-black/9 dark:bg-white/7 dark:hover:bg-white/12"
    >
      <span className="min-w-0 flex-1 px-2 py-1">
        <span className="block truncate pr-4 font-semibold text-chat-accent">
          {reply.authorId === meId ? 'Ty' : (reply.authorName ?? 'Ktoś')}
        </span>
        <span className={cn('line-clamp-2 text-chat-meta', reply.retracted && 'italic')}>
          {reply.attachmentKind === 'AUDIO' && <MicIcon aria-hidden className="mr-0.5 inline size-3.5" />}
          {plainText(replyText(reply))}
        </span>
      </span>
      {reply.imageId && (
        <img src={imageViewUrl(reply.imageId)} alt="" loading="lazy" className="size-12 shrink-0 object-cover" />
      )}
    </button>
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
    <span className="mt-0.5 flex flex-wrap items-center justify-end gap-x-2 rounded-md bg-card/90 px-1.5 py-0.5 text-[0.7rem] text-red-700 dark:text-red-300">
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

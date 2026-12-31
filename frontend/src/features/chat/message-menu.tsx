import {
  BellOffIcon,
  CheckSquareIcon,
  CopyIcon,
  DownloadIcon,
  ForwardIcon,
  InfoIcon,
  MessageCircleIcon,
  PencilIcon,
  PinIcon,
  PinOffIcon,
  PlusIcon,
  ReplyIcon,
  StarIcon,
  StarOffIcon,
  Trash2Icon,
  Undo2Icon,
} from 'lucide-react'

import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuSub,
  DropdownMenuSubContent,
  DropdownMenuSubTrigger,
} from '@/components/ui/dropdown-menu'
import type { ChatMessage } from '@/lib/types'
import { cn } from '@/lib/utils'

import { imageDownloadUrl } from './api'
import { QUICK_REACTIONS } from './EmojiGifPicker'
import type { MessageActions } from './message-actions'
import type { MenuAnchor } from './thread-context'

/** `openedAt`: czy wiadomość da się jeszcze zmienić, liczy się w chwili otwarcia menu. */
export type MenuTarget = { message: ChatMessage; anchor: MenuAnchor; openedAt: number }

const PIN_TIMES = [
  { hours: 24, label: 'Na 24 godziny' },
  { hours: 168, label: 'Na 7 dni' },
  { hours: 720, label: 'Na 30 dni' },
]

type Props = {
  target: MenuTarget | null
  open: boolean
  onClose: () => void
  mine: boolean
  group: boolean
  pinned: boolean
  canPin: boolean
  canPost: boolean
  muted: boolean
  actions: MessageActions
  onReact: (emoji: string) => void
  onMoreReactions: (anchor: MenuAnchor) => void
  onReply: () => void
  onEdit: () => void
  onForward: () => void
  onSelect: () => void
  onInfo: () => void
  onWrite: () => void
  onMuteAuthor: () => void
}

/** Menu wiadomości (strzałka w dymku albo prawy przycisk): szybkie reakcje i czynności w kolejności z WhatsAppa. */
export function MessageMenu({ target, open, onClose, mine, group, pinned, canPin, canPost, muted, ...props }: Props) {
  const { actions } = props
  const message = target?.message
  if (!message) return null
  const ids = [message.id]
  const alive = !message.retracted
  const file =
    message.attachments.length === 1 && message.attachments[0].kind !== 'AUDIO' ? message.attachments[0] : null
  const editable = !!message.editableUntil && new Date(message.editableUntil).getTime() > target.openedAt

  return (
    <DropdownMenu open={open} onOpenChange={(next) => !next && onClose()}>
      <DropdownMenuContent anchor={target.anchor} align={mine ? 'end' : 'start'} className="w-60">
        {alive && !message.notice && (
          <>
            <div className="flex justify-between px-0.5 py-1">
              {QUICK_REACTIONS.map((emoji) => {
                const active = (message.reactions ?? []).some((reaction) => reaction.mine && reaction.emoji === emoji)
                return (
                  <DropdownMenuItem
                    key={emoji}
                    aria-label={`Zareaguj ${emoji}`}
                    onClick={() => props.onReact(emoji)}
                    className={cn(
                      'size-8 justify-center rounded-full p-0 text-xl leading-none',
                      active && 'bg-chat-accent/30',
                    )}
                  >
                    {emoji}
                  </DropdownMenuItem>
                )
              })}
              <DropdownMenuItem
                aria-label="Inna emotka"
                title="Inna emotka"
                onClick={() => props.onMoreReactions(target.anchor)}
                className="size-8 justify-center rounded-full bg-muted p-0"
              >
                <PlusIcon />
              </DropdownMenuItem>
            </div>
            <DropdownMenuSeparator />
          </>
        )}
        {alive && canPost && (
          <DropdownMenuItem onClick={props.onReply}>
            <ReplyIcon />
            Odpowiedz
          </DropdownMenuItem>
        )}
        {group && !mine && message.authorId && (
          <DropdownMenuItem onClick={props.onWrite}>
            <MessageCircleIcon />
            <span className="truncate">Napisz do: {message.authorName}</span>
          </DropdownMenuItem>
        )}
        {mine && alive && (
          <DropdownMenuItem onClick={props.onInfo}>
            <InfoIcon />
            Informacje o wiadomości
          </DropdownMenuItem>
        )}
        {alive && message.body && (
          <DropdownMenuItem onClick={() => actions.copy([message])}>
            <CopyIcon />
            Kopiuj
          </DropdownMenuItem>
        )}
        {alive && editable && (
          <DropdownMenuItem onClick={props.onEdit}>
            <PencilIcon />
            Edytuj
          </DropdownMenuItem>
        )}
        {alive && (
          <DropdownMenuItem onClick={props.onForward}>
            <ForwardIcon />
            Przekaż
          </DropdownMenuItem>
        )}
        {alive && file && (
          <DropdownMenuItem render={<a href={imageDownloadUrl(file.id)} download />}>
            <DownloadIcon />
            Pobierz
          </DropdownMenuItem>
        )}
        {alive && canPin && pinned && (
          <DropdownMenuItem onClick={() => actions.unpinMessage(message.id)}>
            <PinOffIcon />
            Odepnij
          </DropdownMenuItem>
        )}
        {alive && canPin && !pinned && (
          <DropdownMenuSub>
            <DropdownMenuSubTrigger>
              <PinIcon />
              Przypnij
            </DropdownMenuSubTrigger>
            <DropdownMenuSubContent>
              {PIN_TIMES.map((time) => (
                <DropdownMenuItem key={time.hours} onClick={() => actions.pinMessage(message.id, time.hours)}>
                  {time.label}
                </DropdownMenuItem>
              ))}
            </DropdownMenuSubContent>
          </DropdownMenuSub>
        )}
        {alive && (
          <DropdownMenuItem onClick={() => actions.setStarred(ids, !message.starred)}>
            {message.starred ? <StarOffIcon /> : <StarIcon />}
            {message.starred ? 'Zdejmij gwiazdkę' : 'Oznacz gwiazdką'}
          </DropdownMenuItem>
        )}
        <DropdownMenuItem onClick={props.onSelect}>
          <CheckSquareIcon />
          Zaznacz
        </DropdownMenuItem>
        {group && !mine && !muted && message.authorId && (
          <DropdownMenuItem onClick={props.onMuteAuthor}>
            <BellOffIcon />
            <span className="truncate">Wycisz: {message.authorName}</span>
          </DropdownMenuItem>
        )}
        <DropdownMenuSeparator />
        {message.canRestore && (
          <DropdownMenuItem onClick={() => actions.restoreMessage(message.id)}>
            <Undo2Icon className="-scale-x-100" />
            Przywróć wiadomość
          </DropdownMenuItem>
        )}
        <DropdownMenuItem onClick={() => actions.hideForMe(ids)}>
          <Trash2Icon />
          Usuń u mnie
        </DropdownMenuItem>
        {message.canRetract && (
          <DropdownMenuItem variant="destructive" onClick={() => void actions.removeForAll(ids)}>
            <Trash2Icon />
            Usuń u wszystkich
          </DropdownMenuItem>
        )}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

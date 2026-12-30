import { CopyIcon, MessageCircleIcon, PhoneIcon } from 'lucide-react'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'

import { Button, buttonVariants } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { useCurrentUser } from '@/features/auth/api'
import { useChatActions } from '@/features/chat/api'
import { DOCK_MEDIA, openChatDock } from '@/features/chat/dock'
import { CHAT_PATH, CONVERSATION_PARAM } from '@/features/chat/notifications'
import { ApiError } from '@/lib/api'
import { telHref } from '@/lib/phone'
import type { TeamPerson } from '@/lib/types'
import { useMediaQuery } from '@/lib/use-media-query'
import { cn } from '@/lib/utils'

/**
 * Wiadomość w naszym czacie (bez konta i przy sobie samym jej nie ma) i telefon (bez numeru go nie ma). Na ekranie
 * dotykowym telefon dzwoni od razu, na komputerze pokazuje numer do skopiowania.
 */
export function ContactButtons({
  person,
  storeId,
  className,
}: {
  person: TeamPerson
  storeId: string
  className?: string
}) {
  const me = useCurrentUser()
  if (person.userId === me.id) return null
  return (
    <span className={cn('flex shrink-0 items-center gap-1', className)}>
      {person.userId && <MessageButton userId={person.userId} name={person.name} storeId={storeId} />}
      {person.phone && <PhoneButton phone={person.phone} name={person.name} />}
    </span>
  )
}

function MessageButton({ userId, name, storeId }: { userId: string; name: string; storeId: string }) {
  const { direct } = useChatActions()
  const wide = useMediaQuery(DOCK_MEDIA)
  const navigate = useNavigate()
  const write = () =>
    direct.mutate(
      { userId, storeId },
      {
        onSuccess: (conversation) =>
          wide
            ? openChatDock(conversation.id)
            : navigate(`${CHAT_PATH}?${CONVERSATION_PARAM}=${encodeURIComponent(conversation.id)}`),
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się otworzyć rozmowy'),
      },
    )
  return (
    <Button
      variant="outline"
      size="icon-lg"
      loading={direct.isPending}
      onClick={write}
      aria-label={`Napisz: ${name}`}
      title="Napisz wiadomość"
      className="rounded-full pointer-coarse:size-11"
    >
      <MessageCircleIcon />
    </Button>
  )
}

function PhoneButton({ phone, name }: { phone: string; name: string }) {
  const touch = useMediaQuery('(pointer: coarse)')
  const style = 'rounded-full pointer-coarse:size-11'
  if (touch) {
    return (
      <a
        href={telHref(phone)}
        aria-label={`Zadzwoń: ${name}`}
        className={cn(buttonVariants({ variant: 'outline', size: 'icon-lg' }), style)}
      >
        <PhoneIcon />
      </a>
    )
  }
  const copy = () =>
    navigator.clipboard.writeText(phone).then(
      () => toast.success('Skopiowano numer'),
      () => toast.error('Nie udało się skopiować numeru'),
    )
  return (
    <DropdownMenu>
      <DropdownMenuTrigger
        render={
          <Button variant="outline" size="icon-lg" aria-label={`Telefon: ${name}`} title={phone} className={style} />
        }
      >
        <PhoneIcon />
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end">
        <DropdownMenuGroup>
          <DropdownMenuLabel>
            <span className="block text-xs">{name}</span>
            <span className="block text-base font-semibold text-foreground tabular-nums">{phone}</span>
          </DropdownMenuLabel>
          <DropdownMenuItem onClick={() => void copy()}>
            <CopyIcon />
            Kopiuj numer
          </DropdownMenuItem>
          <DropdownMenuItem render={<a href={telHref(phone)} />}>
            <PhoneIcon />
            Zadzwoń z tego komputera
          </DropdownMenuItem>
        </DropdownMenuGroup>
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

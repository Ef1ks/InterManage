import { StoreIcon, UsersRoundIcon } from 'lucide-react'

import { UserAvatar } from '@/components/UserAvatar'
import type { ChatConversation } from '@/lib/types'
import { cn } from '@/lib/utils'

/** Zdjęcie drugiej osoby, logo grupy albo czatu sklepu, a bez logo ikona; `className` ustala wielkość (domyślnie 40 px). */
export function ConversationIcon({
  conversation,
  title,
  className = 'size-10',
  iconClassName = 'size-5',
}: {
  conversation: ChatConversation
  title: string
  className?: string
  iconClassName?: string
}) {
  if (conversation.kind === 'DIRECT') {
    // Inicjały z samego nazwiska: tytuł rozmowy ze sobą ma jeszcze „(Ty)”.
    return (
      <UserAvatar
        name={conversation.peer?.name ?? title}
        url={conversation.peer?.avatarUrl}
        className={cn('shrink-0 text-sm', className)}
      />
    )
  }
  if (conversation.kind === 'SYSTEM') {
    return <img src="/favicon.svg" alt="" className={cn('shrink-0 rounded-full object-cover', className)} />
  }
  if (conversation.logoUrl) {
    return (
      <img src={conversation.logoUrl} alt="" className={cn('shrink-0 rounded-full bg-muted object-cover', className)} />
    )
  }
  const Icon = conversation.kind === 'STORE' ? StoreIcon : UsersRoundIcon
  return (
    <span
      className={cn(
        'flex shrink-0 items-center justify-center rounded-full',
        conversation.kind === 'STORE'
          ? 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100'
          : 'bg-violet-200 text-violet-950 dark:bg-violet-900/70 dark:text-violet-100',
        className,
      )}
    >
      <Icon className={iconClassName} />
    </span>
  )
}

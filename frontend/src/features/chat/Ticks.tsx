import { CheckCheckIcon, CheckIcon } from 'lucide-react'

import type { ChatMessageStatus } from '@/lib/types'
import { cn } from '@/lib/utils'

/** Ptaszki przy mojej wiadomości jak w WhatsAppie: jeden wysłana, dwa szare doszła, dwa niebieskie wyświetlona. */
export function Ticks({ status, className }: { status: ChatMessageStatus; className?: string }) {
  if (status === 'SENT') return <CheckIcon aria-label="Wysłana" className={cn('size-4 shrink-0', className)} />
  return (
    <CheckCheckIcon
      aria-label={status === 'READ' ? 'Wyświetlona' : 'Dostarczona'}
      className={cn('size-4 shrink-0', status === 'READ' && 'text-chat-tick', className)}
    />
  )
}

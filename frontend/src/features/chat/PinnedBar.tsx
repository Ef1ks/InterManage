import { useState } from 'react'
import { PinIcon, XIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import type { ChatPin } from '@/lib/types'
import { cn } from '@/lib/utils'

import { untilLabel } from './format'
import { requestJump } from './jump'

/** Pasek przypiętych wiadomości pod nagłówkiem: klik przewija do wiadomości, a przy kilku pokazuje następną. */
export function PinnedBar({
  conversationId,
  pins,
  canPin,
  onUnpin,
}: {
  conversationId: string
  pins: ChatPin[]
  canPin: boolean
  onUnpin: (messageId: string) => void
}) {
  const [index, setIndex] = useState(0)
  if (pins.length === 0) return null
  const current = index % pins.length
  const pin = pins[current]
  return (
    <div className="flex items-center gap-2 border-b bg-card py-1 pr-2 pl-3">
      {pins.length > 1 && (
        <span aria-hidden className="flex h-8 w-1 flex-col gap-0.5">
          {pins.map((item, position) => (
            <span
              key={item.messageId}
              className={cn('flex-1 rounded-full', position === current ? 'bg-chat-accent' : 'bg-muted-foreground/35')}
            />
          ))}
        </span>
      )}
      <button
        type="button"
        onClick={() => {
          requestJump(conversationId, pin.messageId)
          setIndex((current + 1) % pins.length)
        }}
        title={`Przypięta ${untilLabel(pin.expiresAt)}${pin.pinnedByName ? ` przez: ${pin.pinnedByName}` : ''}`}
        className="flex min-w-0 flex-1 items-center gap-2 rounded-lg px-1.5 py-1.5 text-left text-sm hover:bg-muted"
      >
        <PinIcon aria-label="Przypięta wiadomość" className="size-4 shrink-0 text-muted-foreground" />
        <span className="min-w-0 truncate">
          {pin.authorName && <span className="font-medium">{pin.authorName.split(' ')[0]}: </span>}
          {pin.preview}
        </span>
      </button>
      {canPin && (
        <Button
          variant="ghost"
          size="icon-sm"
          aria-label="Odepnij wiadomość"
          title="Odepnij"
          onClick={() => onUnpin(pin.messageId)}
        >
          <XIcon />
        </Button>
      )}
    </div>
  )
}

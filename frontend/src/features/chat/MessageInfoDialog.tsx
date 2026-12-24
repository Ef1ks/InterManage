import { CheckCheckIcon, CheckIcon } from 'lucide-react'
import type { ReactNode } from 'react'

import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { UserAvatar } from '@/components/UserAvatar'
import type { ChatMessage, ChatPerson, ChatThread } from '@/lib/types'

import { dayLabel, messageTime } from './format'
import { receiptsOf } from './receipts'

/** Informacje o mojej wiadomości: kto wyświetlił, do kogo doszła, a do kogo jeszcze nie. */
export function MessageInfoDialog({
  message,
  thread,
  onClose,
}: {
  message: ChatMessage | null
  thread: ChatThread
  onClose: () => void
}) {
  const receipts = message ? receiptsOf(thread, message) : null
  return (
    <Dialog open={message !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-sm">
        {message && receipts && (
          <>
            <DialogHeader>
              <DialogTitle>Informacje o wiadomości</DialogTitle>
              <DialogDescription>
                Wysłana: {dayLabel(message.createdAt)}, {messageTime(message.createdAt)}
                {message.editedAt && ` · zmieniona o ${messageTime(message.editedAt)}`}
              </DialogDescription>
            </DialogHeader>
            <People
              title="Wyświetlona"
              icon={<CheckCheckIcon className="size-4 text-chat-tick" />}
              people={receipts.read}
              empty="Jeszcze nikt nie wyświetlił."
            />
            {receipts.delivered.length > 0 && (
              <People
                title="Dostarczona"
                icon={<CheckCheckIcon className="size-4 text-muted-foreground" />}
                people={receipts.delivered}
              />
            )}
            {receipts.waiting.length > 0 && (
              <People
                title="Jeszcze nie doszła"
                icon={<CheckIcon className="size-4 text-muted-foreground" />}
                people={receipts.waiting}
              />
            )}
            <p className="text-xs text-muted-foreground">
              Kto wyłączył potwierdzenia odczytu, zostaje przy „Dostarczona”, także po przeczytaniu.
            </p>
          </>
        )}
      </DialogContent>
    </Dialog>
  )
}

function People({
  title,
  icon,
  people,
  empty,
}: {
  title: string
  icon: ReactNode
  people: ChatPerson[]
  empty?: string
}) {
  return (
    <section>
      <h3 className="flex items-center gap-1.5 text-sm font-medium">
        {icon}
        {title}
        {people.length > 0 && <span className="text-muted-foreground tabular-nums">{people.length}</span>}
      </h3>
      {people.length === 0 ? (
        <p className="mt-1 text-sm text-muted-foreground">{empty}</p>
      ) : (
        <ul className="mt-1.5 max-h-56 overflow-y-auto">
          {people.map((person) => (
            <li key={person.id} className="flex items-center gap-2.5 py-1 text-sm">
              <UserAvatar name={person.name} url={person.avatarUrl} className="size-7 text-[0.65rem]" />
              <span className="min-w-0 truncate">{person.name}</span>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}

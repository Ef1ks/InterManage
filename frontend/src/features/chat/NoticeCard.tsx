import { ArrowRightIcon, CheckIcon, MonitorIcon, Undo2Icon } from 'lucide-react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { Button, buttonVariants } from '@/components/ui/button'
import { inStore } from '@/features/stores/current-store'
import type { ChatMessage, ChatNotice, ChatNoticeItem } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useFinishNotice } from './api'
import { showError } from './errors'
import { doneAtLabel } from './format'

/**
 * Wiadomość od aplikacji o sprawach do załatwienia: każda sprawa ma „Otwórz”, które prowadzi na jej stronę w sklepie,
 * którego dotyczy. Załatwiona zostaje, tylko z tym, kto i kiedy ją zrobił.
 */
export function NoticeCard({ message, notice }: { message: ChatMessage; notice: ChatNotice }) {
  const finish = useFinishNotice()
  const setDone = (done: boolean) =>
    finish.mutate(
      { messageId: message.id, done },
      {
        onSuccess: () => {
          if (!done) return
          toast.success('Oznaczono jako zrobione', {
            action: { label: 'Przywróć', onClick: () => setDone(false) },
          })
        },
        onError: showError('Nie udało się zapisać'),
      },
    )
  const single = notice.items.length === 1
  const actions = (!single && !notice.doneAt) || notice.canFinish || notice.canReopen
  return (
    <div className="flex w-104 max-w-full flex-col whitespace-normal">
      <p className={cn('pr-6 font-semibold', notice.doneAt && 'text-chat-meta')}>{notice.title}</p>
      <ul
        className={cn(
          'mt-1.5 divide-y divide-black/10 border-t border-black/10 dark:divide-white/12 dark:border-white/12',
          actions && 'border-b',
        )}
      >
        {notice.items.map((item) => (
          <NoticeRow key={item.id} item={item} storeId={notice.storeId} />
        ))}
      </ul>
      {notice.computerOnly && !notice.doneAt && (
        <p className="mt-2 flex items-center gap-1.5 text-xs text-chat-meta sm:hidden">
          <MonitorIcon aria-hidden className="size-3.5 shrink-0" />
          Załatwisz to na komputerze.
        </p>
      )}
      {actions && (
        <div className="mt-2 flex flex-wrap gap-2">
          {!single && !notice.doneAt && (
            <Link
              to={inStore(notice.url, notice.storeId)}
              className={buttonVariants({ variant: 'outline', size: 'sm' })}
            >
              Otwórz listę
            </Link>
          )}
          {notice.canFinish && (
            <Button variant="outline" size="sm" loading={finish.isPending} onClick={() => setDone(true)}>
              <CheckIcon />
              Oznacz jako zrobione
            </Button>
          )}
          {notice.canReopen && (
            <Button variant="ghost" size="sm" loading={finish.isPending} onClick={() => setDone(false)}>
              <Undo2Icon />
              Przywróć
            </Button>
          )}
        </div>
      )}
    </div>
  )
}

function NoticeRow({ item, storeId }: { item: ChatNoticeItem; storeId: string }) {
  return (
    <li className="flex items-start gap-3 py-2">
      <div className="min-w-0 flex-1">
        <p className={cn('font-medium', item.doneAt && 'text-chat-meta')}>{item.label}</p>
        {item.detail && !item.doneAt && (
          <p className="text-[0.82rem] whitespace-pre-line text-foreground/80">{item.detail}</p>
        )}
        {item.doneAt && (
          <p className="mt-1 inline-flex items-center gap-1 rounded-md bg-emerald-200 px-1.5 py-0.5 text-xs font-medium text-emerald-950 dark:bg-emerald-900 dark:text-emerald-50">
            <CheckIcon aria-hidden className="size-3.5 shrink-0" strokeWidth={2.5} />
            {item.doneBy ? `Zrobione: ${item.doneBy}` : 'Załatwione'}, {doneAtLabel(item.doneAt)}
          </p>
        )}
      </div>
      <Link
        to={inStore(item.url, storeId)}
        aria-label={`Otwórz: ${item.label}`}
        className={cn(buttonVariants({ variant: item.doneAt ? 'ghost' : 'default', size: 'sm' }), 'shrink-0')}
      >
        Otwórz
        {!item.doneAt && <ArrowRightIcon />}
      </Link>
    </li>
  )
}

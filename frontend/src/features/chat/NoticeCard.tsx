import { ArrowRightIcon, CheckIcon, MonitorIcon, RotateCwIcon, Undo2Icon } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { Spinner } from '@/components/Spinner'
import { Button, buttonVariants } from '@/components/ui/button'
import { inStore } from '@/features/stores/current-store'
import type { ChatMessage, ChatNotice, ChatNoticeItem, ChatNoticeRetry } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useFinishNotice, useRetryNotice } from './api'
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
      {notice.computerOnly && !notice.doneAt && !notice.items.some((item) => item.retry || item.progress) && (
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

/** Ponowienie makra; gdy trzeba coś najpierw sprawdzić w Mercalys, pytanie rozwija się w tym samym miejscu. */
function RetryButton({ retry, label, storeId }: { retry: ChatNoticeRetry; label: string; storeId: string }) {
  const run = useRetryNotice()
  const [asking, setAsking] = useState(false)
  const start = () =>
    run.mutate(
      { storeId, path: retry.path },
      {
        onSuccess: () => toast.success('Makro zlecone na komputer sklepu', { description: label }),
        onError: showError('Nie udało się ponowić makra'),
        onSettled: () => setAsking(false),
      },
    )
  if (asking) {
    return (
      <div className="mt-2 grid gap-2 rounded-lg bg-amber-200 p-2.5 text-amber-950 dark:bg-amber-900 dark:text-amber-50">
        <p className="text-[0.82rem]">{retry.confirm}</p>
        <div className="flex flex-wrap gap-2">
          <Button size="sm" loading={run.isPending} onClick={start}>
            Tak, ponów
          </Button>
          <Button size="sm" variant="outline" disabled={run.isPending} onClick={() => setAsking(false)}>
            Anuluj
          </Button>
        </div>
      </div>
    )
  }
  return (
    <Button
      size="sm"
      className="mt-2"
      loading={run.isPending}
      aria-label={`${retry.label}: ${label}`}
      onClick={() => (retry.confirm ? setAsking(true) : start())}
    >
      <RotateCwIcon />
      {retry.label}
    </Button>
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
        {item.progress && !item.doneAt && (
          <p className="mt-1.5 flex items-center gap-1.5 text-xs font-medium">
            <Spinner className="size-3.5 shrink-0" />
            {item.progress}
          </p>
        )}
        {item.retry && !item.doneAt && <RetryButton retry={item.retry} label={item.label} storeId={storeId} />}
      </div>
      <Link
        to={inStore(item.url, storeId)}
        aria-label={`Otwórz: ${item.label}`}
        className={cn(
          buttonVariants({
            variant: item.doneAt ? 'ghost' : item.retry || item.progress ? 'outline' : 'default',
            size: 'sm',
          }),
          'shrink-0',
        )}
      >
        Otwórz
        {!item.doneAt && <ArrowRightIcon />}
      </Link>
    </li>
  )
}

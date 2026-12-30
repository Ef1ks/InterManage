import { useMutation } from '@tanstack/react-query'
import { CircleAlertIcon, CircleCheckIcon, LoaderCircleIcon } from 'lucide-react'
import { useState } from 'react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { ApiError, api } from '@/lib/api'
import { cn } from '@/lib/utils'

/** Jak długo po zleceniu karta artykułu pokazuje jego wynik; potem zostaje tylko w historii. */
const SHOWN_MS = 24 * 60 * 60 * 1000

export type ArticleOrder = {
  id: string
  status: 'LINKING' | 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED'
  failure: string | null
  queuePosition: number | null
  computer: string | null
}

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

/**
 * Stan zlecenia na komputer sklepu pod kafelkami cen albo przy kodzie PLU na karcie artykułu: w kolejce z „Anuluj”, w trakcie,
 * gotowe, a przy błędzie powód i „Ponów”. `actions`: zlecenie jest tylko tego artykułu i osoba może je zmieniać.
 */
export function ArticleOrderState({
  storeId,
  tool,
  order,
  createdAt,
  label,
  done,
  note,
  actions,
}: {
  storeId: string
  tool: 'promotion-requests' | 'plu-codes'
  order: ArticleOrder
  createdAt: string
  /** Co się zmienia, np. „Cena 5,99 zł”. */
  label: string
  /** Napis po udanym makrze. */
  done: string
  note?: string | null
  actions: boolean
}) {
  // Chwila otwarcia karty: wynik starszy niż doba już się nie pokazuje.
  const [openedAt] = useState(() => Date.now())
  const path = `/stores/${storeId}/${tool}/${order.id}`
  const step = useMutation({
    mutationFn: (action: 'retry' | 'cancel' | 'restore') => api<unknown>(`${path}/${action}`, { method: 'POST' }),
    onSuccess: (_, action) => {
      if (action === 'cancel') {
        toast.success('Anulowano zmianę', {
          description: label,
          action: { label: 'Przywróć', onClick: () => step.mutate('restore') },
        })
      }
    },
    onError: showError,
  })
  const waiting = order.status === 'WAITING' || order.status === 'LINKING'
  const working = waiting || order.status === 'RUNNING'
  const failed = order.status === 'FAILED'
  if (order.status === 'CANCELLED' || (!working && openedAt - Date.parse(createdAt) > SHOWN_MS)) return null
  const Icon = working ? LoaderCircleIcon : failed ? CircleAlertIcon : CircleCheckIcon

  return (
    <div
      role="status"
      className={cn(
        'mt-1.5 grid gap-1 rounded-md px-2 py-1.5 text-xs font-normal',
        working && 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100',
        failed && 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100',
        order.status === 'DONE' && 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
      )}
    >
      <p className="flex items-start gap-1.5">
        <Icon aria-hidden className={cn('mt-px size-3.5 shrink-0', working && 'animate-spin')} />
        <span className="min-w-0 break-words">
          {waiting
            ? `${label}: czeka na komputer sklepu${order.queuePosition ? ` (${order.queuePosition}. w kolejce)` : ''}`
            : order.status === 'RUNNING'
              ? `${label}: zmienia ${order.computer ?? 'komputer sklepu'}`
              : failed
                ? `${label}: nie zmieniono. ${order.failure ?? ''}`
                : done}
          {note && <span className="block">{note}</span>}
        </span>
      </p>
      {actions && (waiting || failed) && (
        <div className="flex flex-wrap gap-1.5">
          {failed && (
            <Button size="xs" loading={step.isPending} onClick={() => step.mutate('retry')}>
              Ponów
            </Button>
          )}
          <Button size="xs" variant="outline" disabled={step.isPending} onClick={() => step.mutate('cancel')}>
            Anuluj
          </Button>
        </div>
      )}
    </div>
  )
}

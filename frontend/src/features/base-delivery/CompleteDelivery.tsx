import { CheckCheckIcon, Undo2Icon } from 'lucide-react'
import type { ComponentProps } from 'react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { useCan } from '@/features/auth/api'
import { ApiError } from '@/lib/api'
import type { BaseDelivery, BaseDeliverySummary } from '@/lib/types'

import { useCompleteBaseDelivery } from './api'

type Completable = Pick<BaseDelivery | BaseDeliverySummary, 'id' | 'number' | 'completedAt' | 'completedBy'>

type Props = {
  storeId: string
  delivery: Completable
  disabled?: boolean
  size?: ComponentProps<typeof Button>['size']
  variant?: ComponentProps<typeof Button>['variant']
}

/**
 * „Oznacz jako zakończoną”: bon wprowadzono i zamknięto w Mercalys poza makrem, więc przestaje czekać. Tego, co
 * zamknęło makro, cofnąć się nie da, więc przycisku wtedy nie ma.
 */
export function CompleteDeliveryButton({ storeId, delivery, disabled, size, variant = 'outline' }: Props) {
  const canEdit = useCan('BASE_DELIVERY', 'EDIT')
  const change = useCompleteBaseDelivery(storeId)
  if (!canEdit || (delivery.completedAt && !delivery.completedBy)) return null

  const set = (completed: boolean) =>
    change.mutate(
      { id: delivery.id, completed },
      {
        onSuccess: () =>
          completed
            ? toast.success(`Dostawa ${delivery.number} oznaczona jako zakończona`, {
                action: { label: 'Cofnij', onClick: () => set(false) },
              })
            : toast(`Dostawa ${delivery.number} znowu czeka na zakończenie`),
        onError: (error) =>
          toast.error(error instanceof ApiError ? error.message : 'Nie udało się zmienić oznaczenia dostawy'),
      },
    )

  return (
    <Button
      size={size}
      variant={variant}
      disabled={disabled}
      loading={change.isPending}
      onClick={() => set(!delivery.completedAt)}
    >
      {delivery.completedAt ? <Undo2Icon /> : <CheckCheckIcon />}
      {delivery.completedAt ? 'Cofnij zakończenie' : 'Oznacz jako zakończoną'}
    </Button>
  )
}

/** Informacja w oknach makr, że dostawa jest już zakończona i przez kogo. */
export function CompletedNote({ delivery }: { delivery: Completable }) {
  if (!delivery.completedAt) return null
  const when = new Date(delivery.completedAt).toLocaleString('pl-PL', {
    day: 'numeric',
    month: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  })
  return (
    <p className="rounded-lg bg-emerald-200 px-3 py-2 text-sm font-medium text-emerald-950 dark:bg-emerald-900 dark:text-emerald-50">
      {delivery.completedBy
        ? `Dostawa oznaczona jako zakończona: ${delivery.completedBy}, ${when}`
        : `Dostawa zakończona w Mercalys przez makro, ${when}`}
    </p>
  )
}

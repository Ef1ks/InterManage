import { useState } from 'react'
import { CalendarCogIcon, Trash2Icon } from 'lucide-react'
import { toast } from 'sonner'

import { DateField } from '@/components/form'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from '@/components/ui/dialog'
import { restoreDeliveryDay, useAddDeliveryDay, useDeleteDeliveryDay } from '@/features/produce-orders/api'
import { errorText, isRegularDeliveryDay } from '@/features/produce-orders/format'
import { addDays, formatShortDate, todayIso } from '@/lib/dates'
import type { ProduceDeliveryDay } from '@/lib/types'
import { cn } from '@/lib/utils'

/** Wyjątki od dostaw we wtorek, czwartek i sobotę: przed świętami warzywa przyjeżdżają w inne dni. */
export function DeliveryDaysDialog({
  storeId,
  exceptions,
  canEdit,
}: {
  storeId: string
  exceptions: ProduceDeliveryDay[]
  canEdit: boolean
}) {
  const add = useAddDeliveryDay(storeId)
  const remove = useDeleteDeliveryDay(storeId)
  const [day, setDay] = useState('')
  const today = todayIso()
  const upcoming = exceptions.filter((exception) => exception.day >= today)
  const taken = upcoming.some((exception) => exception.day === day)

  const onAdd = () =>
    add.mutate(day, {
      onSuccess: (added) => {
        setDay('')
        toast.success(`${formatShortDate(added.day)}: ${added.delivers ? 'będzie dostawa' : 'nie ma dostawy'}`)
      },
      onError: (error) => toast.error(errorText(error, 'Nie udało się zapisać dnia dostawy')),
    })

  const onRemove = (exception: ProduceDeliveryDay) =>
    remove.mutate(exception.id, {
      onSuccess: () =>
        toast.success(`Usunięto wyjątek: ${formatShortDate(exception.day)}`, {
          action: {
            label: 'Przywróć',
            onClick: () =>
              void restoreDeliveryDay(storeId, exception.id).catch((error: unknown) =>
                toast.error(errorText(error, 'Nie udało się przywrócić dnia dostawy')),
              ),
          },
        }),
      onError: (error) => toast.error(errorText(error, 'Nie udało się usunąć dnia dostawy')),
    })

  return (
    <Dialog onOpenChange={() => setDay('')}>
      <div className="flex flex-wrap items-center gap-x-3 gap-y-2 text-sm">
        <span className="text-muted-foreground">
          Dostawy: wtorek, czwartek i sobota
          {upcoming.length > 0 &&
            `, a poza tym ${upcoming.map((exception) => `${formatShortDate(exception.day)} ${exception.delivers ? 'też' : 'nie'}`).join(', ')}`}
          .
        </span>
        <DialogTrigger render={<Button variant="outline" size="sm" />}>
          <CalendarCogIcon />
          Wyjątki
        </DialogTrigger>
      </div>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Dni dostaw warzyw</DialogTitle>
          <DialogDescription>
            Warzywa przyjeżdżają we wtorek, czwartek i sobotę, bez świąt. Dodaj dzień, w którym będzie inaczej.
          </DialogDescription>
        </DialogHeader>
        {upcoming.length === 0 ? (
          <p className="text-sm text-muted-foreground">Nie ma żadnych wyjątków.</p>
        ) : (
          <ul className="divide-y text-sm">
            {upcoming.map((exception) => (
              <li key={exception.id} className="flex items-center gap-3 py-1.5">
                <span className="font-medium tabular-nums">{formatShortDate(exception.day)}</span>
                <span
                  className={cn(
                    'rounded-md px-1.5 text-xs font-medium',
                    exception.delivers
                      ? 'bg-emerald-300 text-emerald-950 dark:bg-emerald-500/35 dark:text-emerald-50'
                      : 'bg-red-300 text-red-950 dark:bg-red-500/35 dark:text-red-50',
                  )}
                >
                  {exception.delivers ? 'dodatkowa dostawa' : 'nie ma dostawy'}
                </span>
                {canEdit && (
                  <Button
                    variant="ghost"
                    size="icon-sm"
                    className="ml-auto"
                    aria-label={`Usuń wyjątek ${formatShortDate(exception.day)}`}
                    disabled={remove.isPending}
                    onClick={() => onRemove(exception)}
                  >
                    <Trash2Icon />
                  </Button>
                )}
              </li>
            ))}
          </ul>
        )}
        {canEdit && (
          <div className="grid gap-3">
            <DateField label="Dzień" value={day} onChange={setDay} min={today} max={addDays(today, 365)} />
            <Button disabled={!day || taken || add.isPending} onClick={onAdd}>
              {!day
                ? 'Wybierz dzień'
                : taken
                  ? 'Ten dzień już jest na liście'
                  : isRegularDeliveryDay(day)
                    ? `Bez dostawy: ${formatShortDate(day)}`
                    : `Dodatkowa dostawa: ${formatShortDate(day)}`}
            </Button>
          </div>
        )}
      </DialogContent>
    </Dialog>
  )
}

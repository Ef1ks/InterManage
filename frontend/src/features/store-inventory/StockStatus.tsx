import { useState } from 'react'
import { LockIcon, TriangleAlertIcon } from 'lucide-react'
import { toast } from 'sonner'

import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog'
import { Button } from '@/components/ui/button'
import { useCan } from '@/features/auth/api'
import { formatDocumentDate } from '@/features/documents/format'
import { ApiError } from '@/lib/api'
import type { InventoryDetails } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useFreezeStocks } from './api'

/** Z jakiego raportu są stany w porównaniu i czy jeszcze się zmienią; do tego listy, których brakuje w różnicach. */
export function StockStatus({ storeId, details }: { storeId: string; details: InventoryDetails }) {
  const { inventory, stockReportAt, files } = details
  const canEdit = useCan('INVENTORY_COUNT', 'EDIT')
  const freeze = useFreezeStocks(storeId, inventory.id)
  const [asking, setAsking] = useState(false)
  const waiting = files.filter((file) => file.status === 'WAITING').length
  const day = formatDocumentDate(inventory.stockDate)
  const report = stockReportAt ? formatDocumentDate(stockReportAt) : ''
  const frozen = inventory.stockFrozenAt !== null
  const otherDay = frozen && inventory.stockFrozenAt?.slice(0, 10) !== inventory.stockDate
  const calm = frozen && !otherDay

  const confirm = () => {
    setAsking(false)
    freeze.mutate(undefined, {
      onSuccess: () => toast.success(`Stany zatrzymane z ${report}`),
      onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Brak połączenia z serwerem'),
    })
  }

  return (
    <div className="grid gap-2">
      <div
        className={cn(
          'flex flex-wrap items-center gap-x-3 gap-y-2 rounded-lg px-3 py-2.5 text-sm',
          calm ? 'bg-muted' : 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
        )}
      >
        {calm ? (
          <LockIcon aria-hidden className="size-4 shrink-0" />
        ) : (
          <TriangleAlertIcon aria-hidden className="size-4 shrink-0" />
        )}
        <p className="min-w-0 flex-1 basis-60 tabular-nums">
          {!stockReportAt ? (
            <>
              <strong className="font-semibold">Sklep nie ma jeszcze stanów.</strong> Wgraj raport kartoteki w Imporcie
              danych.
            </>
          ) : calm ? (
            <>
              <strong className="font-semibold">Stany zatrzymane z {report}.</strong> Nowsze raporty nie zmieniają
              różnic.
            </>
          ) : frozen ? (
            <>
              <strong className="font-semibold">Stany zatrzymane z {report}.</strong> To nie jest wybrany dzień ({day}),
              więc różnice mogą zawierać sprzedaż i dostawy.
            </>
          ) : inventory.closedAt ? (
            <>
              <strong className="font-semibold">Stany z ostatniego raportu, {report}.</strong> Ta inwentura skończyła
              się przed zatrzymywaniem stanów, więc różnice nie są pewne.
            </>
          ) : (
            <>
              <strong className="font-semibold">Stany tymczasowe z {report}.</strong> Zatrzymają się same na pierwszym
              raporcie z {day}.
            </>
          )}
        </p>
        {!frozen && !inventory.closedAt && stockReportAt && canEdit && (
          <Button size="sm" variant="outline" loading={freeze.isPending} onClick={() => setAsking(true)}>
            Zatrzymaj na obecnych
          </Button>
        )}
      </div>
      {waiting > 0 && (
        <p className="text-sm font-medium text-amber-900 tabular-nums dark:text-amber-200">
          Niewgranych list: {waiting}. Nie ma ich w różnicach, więc braki mogą być za duże.
        </p>
      )}
      <AlertDialog open={asking} onOpenChange={setAsking}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Zatrzymać stany z {report}?</AlertDialogTitle>
            <AlertDialogDescription>
              Raport z {day} już ich nie zmieni. Różnice będą liczone od obecnych stanów.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Anuluj</AlertDialogCancel>
            <AlertDialogAction onClick={confirm}>Zatrzymaj</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  )
}

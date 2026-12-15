import { useRef } from 'react'
import { FileSpreadsheetIcon, Trash2Icon } from 'lucide-react'
import { toast } from 'sonner'

import { ReportFreshness } from '@/components/ReportFreshness'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { formatQuantity } from '@/features/documents/format'
import {
  useImportPlacedOrders,
  usePlacedOrders,
  useRemovePlacedOrders,
  useRestorePlacedOrders,
} from '@/features/sales/api'
import { formatRange } from '@/features/sales/periods'
import { ApiError } from '@/lib/api'
import type { PlacedOrderImport } from '@/lib/types'

const showError = (fallback: string) => (error: unknown) => {
  const rows = error instanceof ApiError ? error.problem.rowErrors : undefined
  toast.error(error instanceof ApiError ? error.message : fallback, {
    description: Array.isArray(rows) && rows.length > 0 ? rows.slice(0, 3).join(' ') : undefined,
  })
}

/** Wgrane zamówienia z Mercalys, z którymi raport porównuje zerówki. Nowy plik zastępuje poprzedni. */
export function PlacedOrdersCard({ storeId }: { storeId: string }) {
  const input = useRef<HTMLInputElement>(null)
  const orders = usePlacedOrders(storeId)
  const upload = useImportPlacedOrders(storeId)
  const remove = useRemovePlacedOrders(storeId)
  const restore = useRestorePlacedOrders(storeId)
  const current = orders.data

  const removeOrders = (removed: PlacedOrderImport) =>
    remove.mutate(removed.id, {
      onError: showError('Nie udało się usunąć zamówień'),
      onSuccess: () =>
        toast.success('Usunięto wgrane zamówienia', {
          action: {
            label: 'Przywróć',
            onClick: () => restore.mutate(removed.id, { onError: showError('Nie udało się przywrócić zamówień') }),
          },
        }),
    })

  return (
    <Card className="mb-4 flex-row flex-wrap items-center justify-between gap-3 p-4">
      <div className="min-w-0 flex-1 basis-72">
        <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
          <h3 className="text-sm font-medium">Złożone zamówienia</h3>
          {current && <ReportFreshness generatedAt={current.reportGeneratedAt} />}
        </div>
        <p className="mt-1 text-sm text-pretty text-muted-foreground">
          {current
            ? `Zamówienia z ${formatRange({ from: current.periodFrom, to: current.periodTo })}, ${formatQuantity(current.lineCount)} art.${current.importedBy ? `, wgrał(a) ${current.importedBy}` : ''}.`
            : orders.isError
              ? 'Nie udało się sprawdzić wgranych zamówień.'
              : 'Wgraj z Mercalys zestawienie Wejścia/Wyjścia z ruchem „Zamówienie”, żeby zobaczyć, które zerówki nie są jeszcze zamówione.'}
        </p>
      </div>
      <div className="flex flex-wrap gap-2">
        {current && (
          <Button variant="ghost" size="lg" loading={remove.isPending} onClick={() => removeOrders(current)}>
            <Trash2Icon />
            Usuń
          </Button>
        )}
        <Button variant="outline" size="lg" loading={upload.isPending} onClick={() => input.current?.click()}>
          <FileSpreadsheetIcon />
          {current ? 'Wgraj nowe' : 'Wgraj zamówienia'}
        </Button>
        <input
          ref={input}
          type="file"
          accept=".xlsx,.xlsm"
          hidden
          aria-label="Plik Excela z zamówieniami"
          onChange={(event) => {
            const file = event.target.files?.[0]
            // Ten sam plik wybrany drugi raz też ma uruchomić import.
            event.target.value = ''
            if (!file) return
            upload.mutate(file, {
              onError: showError('Nie udało się wgrać zamówień'),
              onSuccess: (created) => toast.success(`Wgrano zamówienia: ${formatQuantity(created.lineCount)} art.`),
            })
          }}
        />
      </div>
    </Card>
  )
}

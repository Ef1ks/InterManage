import { useState } from 'react'
import { toast } from 'sonner'

import { SelectField, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { formatNumber, parseQuantity, quantityText } from '@/features/assistant/quantity'
import { ApiError } from '@/lib/api'
import type { SupplierReturnDetails, SupplierReturnInvoice, SupplierReturnPosition } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useSupplierReturnActions, useSupplierReturnPositions } from './api'

const price = new Intl.NumberFormat('pl-PL', { minimumFractionDigits: 2, maximumFractionDigits: 4 })
const NONE = 'none'

/**
 * Pozycje korekty z KSeF i artykuły zwrotu, do których trafiają. Po kodzie łączą się same; tu łączy się te, przy których
 * dostawca podał inny kod albo żadnego, z ilością, gdy faktura liczy w innej jednostce. Każda zmiana zapisuje się od razu.
 */
export function PositionsDialog({
  storeId,
  details,
  invoice,
  onClose,
}: {
  storeId: string
  details: SupplierReturnDetails
  invoice: SupplierReturnInvoice | null
  onClose: () => void
}) {
  const positions = useSupplierReturnPositions(storeId, details.summary.id, invoice?.id ?? null)
  return (
    <Dialog open={invoice !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-3xl">
        <DialogHeader>
          <DialogTitle>Pozycje korekty {invoice?.invoiceNumber}</DialogTitle>
          <DialogDescription>
            Wybierz artykuł zwrotu przy pozycji, której kod się nie zgadza. Ilość zmień, gdy faktura liczy inaczej niż
            sklep, np. w kartonach.
          </DialogDescription>
        </DialogHeader>
        {positions.isPending ? (
          <LoadingPanel className="h-48 rounded-xl" />
        ) : positions.isError ? (
          <div className="grid justify-items-start gap-3">
            <p className="text-sm text-destructive">
              {positions.error instanceof ApiError ? positions.error.message : 'Nie udało się wczytać pozycji korekty.'}
            </p>
            <Button variant="outline" size="sm" onClick={() => void positions.refetch()}>
              Spróbuj ponownie
            </Button>
          </div>
        ) : positions.data.length === 0 ? (
          <p className="py-6 text-center text-sm text-muted-foreground">
            Ta korekta nie zmienia ilości żadnej pozycji.
          </p>
        ) : (
          <ul className="max-h-[60vh] divide-y overflow-y-auto rounded-lg border" data-drag-select="off">
            {invoice &&
              positions.data.map((position) => (
                <PositionRow
                  // Zapis zmienia połączenie, więc pola biorą nowe wartości z serwera.
                  key={`${position.key}|${position.lineId}|${position.linkedQuantity}`}
                  storeId={storeId}
                  details={details}
                  invoiceId={invoice.id}
                  position={position}
                />
              ))}
          </ul>
        )}
        <div className="flex justify-end">
          <Button onClick={onClose}>Gotowe</Button>
        </div>
      </DialogContent>
    </Dialog>
  )
}

function PositionRow({
  storeId,
  details,
  invoiceId,
  position,
}: {
  storeId: string
  details: SupplierReturnDetails
  invoiceId: string
  position: SupplierReturnPosition
}) {
  const actions = useSupplierReturnActions(storeId)
  const saved = position.linkedQuantity ?? (position.quantity !== null ? Math.max(position.quantity, 0) : null)
  const [lineId, setLineId] = useState(position.lineId ?? '')
  const [text, setText] = useState(quantityText(saved))
  const [error, setError] = useState<string>()
  const articles = details.lines
    .map((line, row) => ({ ...line, name: details.items.rows[row]?.name ?? '' }))
    .filter((line) => line.quantity > 0)
  const priceOnly = position.quantity === 0 && !position.manual

  const save = (nextLine: string, nextText: string) => {
    if (!nextLine) {
      // Pozycja bez kodu dopiero dostała ilość: czeka na wybór artykułu.
      if (!position.manual) return
    }
    const quantity = parseQuantity(nextText)
    if (nextLine && quantity === null) {
      setError(position.quantity ? 'Podaj ilość większą od zera' : 'Wpisz ilość z korekty')
      return
    }
    setError(undefined)
    actions.linkPosition.mutate(
      {
        id: details.summary.id,
        invoiceId,
        key: position.key,
        lineId: nextLine || null,
        quantity: quantity === position.quantity ? null : quantity,
      },
      {
        onError: (failure) => {
          setLineId(position.lineId ?? '')
          setText(quantityText(saved))
          toast.error(failure instanceof ApiError ? failure.message : 'Nie udało się połączyć pozycji')
        },
      },
    )
  }

  return (
    <li className="grid gap-3 px-3 py-3 sm:grid-cols-[minmax(0,1fr)_minmax(0,1fr)_7rem] sm:items-start">
      <div className="grid gap-0.5 text-sm">
        <span className="font-medium">{position.name}</span>
        <span className="text-xs text-muted-foreground tabular-nums">
          {[
            position.code ?? 'bez kodu',
            position.quantity === null
              ? 'bez ilości na fakturze'
              : priceOnly
                ? 'zmiana samej ceny'
                : position.quantity < 0
                  ? `dołożono ${formatNumber(-position.quantity)}`
                  : `zwrot ${formatNumber(position.quantity)}`,
            position.price != null && `${price.format(position.price)} zł`,
          ]
            .filter(Boolean)
            .join(' · ')}
        </span>
        <span
          className={cn(
            'text-xs',
            position.lineId ? 'text-emerald-800 dark:text-emerald-300' : 'text-amber-800 dark:text-amber-300',
          )}
        >
          {position.manual ? 'Połączona ręcznie' : position.lineId ? 'Połączona po kodzie' : 'Nie ma jej w zwrocie'}
        </span>
      </div>
      <SelectField
        label="Artykuł zwrotu"
        disabled={actions.linkPosition.isPending}
        value={lineId}
        options={[
          ...(position.manual ? [{ value: NONE, label: 'Rozłącz' }] : []),
          ...articles.map((line) => ({ value: line.id, label: `${line.name} (${formatNumber(line.quantity)})` })),
        ]}
        onChange={(value) => {
          const next = value === NONE ? '' : value
          if (next === lineId) return
          setLineId(next)
          save(next, text)
        }}
      />
      <TextField
        label="Ilość"
        inputMode="decimal"
        autoComplete="off"
        disabled={actions.linkPosition.isPending}
        error={error}
        value={text}
        onChange={(event) => setText(event.target.value)}
        onKeyDown={(event) => event.key === 'Enter' && event.currentTarget.blur()}
        onBlur={() => parseQuantity(text) !== parseQuantity(quantityText(saved)) && save(lineId, text)}
      />
    </li>
  )
}

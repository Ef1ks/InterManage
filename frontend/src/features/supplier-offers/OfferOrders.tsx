import { ArrowLeftIcon, FileSpreadsheetIcon, Trash2Icon } from 'lucide-react'
import { toast } from 'sonner'

import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { formatDocumentDate, formatMoney, formatPrice, formatQuantity } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import {
  useDeleteOfferOrders,
  useOfferOrder,
  useOfferOrderFile,
  useOfferOrders,
  useRestoreOfferOrder,
  type OfferOrderLine,
} from '@/features/supplier-offers/api'
import { offerDate, positionsWord } from '@/features/supplier-offers/format'
import { ApiError } from '@/lib/api'

const failed = (fallback: string) => (error: unknown) =>
  toast.error(error instanceof ApiError ? error.message : fallback)

/** Historia zamówień u hurtowni; otwarte zamówienie pokazuje dostawę i sprzedaż każdej pozycji. */
export function OfferOrders({
  storeId,
  orderId,
  onOpen,
}: {
  storeId: string
  orderId: string | null
  onOpen: (id: string | null) => void
}) {
  return orderId ? (
    <OrderDetails storeId={storeId} orderId={orderId} onBack={() => onOpen(null)} />
  ) : (
    <OrderList storeId={storeId} onOpen={onOpen} />
  )
}

function OrderList({ storeId, onOpen }: { storeId: string; onOpen: (id: string) => void }) {
  const orders = useOfferOrders(storeId)
  if (orders.isError) {
    return (
      <FullPageMessage
        title="Nie udało się wczytać historii"
        action={{ label: 'Spróbuj ponownie', onClick: () => orders.refetch() }}
        inline
      />
    )
  }
  if (orders.isPending) return <LoadingPanel className="h-72 rounded-xl" />
  if (orders.data.length === 0) {
    return (
      <Card className="items-center gap-2 px-6 py-12 text-center">
        <p className="font-medium">Nie ma jeszcze zamówień</p>
        <p className="max-w-md text-sm text-muted-foreground">
          Gdy wyślesz zamówienie do hurtowni, kliknij w koszyku „Zamówienie złożone”. Trafi tutaj i pokaże, jak się
          sprzedaje.
        </p>
      </Card>
    )
  }
  return (
    <Card className="py-0">
      <Table>
        <TableHeader>
          <TableRow className="hover:bg-transparent">
            <TableHead className="pl-4">Złożone</TableHead>
            <TableHead>Hurtownia</TableHead>
            <TableHead>Kto</TableHead>
            <TableHead className="text-right">Pozycje</TableHead>
            <TableHead className="text-right">Netto zł</TableHead>
            <TableHead className="pr-4 text-right">Brutto zł</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {orders.data.map((order) => (
            <TableRow key={order.id} className="cursor-pointer" onClick={() => onOpen(order.id)}>
              <TableCell className="pl-4">
                <button
                  type="button"
                  className="rounded-sm font-medium tabular-nums underline-offset-4 outline-none hover:underline focus-visible:ring-3 focus-visible:ring-ring/50"
                  onClick={(event) => {
                    event.stopPropagation()
                    onOpen(order.id)
                  }}
                >
                  {offerDate.format(new Date(order.orderedAt))}
                </button>
              </TableCell>
              <TableCell>{order.senderName}</TableCell>
              <TableCell className="text-muted-foreground">{order.orderedByName ?? '—'}</TableCell>
              <TableCell className="text-right tabular-nums">{order.lineCount}</TableCell>
              <TableCell className="text-right font-medium tabular-nums">{formatMoney(order.netTotal)}</TableCell>
              <TableCell className="pr-4 text-right tabular-nums">{formatMoney(order.grossTotal)}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Card>
  )
}

function OrderDetails({ storeId, orderId, onBack }: { storeId: string; orderId: string; onBack: () => void }) {
  const query = useOfferOrder(storeId, orderId)
  const file = useOfferOrderFile(storeId)
  const remove = useDeleteOfferOrders(storeId)
  const restore = useRestoreOfferOrder(storeId)

  const back = (
    <Button variant="ghost" className="-ml-2.5" onClick={onBack}>
      <ArrowLeftIcon />
      Wszystkie zamówienia
    </Button>
  )
  if (query.isError) {
    return (
      <>
        {back}
        <FullPageMessage
          title="Nie udało się wczytać zamówienia"
          action={{ label: 'Spróbuj ponownie', onClick: () => query.refetch() }}
          inline
        />
      </>
    )
  }
  if (query.isPending) return <LoadingPanel className="h-96 rounded-xl" />
  const { order, lines, deliveredLines, soldGross, soldMargin } = query.data

  const onDelete = () =>
    remove.mutate([orderId], {
      onSuccess: () => {
        onBack()
        toast.success('Usunięto zamówienie z historii', {
          action: {
            label: 'Przywróć',
            onClick: () => restore.mutate(orderId, { onError: failed('Nie udało się przywrócić zamówienia.') }),
          },
        })
      },
      onError: failed('Nie udało się usunąć zamówienia.'),
    })

  return (
    <>
      {back}
      <div className="mt-2 mb-4 flex flex-wrap items-end gap-x-6 gap-y-3">
        <div className="min-w-0">
          <h2 className="text-xl font-semibold">{order.senderName}</h2>
          <p className="text-sm text-muted-foreground tabular-nums">
            {[
              offerDate.format(new Date(order.orderedAt)),
              order.orderedByName,
              `${order.lineCount} ${positionsWord(order.lineCount)}`,
              `${formatMoney(order.netTotal)} zł netto`,
            ]
              .filter(Boolean)
              .join(' · ')}
          </p>
        </div>
        <div className="ml-auto flex gap-2">
          <Button variant="ghost" loading={remove.isPending} onClick={onDelete}>
            <Trash2Icon />
            Usuń
          </Button>
          <Button
            variant="outline"
            loading={file.isPending}
            onClick={() => file.mutate(orderId, { onError: failed('Nie udało się zrobić pliku Excel.') })}
          >
            <FileSpreadsheetIcon />
            Excel
          </Button>
        </div>
      </div>
      <p className="mb-3 text-sm tabular-nums">
        {deliveredLines === 0 ? (
          'Żadna pozycja nie jest jeszcze przyjęta na dokumencie PZ. Sprzedaż liczymy od dnia dostawy.'
        ) : (
          <>
            Przyjęte {deliveredLines} z {lines.length}. Od dostawy sprzedaż{' '}
            <strong className="font-semibold">{formatMoney(soldGross)} zł</strong> brutto, marża{' '}
            <strong className="font-semibold">{formatMoney(soldMargin)} zł</strong>.
          </>
        )}
      </p>
      <Card className="py-0">
        <Table>
          <TableHeader>
            <TableRow className="hover:bg-transparent">
              <TableHead className="pl-4">Towar</TableHead>
              <TableHead className="text-right">Zamówione</TableHead>
              <TableHead className="text-right">Cena netto zł</TableHead>
              <TableHead>Dostawa</TableHead>
              <TableHead className="text-right">Sprzedane</TableHead>
              <TableHead className="text-right">Sprzedaż zł</TableHead>
              <TableHead className="text-right">Marża zł</TableHead>
              <TableHead className="text-right">Stan</TableHead>
              <TableHead className="w-12 pr-4">
                <span className="sr-only">Statystyki</span>
              </TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {lines.map((line) => (
              <OrderRow key={line.position} line={line} />
            ))}
          </TableBody>
        </Table>
      </Card>
    </>
  )
}

function OrderRow({ line }: { line: OfferOrderLine }) {
  return (
    <TableRow>
      <TableCell className="max-w-[26rem] min-w-56 pl-4 whitespace-normal">
        <div className="font-medium">{line.name}</div>
        <div className="text-xs text-muted-foreground tabular-nums">
          {[line.ean && `EAN ${line.ean}`, line.supplierCode && `nr ${line.supplierCode}`].filter(Boolean).join(' · ')}
        </div>
      </TableCell>
      <TableCell className="text-right tabular-nums">{formatQuantity(line.quantity)}</TableCell>
      <TableCell className="text-right tabular-nums">{formatPrice(line.netPrice)}</TableCell>
      <TableCell className="tabular-nums">
        {line.deliveredOn ? (
          <>
            {formatDocumentDate(line.deliveredOn)}
            <div className="text-xs text-muted-foreground">przyjęte {formatQuantity(line.deliveredQuantity ?? 0)}</div>
          </>
        ) : (
          <span className="text-muted-foreground">jeszcze nie przyjęte</span>
        )}
      </TableCell>
      <TableCell className="text-right tabular-nums">
        {line.soldQuantity == null ? (
          '—'
        ) : (
          <>
            {formatQuantity(line.soldQuantity)}
            {line.soldPercent != null && (
              <div className="text-xs text-muted-foreground">{formatQuantity(line.soldPercent)}% dostawy</div>
            )}
          </>
        )}
      </TableCell>
      <TableCell className="text-right tabular-nums">
        {line.soldGross == null ? '—' : formatMoney(line.soldGross)}
      </TableCell>
      <TableCell className="text-right tabular-nums">
        {line.soldMargin == null ? '—' : formatMoney(line.soldMargin)}
      </TableCell>
      <TableCell className="text-right tabular-nums">{line.stock == null ? '—' : formatQuantity(line.stock)}</TableCell>
      <TableCell className="pr-4 text-right">
        {line.itm8 && <ArticleStatsButton article={{ itm8: line.itm8, name: line.name, ean: line.ean }} />}
      </TableCell>
    </TableRow>
  )
}

import { useMemo, useState } from 'react'
import { CheckIcon, ChevronUpIcon, FileSpreadsheetIcon, ShoppingCartIcon, Trash2Icon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { formatMoney, formatPrice } from '@/features/documents/format'
import { OfferQuantity } from '@/features/supplier-offers/OfferQuantity'
import {
  useConfirmOfferOrder,
  useDeleteOfferOrders,
  useOfferCart,
  useOfferCartFile,
  type OfferCartLine,
} from '@/features/supplier-offers/api'
import { positionsWord } from '@/features/supplier-offers/format'
import { ApiError } from '@/lib/api'
import { cn } from '@/lib/utils'
import { useAppDispatch, useAppSelector } from '@/store'
import { setOfferCart, type OfferCartItem } from '@/store/offerCartSlice'

const EMPTY: OfferCartItem[] = []

type Line = OfferCartLine & { quantity: number; net: number; gross: number }
type Group = { senderId: string; senderName: string; lines: Line[]; net: number; gross: number }

const message = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/** Koszyk przyklejony do dołu strony: kwota zawsze na widoku, a po rozwinięciu pozycje w podziale na hurtownie. */
export function OfferCartBar({ storeId, onHistory }: { storeId: string; onHistory: () => void }) {
  const dispatch = useAppDispatch()
  const items = useAppSelector((state) => state.offerCart[storeId] ?? EMPTY)
  const cart = useOfferCart(storeId, items)
  const file = useOfferCartFile(storeId)
  const confirm = useConfirmOfferOrder(storeId)
  const undo = useDeleteOfferOrders(storeId)
  const [open, setOpen] = useState(false)

  const groups = useMemo(() => groupLines(items, cart.data ?? []), [items, cart.data])
  if (items.length === 0) return null

  const lines = groups.flatMap((group) => group.lines)
  const unavailable = lines.filter((line) => !line.available)
  const net = groups.reduce((sum, group) => sum + group.net, 0)
  const gross = groups.reduce((sum, group) => sum + group.gross, 0)
  const ready = lines.length === items.length

  const replace = (next: OfferCartItem[], text: string) => {
    dispatch(setOfferCart({ storeId, items: next }))
    toast.success(text, {
      action: { label: 'Przywróć', onClick: () => dispatch(setOfferCart({ storeId, items })) },
    })
  }
  const download = (chosen: OfferCartItem[]) =>
    file.mutate(chosen, { onError: (error) => toast.error(message(error, 'Nie udało się zrobić pliku Excel.')) })

  const order = () =>
    confirm.mutate(items, {
      onSuccess: (orders) => {
        dispatch(setOfferCart({ storeId, items: [] }))
        setOpen(false)
        toast.success(
          orders.length === 1 ? 'Zamówienie zapisane w historii.' : `Zapisane zamówienia: ${orders.length}.`,
          {
            duration: 10_000,
            action: {
              label: 'Cofnij',
              onClick: () =>
                undo.mutate(
                  orders.map((one) => one.id),
                  {
                    onSuccess: () => dispatch(setOfferCart({ storeId, items })),
                    onError: (error) => toast.error(message(error, 'Nie udało się cofnąć zamówienia.')),
                  },
                ),
            },
            cancel: { label: 'Historia', onClick: onHistory },
          },
        )
      },
      onError: (error) => toast.error(message(error, 'Nie udało się zapisać zamówienia.')),
    })

  return (
    <section
      aria-label="Koszyk"
      className="sticky bottom-0 z-20 -mx-4 mt-6 border-t bg-card shadow-[0_-4px_16px_rgb(0_0_0/0.06)] transition-[opacity,translate] duration-200 ease-snappy md:-mx-6 starting:translate-y-4 starting:opacity-0 motion-reduce:starting:translate-y-0"
    >
      {open && (
        <div id="offer-cart-lines" className="max-h-[50svh] overflow-y-auto overscroll-contain border-b">
          {cart.isError ? (
            <p className="px-4 py-6 text-center text-sm md:px-6">
              Nie udało się wczytać koszyka.{' '}
              <Button variant="link" onClick={() => cart.refetch()}>
                Spróbuj ponownie
              </Button>
            </p>
          ) : (
            groups.map((group) => (
              <CartGroup
                key={group.senderId}
                storeId={storeId}
                group={group}
                onDownload={() => download(group.lines.map(({ id, quantity }) => ({ id, quantity })))}
                downloading={file.isPending}
              />
            ))
          )}
        </div>
      )}
      {unavailable.length > 0 && (
        <div className="flex flex-wrap items-center gap-x-3 gap-y-1 bg-amber-200 px-4 py-2 text-sm text-amber-950 md:px-6 dark:bg-amber-900 dark:text-amber-50">
          <span>
            {unavailable.length} {positionsWord(unavailable.length)} nie ma już w dzisiejszej ofercie.
          </span>
          <Button
            variant="outline"
            size="sm"
            onClick={() => {
              const gone = new Set(unavailable.map((line) => line.id))
              replace(
                items.filter((item) => !gone.has(item.id)),
                'Usunięto niedostępne towary z koszyka',
              )
            }}
          >
            Usuń je z koszyka
          </Button>
        </div>
      )}
      <div className="flex flex-wrap items-center gap-x-4 gap-y-2 py-3 pr-4 pl-14 md:pr-[calc(1.5rem+var(--chat-dock,0rem))] md:pl-6">
        <button
          type="button"
          onClick={() => setOpen((current) => !current)}
          aria-expanded={open}
          aria-controls="offer-cart-lines"
          className="-m-1.5 flex min-w-0 items-center gap-3 rounded-lg p-1.5 text-left outline-none hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/50"
        >
          <ShoppingCartIcon aria-hidden className="size-5 shrink-0" />
          <span className="min-w-0">
            <span className="block text-lg leading-tight font-semibold tabular-nums">
              {ready ? `${formatMoney(net)} zł netto` : 'Liczę…'}
            </span>
            <span className="block truncate text-sm text-muted-foreground tabular-nums">
              {items.length} {positionsWord(items.length)}
              {ready && ` · ${formatMoney(gross)} zł brutto`}
              {groups.length > 1 && ` · hurtownie: ${groups.length}`}
            </span>
          </span>
          <ChevronUpIcon
            aria-hidden
            className={cn(
              'size-4 shrink-0 text-muted-foreground transition-transform duration-150',
              open && 'rotate-180',
            )}
          />
        </button>
        <div className="ml-auto flex flex-wrap items-center gap-2">
          <Button
            variant="ghost"
            className={cn(!open && 'hidden sm:inline-flex')}
            onClick={() => replace([], 'Opróżniono koszyk')}
          >
            <Trash2Icon />
            Opróżnij
          </Button>
          <Button
            variant="outline"
            loading={file.isPending}
            disabled={unavailable.length > 0}
            onClick={() => download(items)}
          >
            <FileSpreadsheetIcon />
            Excel
          </Button>
          <Button
            loading={confirm.isPending}
            disabled={unavailable.length > 0 || !ready}
            onClick={order}
            title="Zapisuje zamówienie w historii i opróżnia koszyk. Do hurtowni wysyłasz je samodzielnie."
          >
            <CheckIcon />
            Zamówienie złożone
          </Button>
        </div>
      </div>
    </section>
  )
}

function CartGroup({
  storeId,
  group,
  onDownload,
  downloading,
}: {
  storeId: string
  group: Group
  onDownload: () => void
  downloading: boolean
}) {
  return (
    <div className="border-b last:border-b-0">
      <div className="sticky top-0 z-10 flex items-center gap-3 bg-muted px-4 py-2 md:px-6">
        <h3 className="min-w-0 truncate font-medium">{group.senderName}</h3>
        <span className="ml-auto text-sm font-medium whitespace-nowrap tabular-nums">{formatMoney(group.net)} zł</span>
        <Button
          variant="outline"
          size="sm"
          disabled={downloading || group.lines.some((line) => !line.available)}
          onClick={onDownload}
        >
          <FileSpreadsheetIcon />
          Excel
        </Button>
      </div>
      <ul className="divide-y">
        {group.lines.map((line) => (
          <li key={line.id} className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-2 md:px-6">
            <div className="min-w-48 flex-1">
              <p className={cn('font-medium', !line.available && 'line-through')}>{line.name}</p>
              <p className="text-xs text-muted-foreground tabular-nums">
                {[
                  line.ean && `EAN ${line.ean}`,
                  line.supplierCode && `nr ${line.supplierCode}`,
                  line.netPrice != null && `${formatPrice(line.netPrice)} zł`,
                  !line.available && 'nie ma w dzisiejszej ofercie',
                ]
                  .filter(Boolean)
                  .join(' · ')}
              </p>
            </div>
            <OfferQuantity storeId={storeId} id={line.id} name={line.name} packSize={line.packSize} />
            <span className="w-24 text-right text-sm font-medium tabular-nums">{formatMoney(line.net)} zł</span>
          </li>
        ))}
      </ul>
    </div>
  )
}

/** Kwoty liczone jak na serwerze: każda pozycja zaokrąglona do grosza, dopiero potem suma. */
function groupLines(items: OfferCartItem[], known: OfferCartLine[]): Group[] {
  const byId = new Map(known.map((line) => [line.id, line]))
  const groups = new Map<string, Group>()
  for (const { id, quantity } of items) {
    const line = byId.get(id)
    if (!line) continue
    const net = line.available ? Math.round((line.netPrice ?? 0) * quantity * 100) / 100 : 0
    const gross = Math.round(net * (100 + (line.vatRate ?? 0))) / 100
    const group = groups.get(line.senderId) ?? {
      senderId: line.senderId,
      senderName: line.senderName,
      lines: [],
      net: 0,
      gross: 0,
    }
    group.lines.push({ ...line, quantity, net, gross })
    group.net += net
    group.gross += gross
    groups.set(line.senderId, group)
  }
  return [...groups.values()]
}

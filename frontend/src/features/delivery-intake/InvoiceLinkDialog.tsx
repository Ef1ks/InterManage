import { useState } from 'react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { CompletedInvoiceBadge } from '@/features/data-entry/CompletedInvoiceBadge'
import { useInvoiceCandidates, useLinkInvoice } from '@/features/delivery-intake/api'
import { formatMoney } from '@/features/documents/format'
import { formatDate, formatDateTime, formatNip, invoiceTypeLabel } from '@/features/ksef/format'
import { QuantityChangeBadge } from '@/features/ksef/QuantityChangeBadge'
import { ApiError } from '@/lib/api'
import type { DeliveryInvoiceCandidate, IntakeDelivery } from '@/lib/types'
import { cn } from '@/lib/utils'

const COLUMNS =
  'md:grid md:grid-cols-[minmax(0,1.1fr)_minmax(0,1.2fr)_8.5rem_7.5rem_6.5rem] md:items-start md:gap-x-4 px-4'

/** Ręczne przypięcie faktury do dostawy: wiersze z tym samym opisem co Faktury KSeF i wyraźnym stanem wprowadzenia. */
export function InvoiceLinkDialog({
  storeId,
  delivery,
  open,
  onClose,
}: {
  storeId: string
  delivery: IntakeDelivery
  open: boolean
  onClose: () => void
}) {
  const [query, setQuery] = useState('')
  const [search, setSearch] = useState('')
  const candidates = useInvoiceCandidates(storeId, open ? delivery.id : null, search)
  const link = useLinkInvoice(storeId)
  const { invoice: linked, correction } = delivery.progress

  const choose = (invoiceId: string | null) =>
    link.mutate(
      { id: delivery.id, invoiceId },
      {
        onSuccess: () => {
          toast.success(invoiceId ? 'Przypięto fakturę' : 'Odpięto fakturę')
          onClose()
        },
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się przypiąć faktury'),
      },
    )

  return (
    <Dialog open={open} onOpenChange={(next) => !next && onClose()}>
      <DialogContent className="sm:max-w-5xl">
        <DialogHeader>
          <DialogTitle>
            Faktura dostawy{delivery.documentNumber && <span className="font-medium"> {delivery.documentNumber}</span>}
          </DialogTitle>
          <DialogDescription>
            Faktury sprzedawcy i refaktury bazy, od najbliższej dnia dostawy. Każdą inną, z dowolnego dnia, znajdziesz
            po numerze, nazwie albo NIP-ie. Faktura należy do jednej dostawy.
          </DialogDescription>
        </DialogHeader>
        <SearchInput
          value={query}
          onChange={setQuery}
          onEnter={() => setSearch(query.trim())}
          placeholder="Numer faktury, sprzedawca albo NIP i Enter"
        />
        <div className="overflow-hidden rounded-lg border">
          <div aria-hidden className={cn('hidden bg-muted/60 py-2 text-xs font-medium text-muted-foreground', COLUMNS)}>
            <span>Faktura</span>
            <span>Dostawca</span>
            <span>Daty</span>
            <span className="text-right">Kwota</span>
          </div>
          <div className="max-h-[55svh] overflow-y-auto">
            {candidates.isPending ? (
              <LoadingPanel className="m-3 h-32 rounded-lg" />
            ) : candidates.isError ? (
              <p className="px-4 py-8 text-center text-sm text-destructive">Nie udało się wczytać faktur.</p>
            ) : candidates.data.length === 0 ? (
              <p className="px-4 py-8 text-center text-sm text-muted-foreground">
                Nie ma faktur. Sprawdź, czy KSeF jest pobrany, albo wyszukaj fakturę po numerze.
              </p>
            ) : (
              <ul className="divide-y">
                {candidates.data.map((invoice) => (
                  <InvoiceRow
                    key={invoice.id}
                    storeId={storeId}
                    invoice={invoice}
                    current={invoice.id === linked?.id || invoice.id === correction?.id}
                    pending={link.isPending}
                    loading={link.isPending && link.variables?.invoiceId === invoice.id}
                    onChoose={() => choose(invoice.id)}
                  />
                ))}
              </ul>
            )}
          </div>
        </div>
        {linked && (
          <div className="flex justify-end">
            <Button
              variant="outline"
              loading={link.isPending && link.variables?.invoiceId === null}
              onClick={() => choose(null)}
            >
              Odepnij fakturę
            </Button>
          </div>
        )}
      </DialogContent>
    </Dialog>
  )
}

function InvoiceRow({
  storeId,
  invoice,
  current,
  pending,
  loading,
  onChoose,
}: {
  storeId: string
  invoice: DeliveryInvoiceCandidate
  current: boolean
  pending: boolean
  loading: boolean
  onChoose: () => void
}) {
  const { summary } = invoice
  const entered = invoice.entered || summary.entered
  const rebilled = summary.baseSupplierCode != null
  const seller = summary.sellerName ?? 'Bez nazwy'
  const supplier = rebilled ? (summary.baseSupplierName ?? `Kod z bazy ${summary.baseSupplierCode}`) : seller
  return (
    <li
      className={cn(
        'space-y-2 py-3 text-sm tabular-nums md:space-y-0',
        COLUMNS,
        entered && 'bg-emerald-100/70 dark:bg-emerald-950/50',
      )}
    >
      <div className="min-w-0 space-y-1">
        <div className="flex flex-wrap items-center gap-1.5">
          <span className="font-medium break-all">{summary.invoiceNumber}</span>
          {summary.invoiceType.toLowerCase() !== 'vat' && (
            <Badge className="bg-muted text-foreground">{invoiceTypeLabel(summary.invoiceType)}</Badge>
          )}
          <QuantityChangeBadge value={summary.quantityChange} />
          {invoice.numberMatches && (
            <Badge className="bg-sky-200 text-sky-950 dark:bg-sky-900 dark:text-sky-50">Numer z dokumentu</Badge>
          )}
        </div>
        <InvoiceState storeId={storeId} invoice={invoice} entered={entered} />
        {summary.correctedInvoices != null && summary.correctedInvoices.length > 0 && (
          <p className="text-xs text-muted-foreground">koryguje {summary.correctedInvoices.join(', ')}</p>
        )}
        {summary.deliveryNotes.length > 0 && (
          <p className="line-clamp-2 text-xs text-muted-foreground" title={summary.deliveryNotes.join(', ')}>
            WZ {summary.deliveryNotes.join(', ')}
          </p>
        )}
        <p
          className="truncate font-mono text-[0.68rem] tracking-tight text-muted-foreground"
          title={`Numer KSeF: ${summary.ksefNumber}`}
        >
          {summary.ksefNumber}
        </p>
      </div>

      <div className="min-w-0 space-y-1">
        <p className="font-medium">{supplier}</p>
        {rebilled ? (
          <p className="text-xs text-muted-foreground">
            Refaktura od {seller}
            {summary.baseSupplierInvoice && ` · za fakturę ${summary.baseSupplierInvoice}`}
          </p>
        ) : (
          <p className="text-xs text-muted-foreground">NIP {formatNip(summary.sellerNip)}</p>
        )}
        {(invoice.buyerStore || summary.internalIds.length > 0) && (
          <div className="flex flex-wrap gap-1.5">
            {invoice.buyerStore && (
              <Badge
                className={
                  invoice.otherStore
                    ? 'bg-amber-300 text-amber-950 dark:bg-amber-800 dark:text-amber-50'
                    : 'bg-muted text-foreground'
                }
              >
                {invoice.otherStore ? 'Inny sklep: ' : 'Dla sklepu '}
                {invoice.buyerStore}
              </Badge>
            )}
            {summary.internalIds.map((internalId) => (
              <Badge key={internalId} className="bg-sky-200 text-sky-950 dark:bg-sky-900 dark:text-sky-50">
                IDWew {internalId.slice(internalId.indexOf('-') + 1)}
              </Badge>
            ))}
          </div>
        )}
      </div>

      <dl className="flex flex-wrap gap-x-4 gap-y-1 md:block md:space-y-1">
        {invoice.supplyDate && (
          <div>
            <dt className="text-xs text-muted-foreground">Dostawa</dt>
            <dd className="font-medium">{formatDate(invoice.supplyDate)}</dd>
          </div>
        )}
        <div>
          <dt className="text-xs text-muted-foreground">Wystawiona</dt>
          <dd>{formatDate(summary.issueDate)}</dd>
        </div>
      </dl>

      <div className="md:text-right">
        <p className="font-medium">{formatMoney(summary.netAmount)} zł</p>
        <p className="text-xs text-muted-foreground">brutto {formatMoney(summary.grossAmount)} zł</p>
      </div>

      <div className="md:text-right">
        <Button
          size="sm"
          variant={current ? 'secondary' : 'outline'}
          disabled={current || invoice.takenBy !== null || pending}
          loading={loading}
          onClick={onChoose}
        >
          {current ? 'Przypięta' : 'Przypnij'}
        </Button>
      </div>
    </li>
  )
}

/** Stan faktury: dokument w sklepie firmy, ręczne oznaczenie, inna dostawa albo nic. */
function InvoiceState({
  storeId,
  invoice,
  entered,
}: {
  storeId: string
  invoice: DeliveryInvoiceCandidate
  entered: boolean
}) {
  const { summary } = invoice
  const by = [
    summary.enteredBy,
    summary.enteredAt && formatDateTime(summary.enteredAt),
    summary.enteredStoreId !== storeId && summary.enteredStore && `sklep ${summary.enteredStore}`,
  ].filter(Boolean)
  return (
    <div className="flex flex-wrap items-center gap-1.5">
      {summary.deliveries.length > 0 ? (
        <CompletedInvoiceBadge storeId={storeId} invoiceId={invoice.id} documents={summary.deliveries} newTab />
      ) : entered ? (
        <Badge className="bg-emerald-300 text-emerald-950 dark:bg-emerald-800 dark:text-emerald-50">
          Wprowadzona{by.length > 0 && ` · ${by.join(' · ')}`}
        </Badge>
      ) : (
        <Badge className="bg-amber-200 text-amber-950 dark:bg-amber-900 dark:text-amber-50">Do wprowadzenia</Badge>
      )}
      {invoice.takenBy && (
        <Badge className="bg-violet-200 text-violet-950 dark:bg-violet-900 dark:text-violet-50">
          Przypięta do dostawy z {formatDate(invoice.takenBy)}
        </Badge>
      )}
    </div>
  )
}

function Badge({ className, children }: { className: string; children: React.ReactNode }) {
  return <span className={cn('rounded-md px-1.5 py-0.5 text-xs font-medium', className)}>{children}</span>
}

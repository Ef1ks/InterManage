import { ReceiptTextIcon, SheetIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { bonNumber, formatDocumentDate, formatMoney } from '@/features/documents/format'
import type { DataEntryDelivery, LinkedKsefInvoice } from '@/lib/types'

/** Pozycje bonu, które trafią do tabeli: bez wyzerowanych korektami. */
export const bonLinesToInsert = (delivery: DataEntryDelivery) =>
  delivery.lines.filter((line) => line.quantity !== null && line.quantity !== 0)

/**
 * Bon z raportu z kilkoma fakturami albo bez faktury: co wczytać do tabeli. Faktura daje zmianę cen, korektę bonu
 * i porównanie z bonem; artykuły z bonu to ilości i ceny zakupu po korektach (bez faktury, np. dostawca spoza KSeF).
 */
export function DeliveryOpenDialog({
  delivery,
  tableHasRows,
  onClose,
  onInvoice,
  onBon,
}: {
  delivery: DataEntryDelivery | null
  tableHasRows: boolean
  onClose: () => void
  onInvoice: (invoice: LinkedKsefInvoice) => void
  onBon: (delivery: DataEntryDelivery, mode: 'replace' | 'append') => void
}) {
  const lines = delivery ? bonLinesToInsert(delivery) : []
  return (
    <Dialog open={delivery !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="gap-4 p-6 sm:max-w-xl">
        {delivery && (
          <>
            <DialogHeader>
              <DialogTitle className="text-lg">Bon {bonNumber(delivery.number)}</DialogTitle>
              <DialogDescription>
                {[delivery.supplierName ?? delivery.supplierCode, formatDocumentDate(delivery.documentDate)]
                  .filter(Boolean)
                  .join(' · ')}
                {delivery.supplierDocumentNumber ? ` · dokument dostawcy ${delivery.supplierDocumentNumber}` : ''}.{' '}
                {delivery.invoices.length > 0
                  ? 'Wczytaj fakturę, żeby zmienić ceny albo zrobić korektę bonu.'
                  : 'Bon nie ma faktury z KSeF, więc do tabeli trafią artykuły z bonu.'}
              </DialogDescription>
            </DialogHeader>

            {delivery.invoices.length > 0 && (
              <ul className="grid gap-2">
                {delivery.invoices.map((invoice) => (
                  <li key={invoice.id}>
                    <button
                      type="button"
                      onClick={() => onInvoice(invoice)}
                      className="flex w-full items-center gap-3 rounded-xl border bg-card px-4 py-3 text-left transition-colors hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
                    >
                      <ReceiptTextIcon className="size-5 shrink-0 text-muted-foreground" />
                      <span className="grid min-w-0 flex-1">
                        <span className="truncate font-medium">
                          {invoice.correction ? 'Korekta' : 'Faktura'} {invoice.invoiceNumber}
                        </span>
                        <span className="truncate text-sm text-muted-foreground">
                          {[
                            invoice.issueDate ? formatDocumentDate(invoice.issueDate) : null,
                            invoice.netAmount !== null ? `${formatMoney(invoice.netAmount)} netto` : null,
                            invoice.viaCorrection ? `korekta bonu ${invoice.viaCorrection}` : null,
                          ]
                            .filter(Boolean)
                            .join(' · ')}
                        </span>
                      </span>
                      <span className="shrink-0 text-sm font-medium">Wczytaj</span>
                    </button>
                  </li>
                ))}
              </ul>
            )}

            <div className="grid gap-2 rounded-xl border border-dashed px-4 py-3">
              <p className="flex items-center gap-2 text-sm">
                <SheetIcon className="size-4 shrink-0 text-muted-foreground" />
                {lines.length > 0
                  ? `Artykuły z bonu (${lines.length}): ilość i cena zakupu po korektach.`
                  : 'Bon nie ma artykułów do wstawienia.'}
              </p>
              {lines.length > 0 && (
                <div className="flex flex-wrap justify-end gap-2">
                  {tableHasRows && (
                    <Button size="sm" variant="outline" onClick={() => onBon(delivery, 'append')}>
                      Dopisz do tabeli
                    </Button>
                  )}
                  <Button
                    size="sm"
                    variant={delivery.invoices.length > 0 ? 'outline' : 'default'}
                    onClick={() => onBon(delivery, 'replace')}
                  >
                    {tableHasRows ? 'Zastąp tabelę' : 'Wstaw do tabeli'}
                  </Button>
                </div>
              )}
            </div>

            <DialogFooter>
              <Button variant="ghost" onClick={onClose}>
                Anuluj
              </Button>
            </DialogFooter>
          </>
        )}
      </DialogContent>
    </Dialog>
  )
}

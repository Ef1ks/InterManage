import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'

import { InvoicePickerDialog, MEAT_PICKER } from '@/features/data-entry/InvoicePickerDialog'
import { invoiceDraftKey, meatPaths, useMeatInvoiceDraft } from '@/features/meat/api'
import { ApiError } from '@/lib/api'

/**
 * Przyjęcie z faktury KSeF zamiast skanu WZ: to samo okno co we wprowadzaniu danych (filtry, skąd wziąć EAN,
 * podgląd pozycji z artykułami z kartoteki i przypięć kodów u dostawcy), a pozycje z ceną netto trafiają do edytora
 * jak odczyt skanu. Filtry okna są zapamiętane osobno, domyślnie także faktury już wczytane we wprowadzaniu danych.
 */
export function KsefInvoiceDialog({
  storeId,
  open,
  onOpenChange,
}: {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const draft = useMeatInvoiceDraft(storeId)

  return (
    <InvoicePickerDialog
      storeId={storeId}
      open={open}
      onOpenChange={onOpenChange}
      variant={MEAT_PICKER}
      confirming={draft.isPending}
      onConfirm={(invoice) =>
        draft.mutate(
          { invoiceId: invoice.invoiceId, source: invoice.source },
          {
            onSuccess: (result) => {
              queryClient.setQueryData(invoiceDraftKey(storeId, invoice.invoiceId), result)
              onOpenChange(false)
              navigate(meatPaths.fromInvoice(invoice.invoiceId))
            },
            onError: (error) =>
              toast.error(error instanceof ApiError ? error.message : 'Nie udało się wczytać faktury'),
          },
        )
      }
    />
  )
}

import { useMutation, useQuery } from '@tanstack/react-query'

import { TOOL_ROUTES } from '@/features/tools/categories'
import { api, downloadFile, printFile } from '@/lib/api'
import type {
  DeliveryInvoiceCandidate,
  EntryLineEdit,
  EntryLinePrice,
  EntryProposal,
  FreshPrice,
  IntakeDelivery,
  IntakeSettings,
} from '@/lib/types'

const base = TOOL_ROUTES.DELIVERY_INTAKE.path

export const intakePaths = {
  deliveries: base,
  temperatures: `${base}/temperatury`,
  fresh: `${base}/warzywa-i-mieso`,
  settings: `${base}/ustawienia`,
}

const intakeKey = (storeId: string) => ['stores', storeId, 'deliveries'] as const
const path = (storeId: string) => `/stores/${storeId}/deliveries`

/** Dostawy z ostatnich 30 dni; odświeżane co minutę, bo magazynier zgłasza je z telefonu. */
export function useIntakeDeliveries(storeId: string) {
  return useQuery({
    queryKey: [...intakeKey(storeId), 'list'],
    queryFn: () => api<IntakeDelivery[]>(path(storeId)),
    refetchInterval: 60_000,
  })
}

export function useDeliveryAction(storeId: string) {
  return useMutation({
    mutationFn: ({ id, action }: { id: string; action: 'confirm' | 'cancel' | 'restore' }) =>
      api<IntakeDelivery>(`${path(storeId)}/${id}/${action}`, { method: 'POST' }),
  })
}

export function useTemperatureRegister(storeId: string, from: string, to: string) {
  return useQuery({
    queryKey: [...intakeKey(storeId), 'temperatures', from, to],
    queryFn: () => api<IntakeDelivery[]>(`${path(storeId)}/temperatures?from=${from}&to=${to}`),
  })
}

/** Wydruk rejestru temperatur: PDF od razu w oknie drukowania albo zapis pliku. */
export function useTemperatureRegisterPdf(storeId: string) {
  const pdfPath = (from: string, to: string) => `${path(storeId)}/temperatures/pdf?from=${from}&to=${to}`
  return {
    print: useMutation({
      mutationFn: ({ from, to }: { from: string; to: string }) => printFile(pdfPath(from, to)),
      meta: { invalidates: false },
    }),
    download: useMutation({
      mutationFn: ({ from, to }: { from: string; to: string }) =>
        downloadFile(pdfPath(from, to), `rejestr-temperatur-${from}.pdf`),
      meta: { invalidates: false },
    }),
  }
}

/** Faktury do przypięcia: bez `query` faktury sprzedawcy dostawy, z nim wyszukiwarka faktur sklepu. */
export function useInvoiceCandidates(storeId: string, deliveryId: string | null, query: string) {
  return useQuery({
    queryKey: [...intakeKey(storeId), 'candidates', deliveryId, query],
    queryFn: () =>
      api<DeliveryInvoiceCandidate[]>(
        `${path(storeId)}/${deliveryId}/invoice-candidates${query ? `?q=${encodeURIComponent(query)}` : ''}`,
      ),
    enabled: deliveryId !== null,
  })
}

export function useLinkInvoice(storeId: string) {
  return useMutation({
    mutationFn: ({ id, invoiceId }: { id: string; invoiceId: string | null }) =>
      api<IntakeDelivery>(`${path(storeId)}/${id}/invoice`, { method: 'PUT', json: { invoiceId } }),
  })
}

/** Podgląd zmian zapisany przy dostawie. */
export function useEntryProposal(storeId: string, deliveryId: string | null) {
  return useQuery({
    queryKey: [...intakeKey(storeId), 'entry', deliveryId],
    queryFn: () => api<EntryProposal>(`${path(storeId)}/${deliveryId}/entry`),
    enabled: deliveryId !== null,
  })
}

/** Cena pozycji podglądu przeliczona dla podrodziny i ceny zakupu sztuki (bez zapisu). */
export function fetchEntryLinePrice(
  storeId: string,
  deliveryId: string,
  no: number,
  subfamily: string | null,
  unitNet: number | null,
) {
  const params = new URLSearchParams()
  if (subfamily) params.set('subfamily', subfamily)
  if (unitNet !== null) params.set('unitNet', String(unitNet))
  return api<EntryLinePrice>(`${path(storeId)}/${deliveryId}/entry/lines/${no}/price?${params}`)
}

/** „Wprowadź” (podgląd z AI trwa kilkanaście sekund), reset i ręczne zamknięcie. */
export function useEntryAction(storeId: string) {
  return useMutation({
    mutationFn: ({ id, action }: { id: string; action: 'preview' | 'reset' | 'close' }) =>
      api<IntakeDelivery>(`${path(storeId)}/${id}/entry/${action}`, { method: 'POST' }),
  })
}

/**
 * Artykuł z kartoteki dla pozycji bez EAN-u wybrany w podglądzie; przypięcie kodu dostawcy zapisze się po
 * zatwierdzeniu. Gdy każda pozycja ma artykuł, dostawa przechodzi do podglądu.
 */
export function usePickEntryArticle(storeId: string) {
  return useMutation({
    mutationFn: ({ id, no, itm8 }: { id: string; no: number; itm8: string }) =>
      api<IntakeDelivery>(`${path(storeId)}/${id}/entry/lines/${no}/article`, { method: 'PUT', json: { itm8 } }),
  })
}

export function useAcceptEntry(storeId: string) {
  return useMutation({
    mutationFn: ({ id, lines }: { id: string; lines: EntryLineEdit[] }) =>
      api<IntakeDelivery>(`${path(storeId)}/${id}/entry/accept`, { method: 'POST', json: { lines } }),
  })
}

export function useIntakeSettings(storeId: string) {
  return useQuery({
    queryKey: [...intakeKey(storeId), 'settings'],
    queryFn: () => api<IntakeSettings>(`${path(storeId)}/settings`),
  })
}

export function useSaveIntakeSettings(storeId: string) {
  return useMutation({
    mutationFn: (body: { slaHours: number; priceDropPercent: number; freshMarginAlert: number }) =>
      api<IntakeSettings>(`${path(storeId)}/settings`, { method: 'PUT', json: body }),
  })
}

export function useSaveSupplierSetting(storeId: string) {
  return useMutation({
    mutationFn: ({
      supplierId,
      ...body
    }: {
      supplierId: string
      fresh: boolean
      assigneeId: string | null
      marginAlert: number | null
      autoEntry: boolean
    }) => api<IntakeSettings>(`${path(storeId)}/settings/suppliers/${supplierId}`, { method: 'PUT', json: body }),
  })
}

export function useFreshPrices(storeId: string) {
  return useQuery({
    queryKey: [...intakeKey(storeId), 'fresh'],
    queryFn: () => api<FreshPrice[]>(`${path(storeId)}/fresh-prices`),
    refetchInterval: 60_000,
  })
}

export function useDecideFreshPrices(storeId: string) {
  return useMutation({
    mutationFn: (items: { id: string; salePrice: number | null }[]) =>
      api<FreshPrice[]>(`${path(storeId)}/fresh-prices/decide`, { method: 'POST', json: { items } }),
  })
}

export function useReopenFreshPrice(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api<FreshPrice[]>(`${path(storeId)}/fresh-prices/${id}/reopen`, { method: 'POST' }),
  })
}

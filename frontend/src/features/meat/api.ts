import { useMutation, useQuery } from '@tanstack/react-query'

import { TOOL_ROUTES } from '@/features/tools/categories'
import { api, downloadFile, printFile } from '@/lib/api'
import type {
  MeatArticle,
  MeatDelivery,
  MeatDeliverySummary,
  MeatPurchaseSettings,
  MeatReport,
  MeatReportMode,
  MeatScanResult,
} from '@/lib/types'

const base = TOOL_ROUTES.MEAT_PURCHASES.path

export const meatPaths = {
  deliveries: base,
  report: `${base}/porownanie`,
  settings: `${base}/ustawienia`,
  create: `${base}/wz/nowy`,
  fromScan: (scanId: string) => `${base}/wz/nowy?skan=${scanId}`,
  fromInvoice: (invoiceId: string) => `${base}/wz/nowy?faktura=${invoiceId}`,
  fromEntry: (draftId: string) => `${base}/wz/nowy?szkic=${draftId}`,
  delivery: (id: string) => `${base}/wz/${id}`,
}

const meatKey = (storeId: string) => ['stores', storeId, 'meat'] as const
const path = (storeId: string) => `/stores/${storeId}/meat-deliveries`

/** `page` od 1. */
export const scanFileUrl = (storeId: string, scanId: string, page = 1) =>
  `/api${path(storeId)}/scans/${scanId}${page > 1 ? `?page=${page}` : ''}`

/** Odczyt skanu z ostatniego wgrania; trzymany w pamięci zapytań, żeby edytor dostał go po przejściu na podstronę. */
export const scanKey = (storeId: string, scanId: string) => [...meatKey(storeId), 'scan', scanId] as const

/** Szkic przyjęcia z faktury KSeF, w pamięci zapytań jak odczyt skanu. */
export const invoiceDraftKey = (storeId: string, invoiceId: string) =>
  [...meatKey(storeId), 'invoice-draft', invoiceId] as const

export type MeatEntryDraftForm = {
  ksefInvoiceId: string | null
  supplierId: string | null
  sellerName: string | null
  sellerNip: string | null
  documentNumber: string | null
  documentDate: string | null
  lines: { name: string; code: string | null; unitPrice: number; itm8: string | null }[]
}

/** Szkic przyjęcia z tabeli wprowadzania danych (artykuły już dopasowane); niczego nie zapisuje. */
export function useMeatEntryDraft(storeId: string) {
  return useMutation({
    mutationFn: (form: MeatEntryDraftForm) =>
      api<MeatScanResult>(`${path(storeId)}/entry-draft`, { method: 'POST', json: form }),
    meta: { invalidates: false },
  })
}

/** Szkic z faktury: niczego nie zapisuje, więc nie unieważnia danych na ekranie. */
export function useMeatInvoiceDraft(storeId: string) {
  return useMutation({
    mutationFn: ({ invoiceId, source }: { invoiceId: string; source: string }) =>
      api<MeatScanResult>(`${path(storeId)}/ksef-invoices/${invoiceId}/draft?source=${encodeURIComponent(source)}`, {
        method: 'POST',
      }),
    meta: { invalidates: false },
  })
}

export function useMeatArticles(storeId: string) {
  return useQuery({
    queryKey: [...meatKey(storeId), 'articles'],
    queryFn: () => api<MeatArticle[]>(`${path(storeId)}/articles`),
    staleTime: 5 * 60_000,
  })
}

export function useMeatDeliveries(storeId: string, from: string, to: string) {
  return useQuery({
    queryKey: [...meatKey(storeId), 'deliveries', from, to],
    queryFn: () => api<MeatDeliverySummary[]>(`${path(storeId)}?from=${from}&to=${to}`),
  })
}

export function useMeatDelivery(storeId: string, id: string | undefined) {
  return useQuery({
    queryKey: [...meatKey(storeId), 'delivery', id],
    queryFn: () => api<MeatDelivery>(`${path(storeId)}/${id}`),
    enabled: id != null,
  })
}

export type MeatReportParams = { from: string; to: string; mode: MeatReportMode; stores: string[] }

export function useMeatReport(storeId: string, { from, to, mode, stores }: MeatReportParams) {
  const query = new URLSearchParams({ from, to, mode })
  stores.forEach((store) => query.append('stores', store))
  return useQuery({
    queryKey: [...meatKey(storeId), 'report', from, to, mode, stores],
    queryFn: () => api<MeatReport>(`${path(storeId)}/report?${query}`),
    enabled: stores.length > 0,
  })
}

/** Wydruk (od razu okno drukowania), PDF albo Excel porównania z tymi samymi parametrami co ekran. */
export function exportMeatReport(
  storeId: string,
  { from, to, mode, stores }: MeatReportParams,
  kind: 'print' | 'pdf' | 'xlsx',
) {
  const query = new URLSearchParams({ from, to, mode })
  stores.forEach((store) => query.append('stores', store))
  const base = `${path(storeId)}/report`
  if (kind === 'print') return printFile(`${base}/pdf?${query}`)
  return downloadFile(`${base}/${kind}?${query}`, `zakup-miesa.${kind}`)
}

/** Odczyt skanu przez AI (kilka plików = strony jednego dokumentu): zapisuje sam skan, więc nie unieważnia danych na ekranie. */
export function useScanMeatDocument(storeId: string) {
  return useMutation({
    mutationFn: (files: File[]) => {
      const form = new FormData()
      files.forEach((file) => form.append('file', file, file.name))
      return api<MeatScanResult>(`${path(storeId)}/scan`, { method: 'POST', formData: form })
    },
    meta: { invalidates: false },
  })
}

export type MeatDeliveryForm = {
  scanId: string | null
  ksefInvoiceId: string | null
  supplierId: string
  documentNumber: string
  deliveryDate: string
  vetNumber: string | null
  bdo: string | null
  nip: string | null
  lines: {
    documentName: string
    documentCode: string | null
    unitPrice: number
    productId: string | null
    handwrittenCorrection: boolean
    note: string | null
  }[]
}

export function useSaveMeatDelivery(storeId: string, id: string | undefined) {
  return useMutation({
    mutationFn: (form: MeatDeliveryForm) =>
      api<MeatDelivery>(id ? `${path(storeId)}/${id}` : path(storeId), {
        method: id ? 'PUT' : 'POST',
        json: form,
      }),
  })
}

export function useDeleteMeatDelivery(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api(`${path(storeId)}/${id}`, { method: 'DELETE' }),
  })
}

export function useRestoreMeatDelivery(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api<MeatDelivery>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
  })
}

export function useMeatSettings(storeId: string) {
  return useQuery({
    queryKey: [...meatKey(storeId), 'settings'],
    queryFn: () => api<MeatPurchaseSettings>(`${path(storeId)}/settings`),
  })
}

export function useSaveMeatSettings(storeId: string) {
  return useMutation({
    mutationFn: (notifyConversationId: string | null) =>
      api<MeatPurchaseSettings>(`${path(storeId)}/settings`, { method: 'PUT', json: { notifyConversationId } }),
  })
}

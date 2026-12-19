import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api, filePart } from './api'
import type { PickedImage } from './chat-images'

// Typy jak w frontend/src/lib/types.ts (Meat…), tylko to, czego używa telefon.

/** Mięso z kartoteki do wyboru przy pozycji WZ. */
export type MeatArticle = {
  id: string
  itm8: string
  ean: string
  name: string | null
  brand: string | null
  salePrice: number | null
}

export type MeatSupplier = { id: string; code: string | null; name: string; nip: string | null }

/** Skąd przypisanie pozycji: zapamiętane u dostawcy, propozycja AI albo brak. */
export type MeatLineMatch = 'LINK' | 'MODEL' | 'NONE'

/** Odczyt zdjęcia WZ do sprawdzenia przed zapisem. */
export type MeatScanResult = {
  scanId: string | null
  contentType: string | null
  supplier: MeatSupplier | null
  supplierMatch: 'MARK' | 'NIP' | 'MODEL' | null
  readSupplierName: string | null
  readNip: string | null
  readBdo: string | null
  readVetNumber: string | null
  documentNumber: string | null
  deliveryDate: string
  duplicateId: string | null
  lines: {
    documentName: string
    documentCode: string | null
    unitPrice: number
    handwrittenCorrection: boolean
    note: string | null
    article: MeatArticle | null
    match: MeatLineMatch
    noArticle: boolean
  }[]
}

export type MeatDelivery = {
  id: string
  deliveryDate: string
  supplier: MeatSupplier
  documentNumber: string
  batchNumber: string | null
  ksefInvoiceId: string | null
  scanId: string | null
  scanContentType: string | null
  lines: {
    id: string
    documentName: string
    documentCode: string | null
    unitPrice: number
    article: MeatArticle | null
    handwrittenCorrection: boolean
    note: string | null
  }[]
  createdBy: string | null
  deletedAt: string | null
}

export type MeatDeliverySummary = {
  id: string
  deliveryDate: string
  supplier: MeatSupplier
  documentNumber: string
  batchNumber: string | null
  fromKsef: boolean
  lineCount: number
  hasScan: boolean
}

export type MeatReportMode = 'SPLIT' | 'AVERAGE'

export type MeatReportCell = {
  storeId: string
  purchasePrice: number | null
  salePrice: number | null
  saleDate: string | null
  /** Bez sprzedaży z dnia dostawy: ostatnia znana cena. */
  saleFallback: boolean
}

export type MeatReportRow = {
  key: string
  itm8: string | null
  name: string | null
  brand: string | null
  date: string | null
  vatPercent: number
  cells: MeatReportCell[]
}

export type MeatReport = {
  stores: { id: string; number: string; name: string }[]
  rows: MeatReportRow[]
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

const meatKey = (storeId: string) => ['stores', storeId, 'meat'] as const
const path = (storeId: string) => `/stores/${storeId}/meat-deliveries`

/** Odczyt zdjęcia trzymany w pamięci zapytań, żeby dostał go ekran dokumentu. */
export const scanKey = (storeId: string, scanId: string) => [...meatKey(storeId), 'scan', scanId] as const

export const scanImagePath = (storeId: string, scanId: string) => `/api${path(storeId)}/scans/${scanId}`

/** AI czyta dokument kilka do kilkunastu sekund, przy przeciążeniu modelu dłużej. */
const SCAN_TIMEOUT_MS = 150_000

/** Cena z pola: przecinek albo kropka, najwyżej 4 miejsca po przecinku, więcej niż zero. */
export function parsePrice(raw: string): number | null {
  const text = raw.trim().replace(/\s/g, '').replace(',', '.')
  if (!/^\d+(\.\d{1,4})?$/.test(text)) return null
  const value = Number(text)
  return value > 0 ? value : null
}

export const priceText = (value: number | null) => (value === null ? '' : String(value).replace('.', ','))

export function useMeatDeliveries(storeId: string, from: string, to: string) {
  return useQuery({
    queryKey: [...meatKey(storeId), 'deliveries', from, to],
    queryFn: () => api<MeatDeliverySummary[]>(`${path(storeId)}?from=${from}&to=${to}`),
    enabled: storeId !== '',
  })
}

export function useMeatDelivery(storeId: string, id: string | undefined) {
  return useQuery({
    queryKey: [...meatKey(storeId), 'delivery', id],
    queryFn: () => api<MeatDelivery>(`${path(storeId)}/${id}`),
    enabled: id !== undefined,
  })
}

export function useMeatArticles(storeId: string) {
  return useQuery({
    queryKey: [...meatKey(storeId), 'articles'],
    queryFn: () => api<MeatArticle[]>(`${path(storeId)}/articles`),
  })
}

export function useMeatReport(storeId: string, from: string, to: string, mode: MeatReportMode, stores: string[]) {
  return useQuery({
    queryKey: [...meatKey(storeId), 'report', from, to, mode, stores],
    queryFn: () => {
      const params = [`from=${from}`, `to=${to}`, `mode=${mode}`, ...stores.map((id) => `stores=${id}`)]
      return api<MeatReport>(`${path(storeId)}/report?${params.join('&')}`)
    },
    enabled: stores.length > 0,
  })
}

/** Zdjęcie WZ: serwer zapisuje skan i oddaje odczyt; dokument powstaje dopiero po sprawdzeniu. */
export function useScanMeatDocument(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (photo: PickedImage) => {
      const form = new FormData()
      form.append('file', filePart(photo.uri, photo.name, photo.type))
      return api<MeatScanResult>(`${path(storeId)}/scan`, { method: 'POST', form, timeoutMs: SCAN_TIMEOUT_MS })
    },
    onSuccess: (result) => {
      if (result.scanId) queryClient.setQueryData(scanKey(storeId, result.scanId), result)
    },
  })
}

export function useMeatActions(storeId: string) {
  const queryClient = useQueryClient()
  // Dokument zmienia listę i porównanie; odczyty zdjęć i lista artykułów zostają.
  const onSuccess = () =>
    Promise.all(
      ['deliveries', 'delivery', 'report'].map((part) =>
        queryClient.invalidateQueries({ queryKey: [...meatKey(storeId), part] }),
      ),
    )
  return {
    save: useMutation({
      mutationFn: ({ id, form }: { id: string | null; form: MeatDeliveryForm }) =>
        api<MeatDelivery>(id ? `${path(storeId)}/${id}` : path(storeId), { method: id ? 'PUT' : 'POST', json: form }),
      onSuccess,
    }),
    remove: useMutation({
      mutationFn: (id: string) => api<void>(`${path(storeId)}/${id}`, { method: 'DELETE' }),
      onSuccess,
    }),
    restore: useMutation({
      mutationFn: (id: string) => api<MeatDelivery>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
      onSuccess,
    }),
  }
}

import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query'
import { useSyncExternalStore } from 'react'

import { api, ApiError, filePart } from './api'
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

/** Najwięcej zdjęć jednego dokumentu (tyle samo przyjmuje serwer). */
export const MAX_MEAT_PAGES = 10

/** Odczyt zdjęcia WZ do sprawdzenia przed zapisem. */
export type MeatScanResult = {
  scanId: string | null
  contentType: string | null
  /** Typy plików kolejnych stron; bez zdjęcia puste. */
  pageTypes: string[]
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

/** Dokument WZ (jedno albo kilka zdjęć) w kolejce odczytu na serwerze. */
export type MeatScanJob = {
  scanId: string
  status: 'READING' | 'DONE' | 'FAILED'
  contentType: string
  pageCount: number
  createdAt: string
  error: string | null
  supplierName: string | null
  documentNumber: string | null
  deliveryDate: string | null
  lineCount: number
  duplicateId: string | null
  dismissed: boolean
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
  scanPageTypes: string[]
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

const queueKey = (storeId: string) => [...meatKey(storeId), 'scans'] as const

/** `page` od 1. */
export const scanImagePath = (storeId: string, scanId: string, page = 1) =>
  `/api${path(storeId)}/scans/${scanId}${page > 1 ? `?page=${page}` : ''}`

/** Samo wysłanie zdjęcia (odczyt idzie potem w tle na serwerze); wolne łącze sklepu, więc z zapasem. */
const UPLOAD_TIMEOUT_MS = 90_000
const NEXT_PAGE_TIMEOUT_MS = 30_000
/** Jak często sprawdzać kolejkę, póki AI coś czyta (kilka do kilkunastu sekund na dokument). */
const QUEUE_POLL_MS = 3_000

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

/**
 * Moja kolejka odczytów na serwerze: czytane, gotowe do sprawdzenia i nieudane. Odświeża się co kilka sekund, póki
 * któreś zdjęcie jest jeszcze czytane.
 */
export function useMeatScanQueue(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: queueKey(storeId),
    queryFn: () => api<MeatScanJob[]>(`${path(storeId)}/scans`),
    enabled: enabled && storeId !== '',
    refetchInterval: (query) => (query.state.data?.some((job) => job.status === 'READING') ? QUEUE_POLL_MS : false),
  })
}

/** Gotowy odczyt do sprawdzenia na ekranie dokumentu (z aktualnym duplikatem). */
export function useMeatScanResult(storeId: string, scanId: string | undefined) {
  return useQuery({
    queryKey: [...queueKey(storeId), 'result', scanId],
    queryFn: () => api<MeatScanResult>(`${path(storeId)}/scans/${scanId}/result`),
    enabled: scanId !== undefined && storeId !== '',
    // Formularz bierze odczyt raz; ponowne pobranie w tle nic by nie zmieniło.
    staleTime: Infinity,
  })
}

export function useMeatScanActions(storeId: string) {
  const queryClient = useQueryClient()
  const onSuccess = () => queryClient.invalidateQueries({ queryKey: queueKey(storeId) })
  return {
    retry: useMutation({
      mutationFn: (scanId: string) => api<MeatScanJob>(`${path(storeId)}/scans/${scanId}/retry`, { method: 'POST' }),
      onSuccess,
    }),
    dismiss: useMutation({
      mutationFn: (scanId: string) => api<MeatScanJob>(`${path(storeId)}/scans/${scanId}`, { method: 'DELETE' }),
      onSuccess,
    }),
    restore: useMutation({
      mutationFn: (scanId: string) => api<MeatScanJob>(`${path(storeId)}/scans/${scanId}/restore`, { method: 'POST' }),
      onSuccess,
    }),
  }
}

/** Dokument wysyłany na serwer (strony po kolei): wysyłki idą równolegle, a w tym czasie można robić następny. */
export type MeatUpload = { key: string; storeId: string; photos: PickedImage[]; error: string | null }

let uploads: MeatUpload[] = []
let uploadNumber = 0
const uploadListeners = new Set<() => void>()

function setUploads(next: MeatUpload[]) {
  uploads = next
  uploadListeners.forEach((listener) => listener())
}

/** Wysyłane zdjęcia; lista żyje poza ekranem, więc wyjście z niego nie gubi wysyłki. */
export function useMeatUploads(storeId: string) {
  const all = useSyncExternalStore(
    (listener) => {
      uploadListeners.add(listener)
      return () => uploadListeners.delete(listener)
    },
    () => uploads,
  )
  return all.filter((upload) => upload.storeId === storeId)
}

async function send(queryClient: QueryClient, upload: MeatUpload) {
  try {
    const form = new FormData()
    for (const photo of upload.photos) form.append('file', filePart(photo.uri, photo.name, photo.type))
    const timeoutMs = UPLOAD_TIMEOUT_MS + (upload.photos.length - 1) * NEXT_PAGE_TIMEOUT_MS
    await api<MeatScanJob>(`${path(upload.storeId)}/scans`, { method: 'POST', form, timeoutMs })
    setUploads(uploads.filter((item) => item.key !== upload.key))
    await queryClient.invalidateQueries({ queryKey: queueKey(upload.storeId) })
  } catch (e) {
    const message = e instanceof ApiError ? e.message : 'Nie udało się wysłać zdjęcia. Sprawdź połączenie.'
    setUploads(uploads.map((item) => (item.key === upload.key ? { ...item, error: message } : item)))
  }
}

/** Wysyła dokumenty w tle i od razu wraca; każdy to jego strony po kolei. */
export function uploadMeatScans(queryClient: QueryClient, storeId: string, documents: PickedImage[][]) {
  const added = documents.map((photos) => ({ key: `wz-${++uploadNumber}`, storeId, photos, error: null }))
  setUploads([...added, ...uploads])
  added.forEach((upload) => void send(queryClient, upload))
}

export function retryMeatUpload(queryClient: QueryClient, key: string) {
  const upload = uploads.find((item) => item.key === key)
  if (!upload) return
  const again = { ...upload, error: null }
  setUploads(uploads.map((item) => (item.key === key ? again : item)))
  void send(queryClient, again)
}

/** Niewysłany dokument z telefonu (na serwerze go nie ma); `restoreMeatUpload` oddaje go na listę. */
export function dropMeatUpload(key: string) {
  setUploads(uploads.filter((item) => item.key !== key))
}

export function restoreMeatUpload(upload: MeatUpload) {
  if (!uploads.some((item) => item.key === upload.key)) setUploads([upload, ...uploads])
}

const NO_PAGES: PickedImage[] = []
let pages: Record<string, PickedImage[]> = {}
const pageListeners = new Set<() => void>()

/** Zdjęcia dokumentu, którego jeszcze nie wysłano; żyją poza ekranem, więc wyjście z niego ich nie gubi. */
export function useMeatPages(storeId: string) {
  return useSyncExternalStore(
    (listener) => {
      pageListeners.add(listener)
      return () => pageListeners.delete(listener)
    },
    () => pages[storeId] ?? NO_PAGES,
  )
}

export function setMeatPages(storeId: string, change: (current: PickedImage[]) => PickedImage[]) {
  pages = { ...pages, [storeId]: change(pages[storeId] ?? NO_PAGES) }
  pageListeners.forEach((listener) => listener())
}

export function useMeatActions(storeId: string) {
  const queryClient = useQueryClient()
  // Dokument zmienia listę, porównanie i kolejkę zdjęć (zapisany schodzi z kolejki); lista artykułów zostaje.
  const onSuccess = () =>
    Promise.all(
      ['deliveries', 'delivery', 'report', 'scans'].map((part) =>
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

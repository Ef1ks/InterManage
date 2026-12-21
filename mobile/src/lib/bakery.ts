import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query'
import { useSyncExternalStore } from 'react'

import { api, ApiError, filePart } from './api'
import type { PickedImage } from './chat-images'

// Typy jak w frontend/src/lib/types.ts (Bakery…), tylko to, czego używa telefon.

export type BakeryArticle = { productId: string; itm8: string; ean: string; name: string | null; brand: string | null }

export type BakeryRecentSupplier = { id: string; name: string; lastCheckAt: string; checkCount: number }

export type BakeryBon = {
  id: string
  number: string
  bonNumber: string | null
  documentDate: string
  supplierDocumentNumber: string | null
  purchaseValue: number | null
  invoices: string[]
  checkId: string | null
}

export type BakeryCheckSummary = {
  id: string
  createdAt: string
  createdBy: string | null
  bons: string[]
  invoices: string[]
  wzCount: number
  filledWz: number
  from: string | null
  to: string | null
}

/** Skąd pozycja skanu ma artykuł: model, zapamiętana nazwa dostawcy, wybór pracownika. */
export type BakeryScanMatch = 'AI' | 'REMEMBERED' | 'MANUAL'

export type BakeryScanLine = {
  id: string
  name: string
  quantity: number | null
  returnQuantity: number | null
  note: string | null
  article: BakeryArticle | null
  source: BakeryScanMatch
}

export type BakeryWzLine = {
  article: BakeryArticle
  quantity: number | null
  scannedQuantity: number | null
  returnQuantity: number | null
  scannedReturnQuantity: number | null
  manual: boolean
}

export type BakeryWz = {
  id: string
  number: string | null
  deliveryDate: string | null
  dateEstimated: boolean
  sourceInvoice: string | null
  scanId: string | null
  scanFileName: string | null
  scanContentType: string | null
  lines: BakeryWzLine[]
  scanLines: BakeryScanLine[]
}

export type BakeryCheck = {
  id: string
  supplierId: string
  supplierName: string
  bons: { id: string; number: string }[]
  wz: BakeryWz[]
  articles: BakeryArticle[]
  scanReading: boolean
  notices: string[]
}

export type BakeryWzForm = {
  number: string | null
  deliveryDate: string | null
  lines: {
    productId: string
    quantity: number | null
    scannedQuantity: number | null
    returnQuantity: number | null
    scannedReturnQuantity: number | null
    manual: boolean
  }[]
}

const path = (storeId: string) => `/stores/${storeId}/bakery-checks`
const bakeryKey = (storeId: string) => ['stores', storeId, 'bakery'] as const
const checkKey = (storeId: string, id: string) => [...bakeryKey(storeId), 'check', id] as const

export const wzScanPath = (storeId: string, checkId: string, wzId: string) =>
  `/api${path(storeId)}/${checkId}/wz/${wzId}/scan`

/** Wysłanie zdjęcia po wolnym łączu sklepu i odczyt mocnym modelem: obie rzeczy z zapasem. */
const UPLOAD_TIMEOUT_MS = 90_000
const READ_TIMEOUT_MS = 120_000

/** Ilość z pola: przecinek albo kropka, do 3 miejsc; `undefined` = nie liczba, `null` = puste. */
export function parseQuantity(text: string): number | null | undefined {
  const value = text.trim().replace(',', '.')
  if (value === '') return null
  return /^\d{1,9}(\.\d{1,3})?$/.test(value) ? Number(value) : undefined
}

export const quantityText = (value: number | null) => (value === null ? '' : String(value).replace('.', ','))

export function useRecentBakerySuppliers(storeId: string) {
  return useQuery({
    queryKey: [...bakeryKey(storeId), 'recent-suppliers'],
    queryFn: () => api<BakeryRecentSupplier[]>(`${path(storeId)}/recent-suppliers`),
    enabled: storeId !== '',
  })
}

export function useSupplierChecks(storeId: string, supplierId: string) {
  return useQuery({
    queryKey: [...bakeryKey(storeId), 'checks', supplierId],
    queryFn: () => api<BakeryCheckSummary[]>(`${path(storeId)}?supplierId=${supplierId}`),
  })
}

export function useSupplierBons(storeId: string, supplierId: string) {
  return useQuery({
    queryKey: [...bakeryKey(storeId), 'bons', supplierId],
    queryFn: () => api<BakeryBon[]>(`${path(storeId)}/deliveries?supplierId=${supplierId}`),
  })
}

export function useBakeryCheck(storeId: string, id: string) {
  return useQuery({
    queryKey: checkKey(storeId, id),
    queryFn: () => api<BakeryCheck>(`${path(storeId)}/${id}`),
  })
}

export function useBakeryActions(storeId: string, checkId: string) {
  const queryClient = useQueryClient()
  const refresh = () => queryClient.invalidateQueries({ queryKey: checkKey(storeId, checkId) })
  return {
    addWz: useMutation({
      mutationFn: () => api<BakeryWz>(`${path(storeId)}/${checkId}/wz`, { method: 'POST' }),
      onSuccess: refresh,
    }),
    saveWz: useMutation({
      mutationFn: ({ wzId, form }: { wzId: string; form: BakeryWzForm }) =>
        api<BakeryWz>(`${path(storeId)}/${checkId}/wz/${wzId}`, { method: 'PUT', json: form }),
      onSuccess: refresh,
    }),
    /** Z `apply` serwer od razu przenosi ilość pozycji do wybranego artykułu w WZ. */
    assign: useMutation({
      mutationFn: ({ wzId, lineId, productId }: { wzId: string; lineId: string; productId: string | null }) =>
        api<BakeryWz>(`${path(storeId)}/${checkId}/wz/${wzId}/scan/lines/${lineId}?apply=true`, {
          method: 'PUT',
          json: { productId },
        }),
      onSuccess: refresh,
    }),
  }
}

/** Nowa weryfikacja od bonu (bon już w innej oddaje tamtą) albo bez bonu. */
export function useStartBakeryCheck(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (body: { supplierId: string; documentId?: string }) =>
      api<BakeryCheck>(path(storeId), { method: 'POST', json: body }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: bakeryKey(storeId) }),
  })
}

/**
 * Zdjęcie WZ wysyłane i czytane w tle: telefon wgrywa skan, AI go czyta, a ilości trafiają od razu do WZ. W tym
 * czasie można fotografować następne WZ; lista żyje poza ekranem, więc wyjście z niego nie gubi wysyłki.
 */
export type WzPhoto = {
  wzId: string
  storeId: string
  checkId: string
  photo: PickedImage
  step: 'sending' | 'reading'
  error: string | null
}

let photos: WzPhoto[] = []
const listeners = new Set<() => void>()

function setPhotos(next: WzPhoto[]) {
  photos = next
  listeners.forEach((listener) => listener())
}

const update = (wzId: string, change: Partial<WzPhoto>) =>
  setPhotos(photos.map((item) => (item.wzId === wzId ? { ...item, ...change } : item)))

export function useWzPhotos(checkId: string) {
  const all = useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => photos,
  )
  return all.filter((item) => item.checkId === checkId)
}

async function process(queryClient: QueryClient, job: WzPhoto) {
  const base = `${path(job.storeId)}/${job.checkId}/wz/${job.wzId}`
  try {
    if (job.step === 'sending') {
      const form = new FormData()
      form.append('file', filePart(job.photo.uri, job.photo.name, job.photo.type))
      await api<BakeryWz>(`${base}/scan`, { method: 'PUT', form, timeoutMs: UPLOAD_TIMEOUT_MS })
      update(job.wzId, { step: 'reading' })
      void queryClient.invalidateQueries({ queryKey: checkKey(job.storeId, job.checkId) })
    }
    await api(`${base}/scan/read?apply=true`, { method: 'POST', timeoutMs: READ_TIMEOUT_MS })
    setPhotos(photos.filter((item) => item.wzId !== job.wzId))
  } catch (e) {
    const fallback =
      job.step === 'sending' ? 'Nie udało się wysłać zdjęcia. Sprawdź połączenie.' : 'Nie udało się odczytać zdjęcia.'
    update(job.wzId, { error: e instanceof ApiError ? e.message : fallback })
  } finally {
    await queryClient.invalidateQueries({ queryKey: checkKey(job.storeId, job.checkId) })
  }
}

/** Zdjęcie do WZ: wysyła i czyta w tle, od razu wraca. */
export function sendWzPhoto(
  queryClient: QueryClient,
  storeId: string,
  checkId: string,
  wzId: string,
  photo: PickedImage,
) {
  const job: WzPhoto = { wzId, storeId, checkId, photo, step: 'sending', error: null }
  setPhotos([job, ...photos.filter((item) => item.wzId !== wzId)])
  void process(queryClient, job)
}

/** Ponowienie od kroku, na którym się nie udało (wysłane zdjęcie nie idzie drugi raz). */
export function retryWzPhoto(queryClient: QueryClient, wzId: string) {
  const job = photos.find((item) => item.wzId === wzId)
  if (!job) return
  const again = { ...job, error: null }
  update(wzId, { error: null })
  void process(queryClient, again)
}

export function dropWzPhoto(wzId: string) {
  setPhotos(photos.filter((item) => item.wzId !== wzId))
}

/** Zapis WZ z poprawionymi ilościami: pozostałe wiersze idą bez zmian. */
export function wzForm(
  wz: BakeryWz,
  changes: Record<string, { quantity: number | null; returnQuantity: number | null }>,
): BakeryWzForm {
  return {
    number: wz.number,
    deliveryDate: wz.deliveryDate,
    lines: wz.lines.map((line) => {
      const changed = changes[line.article.productId]
      return {
        productId: line.article.productId,
        quantity: changed ? changed.quantity : line.quantity,
        scannedQuantity: line.scannedQuantity,
        returnQuantity: changed ? changed.returnQuantity : line.returnQuantity,
        scannedReturnQuantity: line.scannedReturnQuantity,
        manual: line.manual,
      }
    }),
  }
}

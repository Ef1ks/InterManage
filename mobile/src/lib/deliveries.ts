import { Directory, File, Paths } from 'expo-file-system'
import { ImageManipulator, SaveFormat } from 'expo-image-manipulator'
import * as ImagePicker from 'expo-image-picker'
import { useSyncExternalStore } from 'react'
import { useMutation, useQuery, type QueryClient } from '@tanstack/react-query'

import { api, ApiError, filePart } from './api'
import { newClientId } from './chat-outbox'
import type {
  DeliveryCategory,
  DeliveryKind,
  DeliveryPhotoKind,
  DeliveryScan,
  DeliverySupplier,
  DiscrepancyResolution,
  IntakeDelivery,
} from './types'

/*
 * Przyjęcie dostaw z telefonu. Zdjęcie dokumentu idzie od razu do odczytu dostawcy (AI), a cała dostawa trafia do
 * kolejki w telefonie: kolejka wysyła zdjęcia i dostawę, gdy jest sieć (w magazynie bywa słaby zasięg), i przetrwa
 * zamknięcie aplikacji. Dostawa ma identyfikator nadany tutaj, więc ponowienie po zerwanej odpowiedzi nie tworzy
 * drugiej.
 */

const path = (storeId: string) => `/stores/${storeId}/deliveries`
const key = (storeId: string) => ['stores', storeId, 'deliveries'] as const

/** Odczyt małym modelem trwa kilka sekund; przy słabym zasięgu dłużej. */
const SCAN_TIMEOUT_MS = 60_000

/** Norma temperatury towaru w °C, jak na serwerze (rejestr temperatur). */
export const CHILLED_MAX = 8
export const FROZEN_MAX = -15

export const DELIVERY_CATEGORIES: { value: DeliveryCategory; label: string }[] = [
  { value: 'STANDARD', label: 'Zwykła' },
  { value: 'COST', label: 'Kosztowe' },
  { value: 'FREE', label: 'Gratis' },
  { value: 'BASE', label: 'Baza' },
]

/** Tyle zdjęć przyjmie serwer w jednej dostawie. */
export const MAX_DELIVERY_PHOTOS = 20

/**
 * Zdjęcie gotowe do wysłania (zmniejszone, JPEG). `rotation`: o ile stopni w prawo obrócić je przy pokazywaniu; plik
 * zostaje bez zmian. Bez niej (kolejka sprzed aktualizacji aplikacji) serwer zostawia swój odczyt.
 */
export type DeliveryPhoto = { uri: string; kind: DeliveryPhotoKind; photoId: string | null; rotation?: number }

/**
 * Zdjęcie z aparatu albo najwyżej `limit` zdjęć z galerii, zmniejszone, żeby mało ważyło (zdjęcia trzymamy 60 dni): dokument dłuższy bok
 * 1600 px (musi dać się przeczytać), paleta i paczka 1024 px, JPEG 0,7. `null`: brak zgody; pusta lista: rezygnacja.
 */
export async function takeDeliveryPhotos(
  source: 'camera' | 'library',
  kind: DeliveryPhotoKind,
  limit: number,
): Promise<DeliveryPhoto[] | null> {
  const permission =
    source === 'camera'
      ? await ImagePicker.requestCameraPermissionsAsync()
      : await ImagePicker.requestMediaLibraryPermissionsAsync()
  if (!permission.granted) return null
  const options: ImagePicker.ImagePickerOptions = { mediaTypes: ['images'], quality: 1 }
  const result =
    source === 'camera'
      ? await ImagePicker.launchCameraAsync(options)
      : await ImagePicker.launchImageLibraryAsync({
          ...options,
          allowsMultipleSelection: true,
          selectionLimit: limit,
          orderedSelection: true,
        })
  if (result.canceled) return []
  const photos: DeliveryPhoto[] = []
  // Po kolei, nie naraz: kilka dużych zdjęć w pamięci zamyka aplikację na słabszych telefonach. Android bez
  // systemowego wyboru zdjęć pomija limit, dlatego slice.
  for (const asset of result.assets.slice(0, limit)) photos.push(await shrink(asset, kind))
  return photos
}

async function shrink(asset: ImagePicker.ImagePickerAsset, kind: DeliveryPhotoKind): Promise<DeliveryPhoto> {
  const maxSide = kind === 'DOCUMENT' ? 1600 : 1024
  const context = ImageManipulator.manipulate(asset.uri)
  if (Math.max(asset.width, asset.height) > maxSide) {
    context.resize(asset.width >= asset.height ? { width: maxSide } : { height: maxSide })
  }
  const image = await context.renderAsync()
  const saved = await image.saveAsync({ compress: 0.7, format: SaveFormat.JPEG })
  return { uri: saved.uri, kind, photoId: null, rotation: 0 }
}

/** Zdjęcie dokumentu do odczytu dostawcy; zdjęcie zostaje na serwerze (jego id idzie potem z dostawą). */
export function useScanDeliveryDocument(storeId: string) {
  return useMutation({
    mutationFn: (photo: DeliveryPhoto) => {
      const form = new FormData()
      form.append('file', filePart(photo.uri, 'dokument.jpg', 'image/jpeg'))
      return api<DeliveryScan>(`${path(storeId)}/scan`, { method: 'POST', form, timeoutMs: SCAN_TIMEOUT_MS })
    },
  })
}

/** Lista dostawców sklepu (słownik, każdy z dostępem do sklepu). */
export function useSuppliers(storeId: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'suppliers'],
    queryFn: () => api<DeliverySupplier[]>(`/stores/${storeId}/suppliers`),
    staleTime: 10 * 60_000,
  })
}

/** Dostawy sklepu z ostatnich 30 dni. */
export function useIntakeDeliveries(storeId: string | undefined) {
  return useQuery({
    queryKey: [...key(storeId ?? ''), 'list'],
    queryFn: () => api<IntakeDelivery[]>(path(storeId!)),
    enabled: storeId !== undefined,
  })
}

/** Dostawa do wysłania (bez zdjęć, te idą osobno). */
export type DeliveryForm = {
  kind: DeliveryKind
  /** Brak: dostawa z kolejki sprzed aktualizacji aplikacji, serwer bierze ją za zwykłą. */
  category?: DeliveryCategory
  supplierId: string | null
  supplierName: string | null
  supplierNip: string | null
  supplierRecognized: boolean
  documentNumber: string | null
  documentDate: string | null
  description: string | null
  quantitiesMatch: boolean
  discrepancyNote: string | null
  discrepancyResolution: DiscrepancyResolution | null
  chilledTemperature: number | null
  frozenTemperature: number | null
}

export type QueuedDelivery = {
  id: string
  storeId: string
  userId: string
  /** Do pokazania w kolejce, np. nazwa dostawcy. */
  label: string
  form: DeliveryForm
  photos: DeliveryPhoto[]
  createdAt: string
  state: 'sending' | 'waiting' | 'failed'
  error: string | null
}

const FILE = new File(Paths.document, 'delivery-outbox.json')
const IMAGES = new Directory(Paths.document, 'delivery-outbox')
const RETRY_MIN_MS = 5_000
const RETRY_MAX_MS = 120_000

let entries: QueuedDelivery[] = []
const listeners = new Set<() => void>()
let queryClient: QueryClient | null = null
let userId: string | null = null
let loaded: Promise<void> | null = null
let running = false
let retryTimer: ReturnType<typeof setTimeout> | undefined
let retryDelay = RETRY_MIN_MS
let writing: Promise<void> = Promise.resolve()

function update(next: QueuedDelivery[]) {
  entries = next
  listeners.forEach((listener) => listener())
  const snapshot = JSON.stringify(entries)
  writing = writing.then(() => FILE.write(snapshot)).catch(() => undefined)
}

function patch(id: string, change: Partial<QueuedDelivery>) {
  update(entries.map((entry) => (entry.id === id ? { ...entry, ...change } : entry)))
}

/** Dostawy w kolejce telefonu. */
export function useDeliveryOutbox() {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => entries,
  )
}

/** Po zalogowaniu: kolejka z poprzedniego uruchomienia; „wysyłane” wtedy czekają na ponowienie. */
export function startDeliveryOutbox(client: QueryClient, user: string | null) {
  queryClient = client
  userId = user
  if (!user) return
  loaded ??= (async () => {
    try {
      if (FILE.exists) {
        const saved = JSON.parse(await FILE.text()) as QueuedDelivery[]
        if (Array.isArray(saved)) {
          entries = saved.map((entry) => (entry.state === 'sending' ? { ...entry, state: 'waiting' } : entry))
          listeners.forEach((listener) => listener())
        }
      }
    } catch {
      // Uszkodzony plik kolejki: zaczynamy od pustej.
    }
  })()
  void loaded.then(() => flushDeliveryOutbox())
}

/** Dodaje dostawę do kolejki i od razu próbuje ją wysłać. Zdjęcia kopiuje, bo pliki z aparatu są w pamięci podręcznej. */
export async function enqueueDelivery(input: Omit<QueuedDelivery, 'id' | 'createdAt' | 'state' | 'error'>) {
  userId ??= input.userId
  const id = newClientId()
  const photos: DeliveryPhoto[] = []
  IMAGES.create({ intermediates: true, idempotent: true })
  for (const [index, photo] of input.photos.entries()) {
    if (photo.photoId) {
      photos.push(photo)
      continue
    }
    try {
      const copy = new File(IMAGES, `${id}-${index}.jpg`)
      await new File(photo.uri).copy(copy)
      photos.push({ ...photo, uri: copy.uri })
    } catch {
      photos.push(photo)
    }
  }
  if (loaded) await loaded
  update([...entries, { ...input, photos, id, createdAt: new Date().toISOString(), state: 'sending', error: null }])
  void flushDeliveryOutbox()
}

export function retryDelivery(id: string) {
  patch(id, { state: 'waiting', error: null })
  retryDelay = RETRY_MIN_MS
  void flushDeliveryOutbox()
}

/** Dłużej niż pasek „Przywróć”, żeby zdjęcia na pewno jeszcze były. */
const KEEP_REMOVED_MS = 20_000

/** Zdejmuje dostawę z kolejki. Zwraca przywrócenie: zdjęcia kasują się dopiero po chwili. */
export function removeQueuedDelivery(id: string): () => void {
  const entry = entries.find((item) => item.id === id)
  if (!entry) return () => undefined
  update(entries.filter((item) => item.id !== id))
  const timer = setTimeout(() => deleteImages(entry), KEEP_REMOVED_MS)
  return () => {
    clearTimeout(timer)
    if (!entries.some((item) => item.id === id)) update([...entries, entry])
  }
}

/**
 * Wysyła kolejkę po kolei: najpierw zdjęcia bez id, potem dostawę. Brak sieci, błąd serwera albo wygasłe logowanie
 * zatrzymują wysyłkę i ponawiają ją później; odmowa (inne 4xx) oznacza tylko tę dostawę jako niewysłaną.
 */
export async function flushDeliveryOutbox() {
  if (running) return
  if (loaded) await loaded
  running = true
  clearTimeout(retryTimer)
  try {
    for (;;) {
      const entry = entries.find((item) => item.state !== 'failed' && item.userId === userId)
      if (!entry) {
        retryDelay = RETRY_MIN_MS
        return
      }
      patch(entry.id, { state: 'sending' })
      try {
        await send(entry)
        update(entries.filter((item) => item.id !== entry.id))
        deleteImages(entry)
        void queryClient?.invalidateQueries({ queryKey: key(entry.storeId) })
        retryDelay = RETRY_MIN_MS
      } catch (error) {
        if (retryable(error)) {
          patch(entry.id, { state: 'waiting', error: describe(error) })
          retryTimer = setTimeout(() => void flushDeliveryOutbox(), retryDelay)
          retryDelay = Math.min(retryDelay * 2, RETRY_MAX_MS)
          return
        }
        patch(entry.id, {
          state: 'failed',
          error: error instanceof ApiError ? error.message : 'Nie udało się wysłać dostawy.',
        })
      }
    }
  } finally {
    running = false
  }
}

async function send(entry: QueuedDelivery) {
  for (const [index, photo] of entry.photos.entries()) {
    if (photo.photoId) continue
    const form = new FormData()
    form.append('file', filePart(photo.uri, `dostawa-${index + 1}.jpg`, 'image/jpeg'))
    form.append('kind', photo.kind)
    const sent = await api<{ photoId: string }>(`${path(entry.storeId)}/photos`, { method: 'POST', form })
    // Id zapisane od razu: po zerwaniu połączenia zdjęcie nie idzie drugi raz.
    const current = entries.find((item) => item.id === entry.id)
    if (current) {
      const photos = current.photos.map((item, i) => (i === index ? { ...item, photoId: sent.photoId } : item))
      patch(entry.id, { photos })
      entry = { ...entry, photos }
    }
  }
  const photoRotations = Object.fromEntries(
    entry.photos.filter((photo) => photo.rotation !== undefined).map((photo) => [photo.photoId, photo.rotation]),
  )
  await api<IntakeDelivery>(path(entry.storeId), {
    method: 'POST',
    json: { ...entry.form, id: entry.id, photoIds: entry.photos.map((photo) => photo.photoId), photoRotations },
  })
}

function deleteImages(entry: QueuedDelivery) {
  for (const photo of entry.photos) {
    if (!photo.uri.includes('delivery-outbox')) continue
    try {
      new File(photo.uri).delete()
    } catch {
      // Plik już usunięty.
    }
  }
}

function describe(error: unknown): string {
  if (error instanceof ApiError) return error.status > 0 ? `${error.message} (kod ${error.status})` : error.message
  return error instanceof Error ? error.message : String(error)
}

function retryable(error: unknown) {
  if (!(error instanceof ApiError)) return true
  const { status } = error
  return status === 0 || status === 401 || status === 429 || status >= 500
}

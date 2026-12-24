import { useSyncExternalStore } from 'react'
import type { InfiniteData, QueryClient } from '@tanstack/react-query'

import { api, ApiError } from '@/lib/api'
import type { ChatMessage, ChatThread } from '@/lib/types'

import { rememberSentImages } from './image-files'

/*
 * Wysyłka bez sieci (jak w WhatsAppie). Wiadomość trafia najpierw do kolejki w przeglądarce i od razu stoi w rozmowie,
 * a kolejka wysyła ją, gdy jest sieć: od razu, po powrocie sieci (`online`), po powrocie do karty, po połączeniu
 * strumienia na żywo i co jakiś czas. Kolejka leży w IndexedDB razem z plikami (IndexedDB przechowuje pliki w całości),
 * więc przetrwa odświeżenie strony. Inne karty dowiadują się o zmianach przez `BroadcastChannel`.
 *
 * Każda wiadomość ma identyfikator nadany tutaj (`clientId`): serwer z tym samym identyfikatorem oddaje zapisaną
 * wiadomość, więc ponowienie po zerwanej odpowiedzi (albo wysyłka tej samej wiadomości z dwóch kart) nie dodaje jej
 * drugi raz. Wiadomości idą po kolei, od najstarszej.
 */

export type OutboxState = 'sending' | 'waiting' | 'failed'

export type OutboxEntry = {
  clientId: string
  conversationId: string
  body: string
  mentions: string[]
  replyTo: ChatMessage | null
  files: File[]
  /** Wiadomość głosowa: jedyny plik to nagranie. */
  voice?: { durationMs: number; waveform: string } | null
  author: { id: string; name: string; avatarUrl: string | null }
  createdAt: string
  state: OutboxState
  /** Powód odrzucenia przez serwer (stan `failed`); taka wiadomość czeka na „Ponów” albo „Usuń”. */
  error: string | null
}

const DB_NAME = 'intermanage-chat'
const STORE = 'outbox'
const RETRY_MIN_MS = 3_000
const RETRY_MAX_MS = 60_000
const LOCK = 'intermanage.chatOutbox'

let entries: OutboxEntry[] = []
const listeners = new Set<() => void>()
let queryClient: QueryClient | null = null
let userId: string | null = null
let running = false
let retryTimer: ReturnType<typeof setTimeout> | undefined
let retryDelay = RETRY_MIN_MS
let started = false
const channel = typeof BroadcastChannel === 'function' ? new BroadcastChannel('intermanage.chatOutbox') : null

function emit() {
  listeners.forEach((listener) => listener())
}

// ---------------------------------------------------------------- IndexedDB

let opening: Promise<IDBDatabase> | null = null

function db(): Promise<IDBDatabase> {
  opening ??= new Promise((resolve, reject) => {
    const request = indexedDB.open(DB_NAME, 1)
    request.onupgradeneeded = () => request.result.createObjectStore(STORE, { keyPath: 'clientId' })
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error)
  })
  return opening
}

async function run<T>(mode: IDBTransactionMode, action: (store: IDBObjectStore) => IDBRequest<T>): Promise<T> {
  const database = await db()
  return new Promise<T>((resolve, reject) => {
    const request = action(database.transaction(STORE, mode).objectStore(STORE))
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error)
  })
}

/** Zapis w tle: brak IndexedDB (tryb prywatny) zostawia kolejkę tylko w pamięci karty. */
function store(entry: OutboxEntry) {
  void run('readwrite', (objects) => objects.put(entry))
    .then(() => channel?.postMessage('changed'))
    .catch(() => undefined)
}

/**
 * Zmiana stanu wpisu (np. „nie wysłano”) zapisuje się tylko, gdy wpis jest jeszcze w bazie: inna karta mogła go już
 * wysłać i usunąć, a zwykły `put` zapisałby wysłaną wiadomość z powrotem.
 */
function storeExisting(entry: OutboxEntry) {
  void db()
    .then(
      (database) =>
        new Promise<void>((resolve, reject) => {
          const transaction = database.transaction(STORE, 'readwrite')
          const objects = transaction.objectStore(STORE)
          const found = objects.get(entry.clientId)
          found.onsuccess = () => {
            if (found.result) objects.put(entry)
          }
          transaction.oncomplete = () => resolve()
          transaction.onerror = () => reject(transaction.error)
        }),
    )
    .then(() => channel?.postMessage('changed'))
    .catch(() => undefined)
}

function forget(clientId: string) {
  void run('readwrite', (objects) => objects.delete(clientId))
    .then(() => channel?.postMessage('changed'))
    .catch(() => undefined)
}

async function reload() {
  try {
    const saved = await run<OutboxEntry[]>('readonly', (objects) => objects.getAll())
    const order = (entry: OutboxEntry) => entry.createdAt
    entries = saved.sort((a, b) => order(a).localeCompare(order(b)))
    emit()
  } catch {
    // Bez IndexedDB: kolejka tylko w pamięci karty.
  }
}

// ---------------------------------------------------------------- stan

function set(next: OutboxEntry[]) {
  entries = next
  emit()
}

function patch(clientId: string, change: Partial<OutboxEntry>) {
  let changed: OutboxEntry | null = null
  set(
    entries.map((entry) => {
      if (entry.clientId !== clientId) return entry
      changed = { ...entry, ...change }
      return changed
    }),
  )
  if (changed) storeExisting(changed)
}

/** Wszystkie wiadomości w kolejce (rozmowa filtruje swoje). Ta sama tablica do kolejnej zmiany. */
export function useOutbox() {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => entries,
  )
}

/**
 * Po zalogowaniu (raz na kartę): wczytuje kolejkę i pilnuje wysyłki. Kolejka wysyła tylko wiadomości zalogowanego
 * konta, więc po przełączeniu konta cudze czekają na powrót tamtego.
 */
export function startOutbox(client: QueryClient, user: string | null) {
  queryClient = client
  userId = user
  if (!user) return
  if (!started) {
    started = true
    window.addEventListener('online', () => void flushOutbox(true))
    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'visible') void flushOutbox()
    })
    if (channel) channel.onmessage = () => void reload()
  }
  // Wysyłka wczytuje kolejkę z IndexedDB; „wysyłane” z poprzedniej strony (przerwane odświeżeniem) idą od nowa.
  void flushOutbox()
}

/** `crypto.randomUUID` działa tylko na https i localhost (lokalnie bez certyfikatu strona stoi na http). */
export function newClientId(): string {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID()
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}

/** Dodaje wiadomość do kolejki i od razu próbuje ją wysłać. */
export function enqueueMessage(input: Omit<OutboxEntry, 'clientId' | 'createdAt' | 'state' | 'error'>) {
  const entry: OutboxEntry = {
    ...input,
    clientId: newClientId(),
    createdAt: new Date().toISOString(),
    state: 'sending',
    error: null,
  }
  set([...entries, entry])
  store(entry)
  void flushOutbox()
}

/** „Ponów” przy odrzuconej albo czekającej wiadomości. */
export function retryMessage(clientId: string) {
  patch(clientId, { state: 'waiting', error: null })
  void flushOutbox(true)
}

type DraftListener = (conversationId: string, body: string) => void
const draftListeners = new Set<DraftListener>()

/** Tekst usuniętej niewysłanej wiadomości wraca do pola pisania rozmowy. */
export function requestDraft(conversationId: string, body: string) {
  draftListeners.forEach((listener) => listener(conversationId, body))
}

export function onDraftRequest(listener: DraftListener) {
  draftListeners.add(listener)
  return () => {
    draftListeners.delete(listener)
  }
}

/** „Usuń” niewysłaną wiadomość (zwraca ją, żeby dało się przywrócić tekst w polu). */
export function removeMessage(clientId: string) {
  const entry = entries.find((item) => item.clientId === clientId) ?? null
  set(entries.filter((item) => item.clientId !== clientId))
  forget(clientId)
  return entry
}

/**
 * Wysyła kolejkę po kolei. Brak sieci, błąd serwera (5xx, 429), zapora albo wylogowanie zatrzymują wysyłkę i ponawiają
 * ją później; odmowa (inne 4xx) oznacza tylko tę wiadomość jako niewysłaną, a kolejne idą dalej.
 * `now` = sieć właśnie wróciła albo ktoś kliknął „Ponów”: przerwa między próbami zaczyna się od nowa.
 */
export async function flushOutbox(now = false) {
  if (now) retryDelay = RETRY_MIN_MS
  if (running || !userId) return
  running = true
  clearTimeout(retryTimer)
  try {
    // Wysyła jedna karta naraz. Po powrocie sieci albo po ponownym połączeniu strumienia każda karta zaczyna wysyłkę
    // w tej samej chwili, a ta sama wiadomość z dwóch kart dawała w drugiej 409 i „nie wysłano” przy wysłanej.
    if ('locks' in navigator) await navigator.locks.request(LOCK, drain)
    else await drain()
  } finally {
    running = false
  }
}

async function drain() {
  // Stan po innych kartach: wiadomość wysłana tam w międzyczasie już zniknęła z bazy.
  await reload()
  // Kolejność liczy się tylko w rozmowie: wiadomość, która czeka na ponowienie, wstrzymuje swoją rozmowę, a pozostałe
  // idą dalej. Wcześniej jedna zawieszona wiadomość (np. w innej rozmowie, sprzed odświeżenia strony) trzymała całą
  // kolejkę, a nowa wiadomość czekała na kolejne próby tamtej (3, 6, 12 s…).
  const held = new Set<string>()
  const retryLater = () => {
    retryTimer = setTimeout(() => void flushOutbox(), retryDelay)
    retryDelay = Math.min(retryDelay * 2, RETRY_MAX_MS)
  }
  for (;;) {
    const entry = entries.find(
      (item) => item.state !== 'failed' && item.author.id === userId && !held.has(item.conversationId),
    )
    if (!entry) {
      if (held.size > 0) retryLater()
      else retryDelay = RETRY_MIN_MS
      return
    }
    patch(entry.clientId, { state: 'sending' })
    try {
      const message = await send(entry)
      set(entries.filter((item) => item.clientId !== entry.clientId))
      forget(entry.clientId)
      rememberSentImages(message.attachments, entry.files)
      placeInThread(entry.conversationId, message)
    } catch (error) {
      if (retryable(error)) {
        patch(entry.clientId, { state: 'waiting' })
        // Wylogowanie, limit zapytań i zapora dotyczą każdej rozmowy: czekamy z całą kolejką.
        if (stopsQueue(error)) {
          retryLater()
          return
        }
        held.add(entry.conversationId)
        continue
      }
      patch(entry.clientId, {
        state: 'failed',
        error: error instanceof ApiError ? error.message : 'Nie udało się wysłać.',
      })
    }
  }
}

/** Brak sieci (fetch odrzuca bez odpowiedzi), serwer chwilowo niedostępny, zapora albo wylogowanie. */
function retryable(error: unknown) {
  if (!(error instanceof ApiError)) return true
  const { status } = error
  return status === 0 || status === 401 || status === 429 || status >= 500 || error.problem.blocked === true
}

function stopsQueue(error: unknown) {
  return error instanceof ApiError && (error.status === 401 || error.status === 429 || error.problem.blocked === true)
}

function send(entry: OutboxEntry) {
  const formData = new FormData()
  formData.append('body', entry.body)
  formData.append('clientId', entry.clientId)
  if (entry.replyTo) formData.append('replyToId', entry.replyTo.id)
  entry.files.forEach((file) => formData.append('files', file, file.name))
  entry.mentions.forEach((token) => formData.append('mentions', token))
  if (entry.voice) {
    formData.append('voice', 'true')
    formData.append('durationMs', String(entry.voice.durationMs))
    formData.append('waveform', entry.voice.waveform)
  }
  return api<ChatMessage>(`/chat/conversations/${entry.conversationId}/messages`, { method: 'POST', formData })
}

/** Wysłana wiadomość od razu w rozmowie (bez czekania na odświeżenie), potem lista i licznik. */
function placeInThread(conversationId: string, message: ChatMessage) {
  if (!queryClient) return
  queryClient.setQueryData<InfiniteData<ChatThread, string | null>>(['chat', 'thread', conversationId], (data) => {
    if (!data || data.pages.length === 0) return data
    if (data.pages.some((page) => page.messages.some((item) => item.id === message.id))) return data
    const [newest, ...rest] = data.pages
    return { ...data, pages: [{ ...newest, messages: [...newest.messages, message] }, ...rest] }
  })
  void queryClient.invalidateQueries({ queryKey: ['chat', 'conversations'] })
  void queryClient.invalidateQueries({ queryKey: ['chat', 'unread'] })
  void queryClient.invalidateQueries({ queryKey: ['chat', 'media', conversationId] })
}

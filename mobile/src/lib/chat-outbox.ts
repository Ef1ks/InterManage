import { Directory, File, Paths } from 'expo-file-system'
import { useSyncExternalStore } from 'react'
import type { InfiniteData, QueryClient } from '@tanstack/react-query'

import { api, ApiError, filePart } from './api'
import type { PickedImage } from './chat-images'
import type { ChatMessage, ChatReply, ChatThread } from './types'

/*
 * Wysyłka bez sieci (jak w WhatsAppie). Wiadomość trafia najpierw do kolejki w telefonie i od razu stoi w rozmowie,
 * a kolejka wysyła ją, gdy jest sieć: od razu, po połączeniu strumienia na żywo, po powrocie aplikacji na ekran i co
 * jakiś czas. Kolejka i kopie zdjęć leżą w folderze dokumentów aplikacji, więc przetrwają zamknięcie aplikacji.
 *
 * Każda wiadomość ma identyfikator nadany tutaj (`clientId`): serwer z tym samym identyfikatorem oddaje zapisaną
 * wiadomość, więc ponowienie po zerwanej odpowiedzi nie dodaje jej drugi raz. Wiadomości jednej rozmowy idą po kolei.
 */

export type OutboxState = 'sending' | 'waiting' | 'failed'

export type OutboxEntry = {
  clientId: string
  conversationId: string
  body: string
  mentions: string[]
  images: PickedImage[]
  /** Odpowiedź na wiadomość (podgląd w dymku, zanim wiadomość dojdzie). Starsze wpisy kolejki jej nie mają. */
  replyTo?: ChatReply | null
  author: { id: string; name: string; avatarUrl: string | null }
  createdAt: string
  state: OutboxState
  /** Powód odrzucenia przez serwer (stan `failed`); taka wiadomość czeka na „Ponów” albo „Usuń”. */
  error: string | null
}

const FILE = new File(Paths.document, 'chat-outbox.json')
const IMAGES = new Directory(Paths.document, 'chat-outbox')
const RETRY_MIN_MS = 3_000
const RETRY_MAX_MS = 60_000

let entries: OutboxEntry[] = []
const listeners = new Set<() => void>()
let queryClient: QueryClient | null = null
/** Zalogowane konto: kolejka wysyła tylko jego wiadomości (po wylogowaniu cudze czekają na powrót tego konta). */
let userId: string | null = null
let loaded: Promise<void> | null = null
let running = false
let retryTimer: ReturnType<typeof setTimeout> | undefined
let retryDelay = RETRY_MIN_MS

function emit() {
  listeners.forEach((listener) => listener())
}

/** Zapisy pliku po kolei: równoległe mogły skończyć się w innej kolejności i starszy stan nadpisywał nowszy. */
let writing: Promise<void> = Promise.resolve()

function update(next: OutboxEntry[]) {
  entries = next
  emit()
  const snapshot = JSON.stringify(entries)
  writing = writing.then(() => FILE.write(snapshot)).catch(() => undefined)
}

function patch(clientId: string, change: Partial<OutboxEntry>) {
  update(entries.map((entry) => (entry.clientId === clientId ? { ...entry, ...change } : entry)))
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

/** Po zalogowaniu: kolejka z poprzedniego uruchomienia; „wysyłane” wtedy czekają na ponowienie. */
export function startOutbox(client: QueryClient, user: string | null) {
  queryClient = client
  userId = user
  if (!user) return
  loaded ??= (async () => {
    try {
      if (FILE.exists) {
        const saved = JSON.parse(await FILE.text()) as OutboxEntry[]
        if (Array.isArray(saved)) {
          entries = saved.map((entry) => (entry.state === 'sending' ? { ...entry, state: 'waiting' } : entry))
          emit()
        }
      }
    } catch {
      // Uszkodzony plik kolejki: zaczynamy od pustej.
    }
  })()
  void loaded.then(() => flushOutbox())
}

export function newClientId(): string {
  const random = globalThis.crypto?.randomUUID?.()
  if (random) return random
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (char) => {
    const value = (Math.random() * 16) | 0
    return (char === 'x' ? value : (value & 0x3) | 0x8).toString(16)
  })
}

/** Dodaje wiadomość do kolejki i od razu próbuje ją wysłać. Zdjęcia kopiuje, bo pliki z aparatu są w pamięci podręcznej. */
export async function enqueueMessage(input: Omit<OutboxEntry, 'clientId' | 'createdAt' | 'state' | 'error'>) {
  // Autor to zalogowane konto. Bez tego po przeładowaniu samego modułu (Fast Refresh w Metro) kolejka nie znała
  // konta i nowe wiadomości stały na „wysyłanie…”, bo startOutbox nie uruchamia się drugi raz.
  userId ??= input.author.id
  const clientId = newClientId()
  const images: PickedImage[] = []
  if (input.images.length > 0) {
    IMAGES.create({ intermediates: true, idempotent: true })
    for (const [index, image] of input.images.entries()) {
      try {
        const extension = image.type === 'image/gif' ? '.gif' : '.jpg'
        const copy = new File(IMAGES, `${clientId}-${index}${extension}`)
        await new File(image.uri).copy(copy)
        images.push({ ...image, uri: copy.uri })
      } catch {
        images.push(image)
      }
    }
  }
  if (loaded) await loaded
  update([
    ...entries,
    { ...input, images, clientId, createdAt: new Date().toISOString(), state: 'sending', error: null },
  ])
  void flushOutbox()
}

/** „Ponów” przy odrzuconej wiadomości. */
export function retryMessage(clientId: string) {
  patch(clientId, { state: 'waiting', error: null })
  retryDelay = RETRY_MIN_MS
  void flushOutbox()
}

/** „Usuń” niewysłaną wiadomość (zwraca ją, żeby dało się wpisać tekst ponownie). */
export function removeMessage(clientId: string) {
  const entry = entries.find((item) => item.clientId === clientId)
  update(entries.filter((item) => item.clientId !== clientId))
  if (entry) deleteImages(entry)
  return entry ?? null
}

/**
 * Wysyła kolejkę po kolei. Brak sieci, błąd serwera (5xx, 429) albo wygasłe logowanie zatrzymują wysyłkę i ponawiają
 * ją później; odmowa (inne 4xx) oznacza tylko tę wiadomość jako niewysłaną, a kolejne idą dalej.
 */
export async function flushOutbox() {
  if (running) return
  if (loaded) await loaded
  running = true
  clearTimeout(retryTimer)
  try {
    for (;;) {
      const entry = entries.find((item) => item.state !== 'failed' && item.author.id === userId)
      if (!entry) {
        retryDelay = RETRY_MIN_MS
        return
      }
      patch(entry.clientId, { state: 'sending' })
      try {
        const message = await send(entry)
        update(entries.filter((item) => item.clientId !== entry.clientId))
        keepSentImages(entry, message)
        deleteImages(entry)
        placeInThread(entry.conversationId, message)
        retryDelay = RETRY_MIN_MS
      } catch (error) {
        if (retryable(error)) {
          // Powód zostaje przy wiadomości: dotknięcie „czeka na sieć” go pokazuje (inaczej nie wiadomo, czemu stoi).
          patch(entry.clientId, { state: 'waiting', error: describe(error) })
          retryTimer = setTimeout(() => void flushOutbox(), retryDelay)
          retryDelay = Math.min(retryDelay * 2, RETRY_MAX_MS)
          return
        }
        patch(entry.clientId, {
          state: 'failed',
          error: error instanceof ApiError ? error.message : 'Nie udało się wysłać.',
        })
      }
    }
  } finally {
    running = false
  }
}

/** Brak sieci, serwer chwilowo niedostępny albo wygasłe logowanie (jak w przeglądarce): wiadomość czeka. */
function describe(error: unknown): string {
  if (error instanceof ApiError) return error.status > 0 ? `${error.message} (kod ${error.status})` : error.message
  return error instanceof Error ? error.message : String(error)
}

function retryable(error: unknown) {
  if (!(error instanceof ApiError)) return true
  const { status } = error
  return status === 0 || status === 401 || status === 429 || status >= 500
}

function send(entry: OutboxEntry) {
  const path = `/chat/conversations/${entry.conversationId}/messages`
  if (entry.images.length === 0) {
    return api<ChatMessage>(path, {
      method: 'POST',
      json: { body: entry.body, mentions: entry.mentions, replyToId: entry.replyTo?.id, clientId: entry.clientId },
    })
  }
  const form = new FormData()
  if (entry.body) form.append('body', entry.body)
  form.append('clientId', entry.clientId)
  if (entry.replyTo) form.append('replyToId', entry.replyTo.id)
  entry.mentions.forEach((token) => form.append('mentions', token))
  // Plik jako część dla expo/fetch (filePart w api.ts), nie stara część {uri} z React Native.
  entry.images.forEach((image) => form.append('files', filePart(image.uri, image.name, image.type)))
  return api<ChatMessage>(path, { method: 'POST', form, timeoutMs: 120_000 })
}

/** Wysłana wiadomość od razu w rozmowie (bez czekania na odświeżenie), potem lista i licznik. */
function placeInThread(conversationId: string, message: ChatMessage) {
  if (!queryClient) return
  queryClient.setQueryData<InfiniteData<ChatThread, string | null>>(['chat', 'thread', conversationId], (data) => {
    if (!data || data.pages.length === 0) return data
    const [newest, ...rest] = data.pages
    if (data.pages.some((page) => page.messages.some((item) => item.id === message.id))) return data
    return { ...data, pages: [{ ...newest, messages: [...newest.messages, message] }, ...rest] }
  })
  void queryClient.invalidateQueries({ queryKey: ['chat', 'conversations'] })
  void queryClient.invalidateQueries({ queryKey: ['chat', 'unread'] })
  void queryClient.invalidateQueries({ queryKey: ['chat', 'media', conversationId] })
}

/*
 * Wysłane zdjęcia dymek pokazuje dalej z pliku w telefonie: bez ponownego wczytania z serwera, które dawało pusty
 * prostokąt zaraz po wysłaniu. Kopie idą do pamięci podręcznej (system ją czyści), a po restarcie aplikacji zdjęcie
 * wczytuje się już z serwera.
 */
const SENT = new Directory(Paths.cache, 'chat-sent')
const sentImages = new Map<string, string>()

export function sentImageUri(attachmentId: string): string | null {
  return sentImages.get(attachmentId) ?? null
}

function keepSentImages(entry: OutboxEntry, message: ChatMessage) {
  const left = [...entry.images]
  for (const attachment of message.attachments) {
    if (attachment.kind !== 'IMAGE') continue
    const index = left.findIndex((image) => image.name === attachment.fileName)
    const image = index >= 0 ? left.splice(index, 1)[0] : left.shift()
    if (!image) break
    try {
      SENT.create({ intermediates: true, idempotent: true })
      const file = new File(image.uri)
      const target = new File(SENT, file.name)
      // Synchronicznie: move() jest asynchroniczne, a zaraz potem deleteImages kasuje pliki kolejki (NoSuchFileException).
      file.moveSync(target)
      sentImages.set(attachment.id, target.uri)
    } catch {
      // Bez kopii zdjęcie wczyta się z serwera.
    }
  }
}

function deleteImages(entry: OutboxEntry) {
  entry.images.forEach((image) => {
    if (!image.uri.startsWith(IMAGES.uri)) return
    try {
      new File(image.uri).delete()
    } catch {
      // Plik już zniknął.
    }
  })
}

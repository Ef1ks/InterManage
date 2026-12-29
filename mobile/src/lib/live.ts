import { fetch } from 'expo/fetch'
import { useEffect, useSyncExternalStore } from 'react'
import { AppState } from 'react-native'
import type { QueryClient } from '@tanstack/react-query'

import { currentServer, currentToken } from './api'

/*
 * Wiadomości na żywo w telefonie: ten sam strumień SSE co w przeglądarce (`GET /api/stores/{id}/live`, temat `chat`
 * przychodzi do każdego strumienia konta, w każdym sklepie). React Native nie ma `EventSource`, więc strumień czyta
 * `fetch` z `expo/fetch`, który oddaje treść kawałkami. Połączenie jest otwarte tylko na ekranie (w tle i tak by je
 * zerwał system, wtedy wiadomości dochodzą pushem), po zerwaniu łączy się samo z coraz dłuższą przerwą, a po każdym
 * połączeniu rozmowy odświeżają się raz, żeby nic z przerwy nie zginęło.
 */

export type LiveMessage = Record<string, unknown> & { topic?: string; type?: string }

type Listener = (message: LiveMessage) => void

const listeners = new Set<Listener>()
const stateListeners = new Set<() => void>()
let connected = false

function setConnected(value: boolean) {
  if (connected === value) return
  connected = value
  stateListeners.forEach((listener) => listener())
}

/** Czy strumień działa (rozmowa odpytuje wtedy serwer rzadko, tylko na zapas). */
export function useLiveConnected() {
  return useSyncExternalStore(
    (listener) => {
      stateListeners.add(listener)
      return () => stateListeners.delete(listener)
    },
    () => connected,
  )
}

export const isLiveConnected = () => connected

/** Nasłuch wiadomości (np. „pisze…” w otwartej rozmowie); zwraca odpięcie. */
export function onLiveMessage(listener: Listener) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

const RETRY_MIN_MS = 1_000
const RETRY_MAX_MS = 30_000
/** Serwer pinguje co 20 s; dłuższa cisza znaczy, że połączenie umarło bez błędu (zmiana sieci w telefonie). */
const SILENCE_MS = 50_000

/**
 * Trzyma strumień sklepu, gdy aplikacja jest na ekranie. `onConnected` woła się po każdym (ponownym) połączeniu:
 * odświeżenie tego, co mogło przyjść w przerwie, i wysyłka kolejki wiadomości.
 */
export function useLiveStream(storeId: string | undefined, queryClient: QueryClient, onConnected: () => void) {
  useEffect(() => {
    if (!storeId) return
    let stopped = false
    let controller: AbortController | null = null
    let retryTimer: ReturnType<typeof setTimeout> | undefined
    let silenceTimer: ReturnType<typeof setTimeout> | undefined
    let delay = RETRY_MIN_MS

    const watchSilence = () => {
      clearTimeout(silenceTimer)
      silenceTimer = setTimeout(() => controller?.abort(), SILENCE_MS)
    }

    const connect = async () => {
      clearTimeout(retryTimer)
      const token = currentToken()
      if (stopped || !token || AppState.currentState !== 'active') return
      controller = new AbortController()
      const mine = controller
      // Już samo łączenie ma limit: po zmianie sieci w telefonie `fetch` potrafi wisieć minutami bez błędu.
      watchSilence()
      try {
        const response = await fetch(`${currentServer()}/api/stores/${storeId}/live`, {
          headers: { Accept: 'text/event-stream', Authorization: `Bearer ${token}` },
          signal: mine.signal,
        })
        if (!response.ok || !response.body) throw new Error(`HTTP ${response.status}`)
        setConnected(true)
        delay = RETRY_MIN_MS
        watchSilence()
        onConnected()
        const reader = response.body.getReader()
        const parser = new SseParser((data) => {
          let message: LiveMessage
          try {
            message = JSON.parse(data) as LiveMessage
          } catch {
            return
          }
          if (message.topic === 'chat') invalidateChat(queryClient, message)
          if (message.topic === 'transfer-notes') {
            void queryClient.invalidateQueries({ queryKey: ['stores', storeId, 'transfer-notes'] })
          }
          listeners.forEach((listener) => listener(message))
        })
        for (;;) {
          const { value, done } = await reader.read()
          if (done) break
          watchSilence()
          if (value) parser.push(value)
        }
      } catch {
        // Zerwane, przerwane albo odrzucone: niżej ponowienie.
      } finally {
        clearTimeout(silenceTimer)
        if (controller === mine) controller = null
        setConnected(false)
      }
      if (stopped || AppState.currentState !== 'active') return
      retryTimer = setTimeout(() => void connect(), delay)
      delay = Math.min(delay * 2, RETRY_MAX_MS)
    }

    const disconnect = () => {
      clearTimeout(retryTimer)
      controller?.abort()
      controller = null
    }

    void connect()
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') {
        delay = RETRY_MIN_MS
        if (!controller) void connect()
      } else {
        disconnect()
      }
    })
    return () => {
      stopped = true
      subscription.remove()
      disconnect()
    }
    // onConnected czytamy przy połączeniu; zmiana funkcji nie powinna zrywać strumienia.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [storeId, queryClient])
}

/**
 * Czat odświeża tylko to, co się zmieniło (jak w przeglądarce): odczyt, reakcja, głos w ankiecie i przypięcie samą
 * rozmowę, nowa, zmieniona albo usunięta wiadomość rozmowę, listę i licznik, zmiana grupy cały czat. „Pisze…” zbiera sama rozmowa z `onLiveMessage`.
 */
function invalidateChat(queryClient: QueryClient, message: LiveMessage) {
  const thread = ['chat', 'thread', String(message.conversationId)]
  switch (message.type) {
    case 'typing':
      return
    case 'read':
    case 'reaction':
    case 'poll':
    case 'pinned':
      void queryClient.invalidateQueries({ queryKey: thread })
      return
    // Moja gwiazdka albo układ listy zmienione w przeglądarce.
    case 'star':
      void queryClient.invalidateQueries({ queryKey: thread })
      void queryClient.invalidateQueries({ queryKey: ['chat', 'starred'] })
      return
    case 'state':
      void queryClient.invalidateQueries({ queryKey: ['chat', 'conversations'] })
      void queryClient.invalidateQueries({ queryKey: ['chat', 'unread'] })
      void queryClient.invalidateQueries({ queryKey: ['chat', 'settings'] })
      return
    case 'conversation':
      void queryClient.invalidateQueries({ queryKey: ['chat'] })
      return
    default:
      void queryClient.invalidateQueries({ queryKey: thread })
      void queryClient.invalidateQueries({ queryKey: ['chat', 'conversations'] })
      void queryClient.invalidateQueries({ queryKey: ['chat', 'unread'] })
  }
}

/**
 * Składa zdarzenia SSE z kawałków bajtów. Tnie tylko na końcu linii (bajt 0x0A), więc znak UTF-8 nigdy nie trafia
 * przecięty do dekodowania; komentarze (`:ping`) i pola inne niż `data` są pomijane.
 */
export class SseParser {
  private pending = new Uint8Array(0)
  private data: string[] = []

  constructor(private readonly onEvent: (data: string) => void) {}

  push(chunk: Uint8Array) {
    const joined = new Uint8Array(this.pending.length + chunk.length)
    joined.set(this.pending)
    joined.set(chunk, this.pending.length)
    let start = 0
    for (let index = 0; index < joined.length; index++) {
      if (joined[index] !== 0x0a) continue
      this.line(decodeUtf8(joined.subarray(start, index)).replace(/\r$/, ''))
      start = index + 1
    }
    this.pending = joined.slice(start)
  }

  private line(line: string) {
    if (line === '') {
      if (this.data.length > 0) this.onEvent(this.data.join('\n'))
      this.data = []
      return
    }
    if (line.startsWith(':')) return
    if (line.startsWith('data:')) this.data.push(line.slice(line.startsWith('data: ') ? 6 : 5))
  }
}

const decoder: { decode: (bytes: Uint8Array) => string } | null =
  typeof TextDecoder === 'function' ? new TextDecoder('utf-8') : null

/** Pełne linie: znaki są całe, więc wystarcza dekodowanie bez trybu strumienia. */
export function decodeUtf8(bytes: Uint8Array): string {
  if (decoder) return decoder.decode(bytes)
  let result = ''
  for (let index = 0; index < bytes.length; ) {
    const byte = bytes[index]
    let code: number
    let size: number
    if (byte < 0x80) [code, size] = [byte, 1]
    else if (byte >= 0xf0) [code, size] = [byte & 0x07, 4]
    else if (byte >= 0xe0) [code, size] = [byte & 0x0f, 3]
    else [code, size] = [byte & 0x1f, 2]
    for (let next = 1; next < size; next++) code = (code << 6) | (bytes[index + next] & 0x3f)
    result += String.fromCodePoint(code)
    index += size
  }
  return result
}

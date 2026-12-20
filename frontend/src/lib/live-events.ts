/*
 * Wiadomości na żywo z serwera (Server-Sent Events, `GET /api/stores/{storeId}/live`): agent sklepu zapisał plik,
 * program sklepu wczytał zmianę cen, przyszły pliki cen z kasy albo dziennik ATHOS, agent jest online / offline.
 * Wiadomość to sam sygnał; odbiorca odświeża po niej swoje zapytania (features/store-agent/use-live-events).
 *
 * Jedno połączenie na przeglądarkę (i sklep, i konto), a nie na kartę: karty wybierają przewodnika przez Web Locks API,
 * przewodnik trzyma `EventSource`, a pozostałe karty dostają wiadomości przez `BroadcastChannel`. Po zamknięciu
 * przewodnika blokadę przejmuje kolejna karta. Bez Web Locks (starsze przeglądarki) każda karta łączy się sama.
 * Połączenie nie odnawia tokenu i nie liczy się jako aktywność (blokada po bezczynności działa jak dotąd).
 */

import { useSyncExternalStore } from 'react'

export type LiveMessage = { topic: string; [field: string]: unknown }

type Listener = (storeId: string, message: LiveMessage) => void

const listeners = new Set<Listener>()

export function onLiveMessage(listener: Listener) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

function dispatch(storeId: string, message: LiveMessage) {
  listeners.forEach((listener) => {
    try {
      listener(storeId, message)
    } catch {
      // Błąd jednego odbiorcy nie zatrzymuje pozostałych.
    }
  })
}

/*
 * Czy strumień tej karty działa (przewodnik: własne połączenie, pozostałe karty: stan od przewodnika). Bez strumienia
 * czat odpytuje serwer często (features/chat/api), bo inaczej wiadomości czekałyby na zapasowe odświeżenie co minutę.
 */
let connected = false
const statusListeners = new Set<() => void>()

function setConnected(value: boolean) {
  if (connected === value) return
  connected = value
  statusListeners.forEach((listener) => listener())
}

/** To samo co {@link useLiveConnected} poza Reactem (np. `refetchInterval` w lib/poll). */
export const isLiveConnected = () => connected

export function useLiveConnected() {
  return useSyncExternalStore(
    (listener) => {
      statusListeners.add(listener)
      return () => statusListeners.delete(listener)
    },
    () => connected,
  )
}

/** Wiadomości o stanie połączenia między kartami (nie trafiają do odbiorców). */
const STATUS = 'live-status'
const STATUS_REQUEST = 'live-status-request'

const RETRY_MIN_MS = 5_000
const RETRY_MAX_MS = 60_000

/** Otwiera EventSource z ponawianiem; zwraca funkcję zamykającą. */
function openStream(
  storeId: string,
  onMessage: (message: LiveMessage) => void,
  onStatus: (connected: boolean) => void,
): () => void {
  let source: EventSource | null = null
  let retry = RETRY_MIN_MS
  let timer: ReturnType<typeof setTimeout> | undefined
  let closed = false
  let opened = false

  const connect = () => {
    if (closed) return
    source = new EventSource(`/api/stores/${storeId}/live`)
    source.onopen = () => {
      retry = RETRY_MIN_MS
      onStatus(true)
      // Także pierwsze połączenie: między wczytaniem strony a połączeniem mogło coś przyjść, więc odbiorcy odświeżają
      // dane i wysyłają to, co czekało (`topic: live`).
      onMessage({ topic: 'live', type: opened ? 'reconnected' : 'connected' })
      opened = true
    }
    source.onmessage = (event) => {
      try {
        const message = JSON.parse(event.data) as LiveMessage
        if (message && typeof message.topic === 'string') onMessage(message)
      } catch {
        // Nie-JSON (np. pusta wiadomość) pomijamy.
      }
    }
    source.onerror = () => {
      onStatus(false)
      // Przeglądarka sama ponawia zerwane połączenie; po odmowie (401, 403) zamyka je, wtedy ponawiamy my.
      if (source?.readyState === EventSource.CLOSED) {
        source = null
        timer = setTimeout(connect, retry)
        retry = Math.min(retry * 2, RETRY_MAX_MS)
      }
    }
  }
  connect()
  return () => {
    closed = true
    clearTimeout(timer)
    source?.close()
    onStatus(false)
  }
}

/**
 * Łączy tę kartę z wiadomościami sklepu (jako przewodnik albo przez kanał innych kart). Zwraca funkcję rozłączającą
 * (zmiana sklepu, konta, zamknięcie układu aplikacji).
 */
export function connectLive(storeId: string, userId: string): () => void {
  if (typeof window === 'undefined' || typeof EventSource === 'undefined') return () => {}
  const name = `intermanage-live:${storeId}:${userId}`
  const channel = typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel(name) : null
  let leading = false
  let leaderConnected = false
  // Po rozłączeniu kanał jest zamknięty: spóźnione zdarzenie strumienia nie może już do niego pisać.
  let disconnected = false
  const post = (message: LiveMessage) => {
    if (!disconnected) channel?.postMessage(message)
  }
  if (channel) {
    channel.onmessage = (event: MessageEvent<LiveMessage>) => {
      const message = event.data
      if (message?.topic === STATUS) {
        if (!leading) setConnected(message.connected === true)
      } else if (message?.topic === STATUS_REQUEST) {
        if (leading) post({ topic: STATUS, connected: leaderConnected })
      } else {
        dispatch(storeId, message)
      }
    }
  }
  const lead = (message: LiveMessage) => {
    dispatch(storeId, message)
    post(message)
  }
  const leadStatus = (value: boolean) => {
    leaderConnected = value
    if (disconnected) return
    setConnected(value)
    post({ topic: STATUS, connected: value })
  }

  const locks = (navigator as Navigator & { locks?: LockManager }).locks
  if (!locks || !channel) {
    const close = openStream(storeId, (message) => dispatch(storeId, message), setConnected)
    return () => {
      close()
      channel?.close()
    }
  }
  // Ta karta nie jest przewodnikiem (jeszcze): pyta przewodnika, czy strumień działa.
  post({ topic: STATUS_REQUEST })

  const abort = new AbortController()
  locks
    .request(name, { signal: abort.signal }, () => {
      // Blokada przyznana tuż po rozłączeniu (np. podwójny efekt Reacta, zmiana sklepu): sygnał jest już przerwany,
      // więc nasłuch „abort” niżej nigdy by nie zamknął strumienia, a ten pisałby do zamkniętego kanału.
      if (abort.signal.aborted) return
      leading = true
      const close = openStream(storeId, lead, leadStatus)
      return new Promise<void>((resolve) => {
        abort.signal.addEventListener('abort', () => {
          close()
          leading = false
          resolve()
        })
      })
    })
    .catch(() => {
      // AbortError: karta zmieniła sklep albo konto, zanim została przewodnikiem.
    })
  return () => {
    abort.abort()
    disconnected = true
    channel.close()
    setConnected(false)
  }
}

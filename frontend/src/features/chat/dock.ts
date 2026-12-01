import { useSyncExternalStore } from 'react'
import { useLocation } from 'react-router'

import { useMediaQuery } from '@/lib/use-media-query'

/*
 * Okienko czatu w prawym dolnym rogu jak w Messengerze (ChatDock): otwarte albo nie, zwinięte do paska albo nie i która
 * rozmowa (pusta = lista rozmów). Stan w tej przeglądarce (localStorage), wspólny dla kart, żeby okienko zostało po
 * odświeżeniu i przejściu na inną stronę.
 */

export type DockState = { open: boolean; minimized: boolean; conversationId: string | null }

const KEY = 'intermanage.chatDock'
const CLOSED: DockState = { open: false, minimized: false, conversationId: null }

function read(): DockState {
  try {
    const stored = JSON.parse(localStorage.getItem(KEY) ?? 'null') as Partial<DockState> | null
    if (!stored || typeof stored !== 'object') return CLOSED
    return {
      open: stored.open === true,
      minimized: stored.minimized === true,
      conversationId: typeof stored.conversationId === 'string' ? stored.conversationId : null,
    }
  } catch {
    return CLOSED
  }
}

let state: DockState = read()
const listeners = new Set<() => void>()

function set(next: DockState) {
  if (next.open === state.open && next.minimized === state.minimized && next.conversationId === state.conversationId)
    return
  state = next
  try {
    localStorage.setItem(KEY, JSON.stringify(next))
  } catch {
    // Bez zapisu okienko zostaje tylko do odświeżenia strony.
  }
  listeners.forEach((listener) => listener())
}

// Druga karta zmieniła okienko: ta pokazuje to samo.
if (typeof window !== 'undefined') {
  window.addEventListener('storage', (event) => {
    if (event.key !== KEY) return
    const next = read()
    state = next
    listeners.forEach((listener) => listener())
  })
}

export function useChatDock(): DockState {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => state,
  )
}

export function openChatDock(conversationId: string | null = null) {
  set({ open: true, minimized: false, conversationId })
}

export function showDockConversation(conversationId: string | null) {
  set({ ...state, conversationId })
}

export function closeChatDock() {
  set({ ...state, open: false, minimized: false })
}

/** Zwija okienko do paska na dole (rozmowa zostaje) albo je rozwija. */
export function setChatDockMinimized(minimized: boolean) {
  set({ ...state, minimized })
}

/** Rozmowa widoczna teraz w okienku (powiadomienia jej nie zgłaszają). Okienko jest tylko od szerokości lg. */
export function dockShows(conversationId: string): boolean {
  return (
    state.open &&
    !state.minimized &&
    state.conversationId === conversationId &&
    typeof window !== 'undefined' &&
    window.matchMedia(DOCK_MEDIA).matches &&
    window.location.pathname !== CHAT_PAGE
  )
}

/** Od tej szerokości okienko stoi obok treści (niżej czat otwiera się jako strona). */
export const DOCK_MEDIA = '(min-width: 64rem)'
/** Strona czatu (jak CHAT_PATH w notifications.tsx; tu osobno, bo notifications importuje ten plik). */
const CHAT_PAGE = '/czat'
/**
 * Okienko pływa nad stroną (treść się nie odsuwa). Przyciski przyklejone do prawego dolnego rogu stoją obok niego:
 * `--chat-dock` w AppLayout to szerokość okienka albo paska po zwinięciu i odstęp.
 */
export const DOCK_WIDTH = '26rem'
export const DOCK_BAR_WIDTH = '17rem'
const DOCK_GAP = '1.5rem'

/** Okienko na ekranie: zamknięte (null), rozwinięte albo zwinięte do paska (szeroki ekran, poza stroną czatu). */
export function useChatDockLayout(): 'open' | 'minimized' | null {
  const dock = useChatDock()
  const wide = useMediaQuery(DOCK_MEDIA)
  const { pathname } = useLocation()
  if (!dock.open || !wide || pathname === CHAT_PAGE) return null
  return dock.minimized ? 'minimized' : 'open'
}

/** Miejsce zajęte w prawym dolnym rogu (dla `--chat-dock`), bez okienka pusty. */
export function dockReserved(layout: 'open' | 'minimized' | null): string | null {
  if (!layout) return null
  return `calc(${layout === 'open' ? DOCK_WIDTH : DOCK_BAR_WIDTH} + ${DOCK_GAP})`
}

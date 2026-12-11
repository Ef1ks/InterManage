import { useSyncExternalStore } from 'react'
import { useLocation } from 'react-router'

import { useMediaQuery } from '@/lib/use-media-query'

/*
 * Okienko czatu w prawym dolnym rogu jak w Messengerze (ChatDock): otwarte albo nie, zwinięte do paska albo nie i która
 * rozmowa (pusta = lista rozmów). Stan każdej karty osobno (sessionStorage): zostaje po odświeżeniu i przejściu na
 * inną stronę, ale zamknięcie okienka w jednym oknie nie zamyka go w drugim, a nowe okno przeglądarki zaczyna bez niego.
 */

export type DockState = {
  open: boolean
  minimized: boolean
  conversationId: string | null
  /** Przyszła nowa wiadomość, a okienko jest zwinięte: pasek miga, aż ktoś go rozwinie. */
  alert: boolean
}

const KEY = 'intermanage.chatDock'
const CLOSED: DockState = { open: false, minimized: false, conversationId: null, alert: false }

function read(): DockState {
  try {
    const stored = JSON.parse(sessionStorage.getItem(KEY) ?? 'null') as Partial<DockState> | null
    if (!stored || typeof stored !== 'object') return CLOSED
    return {
      open: stored.open === true,
      minimized: stored.minimized === true,
      conversationId: typeof stored.conversationId === 'string' ? stored.conversationId : null,
      alert: stored.alert === true,
    }
  } catch {
    return CLOSED
  }
}

let state: DockState = read()
const listeners = new Set<() => void>()

function set(next: DockState) {
  if (
    next.open === state.open &&
    next.minimized === state.minimized &&
    next.conversationId === state.conversationId &&
    next.alert === state.alert
  )
    return
  state = next
  try {
    sessionStorage.setItem(KEY, JSON.stringify(next))
  } catch {
    // Bez zapisu okienko zostaje tylko do odświeżenia strony.
  }
  listeners.forEach((listener) => listener())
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
  set({ open: true, minimized: false, conversationId, alert: false })
}

export function showDockConversation(conversationId: string | null) {
  set({ ...state, conversationId })
}

export function closeChatDock() {
  set({ ...state, open: false, minimized: false, alert: false })
}

/** Zwija okienko do paska na dole (rozmowa zostaje) albo je rozwija. */
export function setChatDockMinimized(minimized: boolean) {
  set({ ...state, minimized, alert: minimized ? state.alert : false })
}

/**
 * Nowa wiadomość poza okienkiem: zamknięte okienko pokazuje się zwinięte do paska z tą rozmową i liczbą
 * nieprzeczytanych, a pasek miga, aż ktoś go rozwinie. Rozwiniętego okienka nie rusza (wiadomość widać na liście).
 * Zwinięty pasek z rozmową przechodzi na rozmowę z nową wiadomością; zwinięta lista zostaje (licznik wszystkich).
 */
export function alertChatDock(conversationId: string) {
  if (state.open && !state.minimized) return
  if (!state.open) {
    set({ open: true, minimized: true, conversationId, alert: true })
    return
  }
  set({ ...state, conversationId: state.conversationId === null ? null : conversationId, alert: true })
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

/** Okienko czatu jest rozwinięte na ekranie (lista albo rozmowa), poza stroną czatu. */
export function dockExpanded(): boolean {
  return (
    state.open &&
    !state.minimized &&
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

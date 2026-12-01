import { useSyncExternalStore } from 'react'
import { useLocation } from 'react-router'

import { useMediaQuery } from '@/lib/use-media-query'

/*
 * Okienko czatu w prawym dolnym rogu (ChatDock): otwarte albo nie i która rozmowa (pusta = lista rozmów). Stan w tej
 * przeglądarce (localStorage), wspólny dla kart, żeby okienko zostało po odświeżeniu i przejściu na inną stronę.
 */

export type DockState = { open: boolean; conversationId: string | null }

const KEY = 'intermanage.chatDock'
const CLOSED: DockState = { open: false, conversationId: null }

function read(): DockState {
  try {
    const stored = JSON.parse(localStorage.getItem(KEY) ?? 'null') as Partial<DockState> | null
    if (!stored || typeof stored !== 'object') return CLOSED
    return {
      open: stored.open === true,
      conversationId: typeof stored.conversationId === 'string' ? stored.conversationId : null,
    }
  } catch {
    return CLOSED
  }
}

let state: DockState = read()
const listeners = new Set<() => void>()

function set(next: DockState) {
  if (next.open === state.open && next.conversationId === state.conversationId) return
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
  set({ open: true, conversationId })
}

export function showDockConversation(conversationId: string | null) {
  set({ ...state, conversationId })
}

export function closeChatDock() {
  set({ ...state, open: false })
}

/** Rozmowa widoczna teraz w okienku (powiadomienia jej nie zgłaszają). Okienko jest tylko od szerokości lg. */
export function dockShows(conversationId: string): boolean {
  return (
    state.open &&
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
/** Szerokość okienka i miejsce, o które odsuwa się treść strony (`--chat-dock` w AppLayout). */
export const DOCK_WIDTH = '24rem'
export const DOCK_RESERVED = '25.5rem'

/** Czy okienko stoi teraz na ekranie (otwarte, szeroki ekran, poza stroną czatu). */
export function useChatDockVisible(): boolean {
  const dock = useChatDock()
  const wide = useMediaQuery(DOCK_MEDIA)
  const { pathname } = useLocation()
  return dock.open && wide && pathname !== CHAT_PAGE
}

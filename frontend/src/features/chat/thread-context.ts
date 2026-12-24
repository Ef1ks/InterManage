import { createContext, useContext } from 'react'

import type { ChatMessage } from '@/lib/types'

/** Miejsce menu: przycisk w dymku albo punkt kliknięcia prawym przyciskiem. */
export type MenuAnchor = Element | { getBoundingClientRect: () => DOMRect }

/** Co dymek może zrobić w swojej rozmowie; menu, okna i powiększenie są jedne na rozmowę, a nie w każdym dymku. */
export type ThreadActions = {
  meId: string
  openMenu: (message: ChatMessage, anchor: MenuAnchor) => void
  openReactions: (message: ChatMessage, anchor: Element) => void
  openMedia: (attachmentId: string) => void
  openVotes: (messageId: string) => void
  react: (messageId: string, emoji: string) => void
  reply: (message: ChatMessage) => void
  /** Zaznaczanie wielu wiadomości: klik w wiersz zaznacza albo odznacza. */
  toggleSelected: (messageId: string) => void
}

export const ThreadActionsContext = createContext<ThreadActions | null>(null)

export function useThreadActions(): ThreadActions {
  const actions = useContext(ThreadActionsContext)
  if (!actions) throw new Error('Dymek wiadomości poza rozmową')
  return actions
}

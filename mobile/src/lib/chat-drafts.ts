import { useSyncExternalStore } from 'react'

/*
 * Niewysłany tekst każdej rozmowy: wyjście z rozmowy go nie gubi, a lista rozmów pokazuje „Szkic: …”.
 * Trzyma go pamięć aplikacji, do jej zamknięcia.
 */

let drafts: Readonly<Record<string, string>> = {}
const listeners = new Set<() => void>()

export const chatDraft = (conversationId: string) => drafts[conversationId] ?? ''

export function saveChatDraft(conversationId: string, text: string) {
  if (chatDraft(conversationId) === text) return
  drafts = { ...drafts, [conversationId]: text }
  listeners.forEach((listener) => listener())
}

export function useChatDrafts() {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => drafts,
  )
}

type DraftListener = (conversationId: string, body: string) => void
const requests = new Set<DraftListener>()

/** Tekst usuniętej, niewysłanej wiadomości wraca do pola pisania (gdy pole jest puste). */
export function requestDraft(conversationId: string, body: string) {
  requests.forEach((listener) => listener(conversationId, body))
}

export function onDraftRequest(listener: DraftListener) {
  requests.add(listener)
  return () => {
    requests.delete(listener)
  }
}

import { useSyncExternalStore } from 'react'

/*
 * Niewysłana wiadomość każdej rozmowy (tekst i dołączone pliki). Pole wiadomości znika ze strony po zwinięciu okienka
 * czatu, przejściu do innej rozmowy albo na pełną stronę czatu, a po powrocie ma wrócić z tym, co w nim było.
 * Tekst zostaje też po odświeżeniu karty (sessionStorage); pliki tylko w pamięci, bo do sessionStorage się nie mieszczą.
 */

export type ComposerDraft = { text: string; files: File[] }

const KEY = 'intermanage.chatDrafts'
const files = new Map<string, File[]>()
let texts = readTexts()

function readTexts(): Record<string, string> {
  try {
    const stored = JSON.parse(sessionStorage.getItem(KEY) ?? 'null') as unknown
    return stored && typeof stored === 'object' ? (stored as Record<string, string>) : {}
  } catch {
    return {}
  }
}

export function composerDraft(conversationId: string): ComposerDraft {
  const text = texts[conversationId]
  return { text: typeof text === 'string' ? text : '', files: files.get(conversationId) ?? [] }
}

export function saveComposerDraft(conversationId: string, draft: ComposerDraft) {
  if (draft.files.length > 0) files.set(conversationId, draft.files)
  else files.delete(conversationId)
  if ((texts[conversationId] ?? '') === draft.text) return
  texts = { ...texts }
  if (draft.text) texts[conversationId] = draft.text
  else delete texts[conversationId]
  try {
    sessionStorage.setItem(KEY, JSON.stringify(texts))
  } catch {
    // Bez zapisu tekst zostaje tylko do odświeżenia strony.
  }
}

/*
 * „Szkic: …” na liście rozmów. Lista dostaje szkice dopiero po wyjściu z rozmowy (publishDrafts), a nie po każdym znaku:
 * przerysowanie listy przy pisaniu dawało lagi, a szkicu otwartej rozmowy i tak się na niej nie pokazuje.
 */
let published = texts
const listeners = new Set<() => void>()

export function publishDrafts() {
  if (published === texts) return
  published = texts
  listeners.forEach((listener) => listener())
}

export function useComposerDrafts(): Record<string, string> {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => published,
  )
}

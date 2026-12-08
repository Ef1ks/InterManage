import { isValidElement, type ReactNode } from 'react'
import { useSyncExternalStore } from 'react'
import { toast } from 'sonner'

/*
 * Historia wszystkich powiadomień (toastów) w tej przeglądarce, do przejrzenia w nagłówku. Sonner nie daje
 * subskrypcji, ale `toast.getHistory()` zwraca nową tablicę przy każdej zmianie (nowy toast, aktualizacja tego samego
 * id), więc wystarczy porównywać ją co pół sekundy. Wpisy zapisują się w localStorage per konto (bez przycisków, bo
 * funkcji nie da się zapisać); przycisk z toastu działa z historii tylko do odświeżenia strony.
 */

export type ToastTone = 'success' | 'error' | 'warning' | 'info' | 'message'

export type ToastEntry = {
  key: string
  tone: ToastTone
  title: string
  description?: string
  /** Pierwsze pokazanie. */
  at: number
  /** Ostatnia zmiana treści (np. „Wczytywanie…” → „Zapisano”). */
  updatedAt: number
  /** Ścieżka strony, na której toast się pokazał. */
  path?: string
}

export type ToastAction = { label: string; onClick: () => void }

type State = { entries: ToastEntry[]; seenAt: number }

const LIMIT = 200
const POLL_MS = 500
const storageKey = (userId: string) => `intermanage.toastHistory.${userId}`
// Sonner numeruje toasty od 1 przy każdym wczytaniu strony, więc klucz dostaje znacznik tego wczytania.
const PAGE_LOAD = Date.now().toString(36)

let userId: string | null = null
let state: State = { entries: [], seenAt: 0 }
let lastHistory: unknown = null
let timer: ReturnType<typeof setInterval> | null = null
const actions = new Map<string, ToastAction>()
// Toasty z tego wczytania strony już przerobione (klucz → treść). Sonner trzyma w `getHistory()` wszystkie toasty od
// wczytania, więc bez tego każdy nowy toast przywracał wpisy wyczyszczone „Odczytane” jako nowe.
const processed = new Map<string, string>()
const listeners = new Set<() => void>()

function emit() {
  listeners.forEach((listener) => listener())
}

function save() {
  if (!userId) return
  try {
    localStorage.setItem(storageKey(userId), JSON.stringify(state))
  } catch {
    // Bez localStorage historia zostaje tylko do odświeżenia strony.
  }
}

function load(id: string): State {
  try {
    const raw = localStorage.getItem(storageKey(id))
    if (!raw) return { entries: [], seenAt: Date.now() }
    const parsed = JSON.parse(raw) as Partial<State>
    return {
      entries: Array.isArray(parsed.entries) ? parsed.entries.slice(0, LIMIT) : [],
      seenAt: typeof parsed.seenAt === 'number' ? parsed.seenAt : 0,
    }
  } catch {
    return { entries: [], seenAt: Date.now() }
  }
}

/** Tekst z treści toastu: napis, liczba albo tekst elementów React (zagnieżdżonych), funkcja daje pusty tekst. */
function textOf(node: unknown): string {
  if (node === null || node === undefined || typeof node === 'boolean') return ''
  if (typeof node === 'string' || typeof node === 'number') return String(node)
  if (Array.isArray(node)) return node.map(textOf).join('')
  if (isValidElement(node)) return textOf((node.props as { children?: ReactNode }).children)
  return ''
}

function toneOf(type: unknown): ToastTone {
  return type === 'success' || type === 'error' || type === 'warning' || type === 'info' ? type : 'message'
}

type SonnerToast = {
  id: string | number
  type?: string
  title?: unknown
  description?: unknown
  action?: unknown
  dismiss?: boolean
}

function poll() {
  const history = toast.getHistory() as unknown as SonnerToast[]
  if (history === lastHistory) return
  lastHistory = history
  let changed = false
  const now = Date.now()
  const entries = [...state.entries]
  for (const item of history) {
    if (item.dismiss || item.type === 'loading') continue
    const title = textOf(item.title).trim()
    if (!title) continue
    const description = textOf(item.description).trim() || undefined
    const key = `${PAGE_LOAD}:${String(item.id)}`
    const tone = toneOf(item.type)
    const signature = `${tone}|${title}|${description ?? ''}`
    if (processed.get(key) === signature) continue
    processed.set(key, signature)
    const action = item.action as { label?: unknown; onClick?: unknown } | undefined
    if (action && typeof action.onClick === 'function' && textOf(action.label)) {
      actions.set(key, { label: textOf(action.label), onClick: action.onClick as () => void })
    }
    const index = entries.findIndex((entry) => entry.key === key)
    if (index < 0) {
      entries.unshift({ key, tone, title, description, at: now, updatedAt: now, path: location.pathname })
      changed = true
    } else {
      const entry = entries[index]
      if (entry.title !== title || entry.description !== description || entry.tone !== tone) {
        entries[index] = { ...entry, title, description, tone, updatedAt: now }
        changed = true
      }
    }
  }
  if (changed) {
    state = { ...state, entries: entries.slice(0, LIMIT) }
    save()
    emit()
  }
}

/** Włącza zapisywanie historii dla konta (w układzie aplikacji); zwraca wyłączenie. */
export function startToastHistory(id: string) {
  if (userId !== id) {
    userId = id
    state = load(id)
    lastHistory = null
    emit()
  }
  if (!timer) timer = setInterval(poll, POLL_MS)
  poll()
  return () => {
    if (timer) clearInterval(timer)
    timer = null
  }
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export function useToastHistory(): State {
  return useSyncExternalStore(subscribe, () => state)
}

export function toastAction(key: string): ToastAction | undefined {
  return actions.get(key)
}

/** Otwarcie historii: wszystko do teraz jest przejrzane. */
export function markToastsSeen() {
  state = { ...state, seenAt: Date.now() }
  save()
  emit()
}

/** Czyści historię i zwraca poprzednią, do „Przywróć”. */
export function clearToastHistory(): ToastEntry[] {
  const previous = state.entries
  state = { ...state, entries: [] }
  save()
  emit()
  return previous
}

export function restoreToastHistory(entries: ToastEntry[]) {
  const keys = new Set(state.entries.map((entry) => entry.key))
  state = {
    ...state,
    entries: [...state.entries, ...entries.filter((entry) => !keys.has(entry.key))]
      .sort((a, b) => b.at - a.at)
      .slice(0, LIMIT),
  }
  save()
  emit()
}

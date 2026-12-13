import { useSyncExternalStore } from 'react'

/**
 * Historia każdej karty aplikacji (pasek kart w nagłówku) osobno. Historia przeglądarki jest wspólna dla wszystkich
 * kart, więc „wstecz” przeglądarki potrafi przeskoczyć do innej karty; strzałki w aplikacji (`BackLink`, strzałka w
 * nagłówku) cofają tylko w bieżącej karcie: do poprzedniego ekranu, na którym ta karta była.
 *
 * Wpis to poprzedni ekran (inna ścieżka) z adresem, jaki miał przy wyjściu, czyli z filtrami. Zmiana samych filtrów
 * (ta sama ścieżka) nie dokłada wpisu. Tylko w pamięci strony: po odświeżeniu karta zaczyna od pustej historii.
 */
const stacks = new Map<string, string[]>()
const MAX_ENTRIES = 50
let activeId: string | null = null
let backPending = false
const listeners = new Set<() => void>()
const notify = () => listeners.forEach((listener) => listener())

const pathOf = (url: string) => url.split(/[?#]/)[0]

/**
 * Karta pokazuje teraz {@code url}; {@code from} to adres, który ta sama karta miała przed chwilą. Przekierowanie
 * ({@code REPLACE}) nie dokłada wpisu, bo powrót trafiłby znowu na przekierowanie.
 */
export function recordWindowVisit(
  windowId: string,
  from: string | null,
  url: string,
  kind: 'PUSH' | 'POP' | 'REPLACE',
) {
  activeId = windowId
  const stack = stacks.get(windowId) ?? []
  stacks.set(windowId, stack)
  if (backPending) backPending = false
  else if (kind === 'POP') {
    // „Wstecz” przeglądarki na poprzedni ekran tej karty zdejmuje go z historii karty.
    if (stack.length > 0 && pathOf(stack[stack.length - 1]) === pathOf(url)) stack.pop()
  } else if (kind === 'PUSH' && from && pathOf(from) !== pathOf(url)) {
    stack.push(from)
    if (stack.length > MAX_ENTRIES) stack.shift()
  }
  notify()
}

/** Bieżąca karta, gdy przejście trafiło do innej karty (klik w kartę) bez zmiany historii. */
export function setActiveWindow(windowId: string) {
  activeId = windowId
  notify()
}

/** Adres poprzedniego ekranu bieżącej karty; {@code null}, gdy karta nie ma wcześniejszego ekranu. */
export function previousInWindow(): string | null {
  const stack = activeId ? stacks.get(activeId) : undefined
  return stack && stack.length > 0 ? stack[stack.length - 1] : null
}

/** Zdejmuje poprzedni ekran bieżącej karty, żeby na niego przejść; przejście nie dokłada wtedy nowego wpisu. */
export function takePreviousInWindow(): string | null {
  const stack = activeId ? stacks.get(activeId) : undefined
  const previous = stack?.pop() ?? null
  if (previous) backPending = true
  return previous
}

const subscribe = (listener: () => void) => {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

/** {@link previousInWindow} odświeżane przy każdej zmianie historii kart (np. etykieta „Wstecz”). */
export function usePreviousInWindow(): string | null {
  return useSyncExternalStore(subscribe, previousInWindow)
}

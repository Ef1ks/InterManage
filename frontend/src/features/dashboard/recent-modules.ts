import { useEffect, useSyncExternalStore } from 'react'

/*
 * Ostatnio otwierane moduły konta (tylko w tej przeglądarce), najnowszy pierwszy. Pamiętamy więcej, niż pokazuje
 * Pulpit: część może być niedostępna w innym sklepie albo ukryta w menu.
 */
const KEY = 'intermanage.recentModules'
const LIMIT = 20
const NONE: string[] = []

const listeners = new Set<() => void>()
let recent: Record<string, string[]> | undefined

function read(): Record<string, string[]> {
  try {
    const saved: unknown = JSON.parse(localStorage.getItem(KEY) ?? '{}')
    if (!saved || typeof saved !== 'object') return {}
    return Object.fromEntries(
      Object.entries(saved).flatMap(([user, keys]) => (Array.isArray(keys) ? [[user, keys.map(String)]] : [])),
    )
  } catch {
    return {}
  }
}

function remember(userId: string, key: string) {
  // Od nowa z pamięci przeglądarki: druga karta mogła w tym czasie dopisać swoje.
  const saved = read()
  recent = { ...saved, [userId]: [key, ...(saved[userId] ?? []).filter((other) => other !== key)].slice(0, LIMIT) }
  try {
    localStorage.setItem(KEY, JSON.stringify(recent))
  } catch {
    // Bez localStorage lista działa do odświeżenia strony.
  }
  listeners.forEach((listener) => listener())
}

function subscribe(listener: () => void) {
  const onStorage = (event: StorageEvent) => {
    if (event.key !== KEY) return
    recent = undefined
    listener()
  }
  listeners.add(listener)
  window.addEventListener('storage', onStorage)
  return () => {
    listeners.delete(listener)
    window.removeEventListener('storage', onStorage)
  }
}

/** Zapamiętuje wejście w moduł; przejścia między jego podstronami to dalej jedno wejście. */
export function useRememberModule(userId: string, key: string | undefined) {
  useEffect(() => {
    if (key) remember(userId, key)
  }, [userId, key])
}

export function useRecentModules(userId: string): string[] {
  return useSyncExternalStore(subscribe, () => (recent ??= read())[userId] ?? NONE)
}

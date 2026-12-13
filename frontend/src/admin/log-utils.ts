import { toIsoDate } from '@/lib/dates'

/** Kolor statusu odpowiedzi: zielony nie jest potrzebny, wyróżniamy tylko odmowy i błędy. */
export function statusClass(status: number) {
  if (status >= 500) return 'bg-red-200 text-red-950 dark:bg-red-950/70 dark:text-red-100'
  if (status === 429 || status === 401 || status === 403)
    return 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100'
  if (status >= 400) return 'bg-orange-200 text-orange-950 dark:bg-orange-950/70 dark:text-orange-100'
  return 'bg-muted text-muted-foreground'
}

/** Liczba z odmienionym słowem: `[1, 2-4, 5+]`, np. `['żądanie', 'żądania', 'żądań']`. */
export function countLabel(count: number, [one, few, many]: [string, string, string]) {
  const tens = count % 100
  const units = count % 10
  const word = count === 1 ? one : units >= 2 && units <= 4 && (tens < 12 || tens > 14) ? few : many
  return `${count} ${word}`
}

/** Wpisy po dniach (czas lokalny), w kolejności z serwera: od najnowszych. */
export function byDay<T extends { occurredAt: string }>(items: T[]): [string, T[]][] {
  const days = new Map<string, T[]>()
  for (const item of items) {
    const day = toIsoDate(new Date(item.occurredAt))
    const list = days.get(day)
    if (list) list.push(item)
    else days.set(day, [item])
  }
  return [...days.entries()]
}

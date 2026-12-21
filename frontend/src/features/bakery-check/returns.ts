import type { BakeryReturnRule, BakeryReturnSettlement } from '@/lib/types'

/** Dni tygodnia w ustawieniu rozliczania zwrotów, od poniedziałku (tak jak `BakeryReturnRule.days`). */
export const DAYS = ['poniedziałek', 'wtorek', 'środa', 'czwartek', 'piątek', 'sobota', 'niedziela']

export const SETTLEMENTS: { value: BakeryReturnSettlement; label: string }[] = [
  { value: 'CORRECTION', label: 'korektą' },
  { value: 'CURRENT', label: 'na tej fakturze' },
  { value: 'NEXT', label: 'na następnej' },
]

/** Indeks dnia tygodnia (0 = poniedziałek) daty `RRRR-MM-DD`, w południe, żeby strefa nie przesunęła dnia. */
export const dayIndex = (date: string) => (new Date(`${date}T12:00:00`).getDay() + 6) % 7

/**
 * Rozliczenie zwrotu z WZ według ustawień dostawcy (bez wyjątku przy WZ): dzień tygodnia jego daty. WZ bez daty:
 * korekta, gdy wszystkie dni są korektą, inaczej ta faktura (jak na serwerze).
 */
export function settlementByRule(rule: BakeryReturnRule, date: string | null): BakeryReturnSettlement {
  if (date) return rule.days[dayIndex(date)]
  return rule.days.every((day) => day === 'CORRECTION') ? 'CORRECTION' : 'CURRENT'
}

import { ApiError } from '@/lib/api'
import { addDays, parseIsoDate } from '@/lib/dates'
import { holidayName } from '@/lib/holidays'
import type { ProduceCategory, ProduceDeliveryDay, ProduceOrderFlag } from '@/lib/types'

export const CATEGORY_LABELS: Record<ProduceCategory, string> = {
  VEGETABLE: 'Warzywa',
  FRUIT: 'Owoce',
  HERB: 'Zioła',
  MUSHROOM: 'Grzyby',
  OTHER: 'Inne',
}

export const CATEGORIES = Object.keys(CATEGORY_LABELS) as ProduceCategory[]

/** Od stycznia. */
export const MONTHS = [
  'Styczeń',
  'Luty',
  'Marzec',
  'Kwiecień',
  'Maj',
  'Czerwiec',
  'Lipiec',
  'Sierpień',
  'Wrzesień',
  'Październik',
  'Listopad',
  'Grudzień',
]

export const FLAGS: Record<ProduceOrderFlag, { label: string; hint: string; className: string }> = {
  HIGH_LOSS: {
    label: 'duże straty',
    hint: 'Straty powyżej 5%, dlatego propozycja jest pomniejszona.',
    className: 'bg-red-300 text-red-950 dark:bg-red-500/35 dark:text-red-50',
  },
  OUT_OF_STOCK: {
    label: 'pewnie zabrakło',
    hint: 'Od co najmniej 3 dni bez sprzedaży, choć zwykle sprzedaje się codziennie. Sprawdź półkę.',
    className: 'bg-amber-300 text-amber-950 dark:bg-amber-500/35 dark:text-amber-50',
  },
  PROMOTION: {
    label: 'promocja',
    hint: 'W dniach zamówienia trwa promocja albo cena jest dużo niższa niż zwykle, więc prognoza jest podniesiona.',
    className: 'bg-violet-200 text-violet-950 dark:bg-violet-500/35 dark:text-violet-50',
  },
  SEASON_STARTS: {
    label: 'sezon się zaczyna',
    hint: 'Za miesiąc popyt będzie wyraźnie większy.',
    className: 'bg-emerald-300 text-emerald-950 dark:bg-emerald-500/35 dark:text-emerald-50',
  },
  SEASON_ENDS: {
    label: 'sezon się kończy',
    hint: 'Za miesiąc popyt będzie wyraźnie mniejszy. Nie rób zapasu.',
    className: 'bg-orange-300 text-orange-950 dark:bg-orange-500/35 dark:text-orange-50',
  },
  RARE: {
    label: 'rzadko schodzi',
    hint: 'Mniej niż 2 na tydzień. Zamów dopiero po sprawdzeniu półki.',
    className: 'bg-slate-300 text-slate-950 dark:bg-slate-500/40 dark:text-slate-50',
  },
  NEGATIVE_STOCK: {
    label: 'stan poniżej zera',
    hint: 'Stan w kartotece jest ujemny, liczymy go jako zero.',
    className: 'bg-amber-300 text-amber-950 dark:bg-amber-500/35 dark:text-amber-50',
  },
  NO_HISTORY: {
    label: 'bez historii',
    hint: 'Nie było go w sprzedaży rok temu, sezon pochodzi tylko z kalendarza.',
    className: 'bg-slate-300 text-slate-950 dark:bg-slate-500/40 dark:text-slate-50',
  },
}

export const unit = (kilograms: boolean) => (kilograms ? 'kg' : 'szt.')
const tenths = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 1 })
/** Ilość z jednym miejscem po przecinku: setne części kilograma w prognozie nic nie mówią. */
export const amount = (value: number, kilograms: boolean) => `${tenths.format(value)} ${unit(kilograms)}`
export const errorText = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/** Wtorek, czwartek i sobota, bez świąt (ta sama lista co `DeliveryDays` w backendzie). */
export const isRegularDeliveryDay = (day: string) => [2, 4, 6].includes(parseIsoDate(day).getDay()) && !holidayName(day)

/** Najbliższy dzień od podanego, w którym przyjeżdżają warzywa, z wyjątkami sklepu. */
export function nextDeliveryDay(date: string, exceptions: ProduceDeliveryDay[]): string {
  const delivers = (day: string) =>
    exceptions.find((exception) => exception.day === day)?.delivers ?? isRegularDeliveryDay(day)
  let day = date
  while (!delivers(day)) day = addDays(day, 1)
  return day
}

/** Kilka najbliższych dostaw od podanego dnia. */
export function nextDeliveryDays(date: string, exceptions: ProduceDeliveryDay[], count: number): string[] {
  const days: string[] = []
  for (let from = date; days.length < count; from = addDays(days[days.length - 1], 1)) {
    days.push(nextDeliveryDay(from, exceptions))
  }
  return days
}

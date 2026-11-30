/** Pomocnicze funkcje kalkulatora cen i edytora receptur rzeźni: nazwy nomenklatury i koszt pracy. */

/** Nazwa z nomenklatury sklepu bywa z przedrostkiem kodu ("36_GARMAZ"). */
export const cleanName = (name: string) => name.replace(/^\d+_/, '')

/** Koszt pracy w zł: godziny (minuty / 60) razy stawka; pusty bez czasu albo stawki. */
export function laborCost(minutes: number | null | undefined, rate: number | null | undefined) {
  return minutes && rate ? (minutes / 60) * rate : null
}

/** Czas pracy wpisany w godzinach ("1,5") na minuty; pusty = bez pracy, zły = undefined. */
export function parseLaborHours(raw: string): { value?: number | null; error?: string } {
  const text = raw.trim().replace(',', '.')
  if (text === '') return { value: null }
  const hours = Number(text)
  if (!Number.isFinite(hours) || hours <= 0) return { error: 'Podaj czas w godzinach' }
  const minutes = Math.round(hours * 60)
  if (minutes < 1 || minutes > 100_000) return { error: 'Nieprawidłowy czas' }
  return { value: minutes }
}

/** Stawka zł/h; pusta = bez pracy, zła = undefined. */
export function parseLaborRate(raw: string): { value?: number | null; error?: string } {
  const text = raw.trim().replace(',', '.')
  if (text === '') return { value: null }
  const rate = Number(text)
  if (!Number.isFinite(rate) || rate <= 0 || !/^\d+(\.\d{1,2})?$/.test(text)) return { error: 'Podaj stawkę w zł' }
  return { value: rate }
}

/** Minuty z serwera na godziny w polu ("1,5"). */
export const hoursField = (minutes: number | null | undefined) =>
  minutes ? String(Math.round((minutes / 60) * 100) / 100).replace('.', ',') : ''

const RATE_KEY = 'intermanage.laborRate'

/** Ostatnio użyta stawka w tej przeglądarce i sklepie, do podpowiedzi przy nowej kalkulacji. */
export function rememberedLaborRate(storeId: string): string {
  try {
    return localStorage.getItem(`${RATE_KEY}.${storeId}`) ?? ''
  } catch {
    return ''
  }
}

export function rememberLaborRate(storeId: string, rate: string) {
  try {
    if (rate.trim()) localStorage.setItem(`${RATE_KEY}.${storeId}`, rate.trim())
  } catch {
    // Bez localStorage stawka nie będzie podpowiadana.
  }
}

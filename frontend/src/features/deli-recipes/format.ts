const NUMBER = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 3 })

export const formatNumber = (value: number) => NUMBER.format(value)

/** Tekst w postaci do porównań: małe litery bez polskich znaków. */
export const plain = (value: string) =>
  value.replace(/ł/g, 'l').replace(/Ł/g, 'L').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase()

/** Każde słowo zapytania musi wystąpić w tekście (dowolna kolejność, bez polskich znaków). */
export function matchesText(text: string, query: string) {
  const words = plain(query).split(/\s+/).filter(Boolean)
  if (words.length === 0) return true
  const haystack = plain(text)
  return words.every((word) => haystack.includes(word))
}

/** Liczba wpisana z przecinkiem albo kropką; pusta = null, zła = undefined. */
export function parseNumber(raw: string): number | null | undefined {
  const text = raw.trim().replace(/\s+/g, '').replace(',', '.')
  if (text === '') return null
  if (!/^-?\d+(\.\d+)?$/.test(text)) return undefined
  return Number(text)
}

/** Liczba z serwera do pola tekstowego (z przecinkiem). */
export const toField = (value: number | null) => (value == null ? '' : String(value).replace('.', ','))

/** Klucz nazwy jak na serwerze: wielkie litery bez polskich znaków, pojedyncze spacje. */
export const nameKey = (name: string) => plain(name).toUpperCase().replace(/\s+/g, ' ').trim()

/**
 * Nietypowa ilość składnika, do sprawdzenia: więcej niż 1,5 × cała partia gotowego (PEKLOSOL 220 kg na 100 kg) albo
 * dodatek (nie mięso i nie podroby) ponad 20% partii. Ta sama reguła jest na serwerze (`RecipeAnomalies`), zmiana =
 * zmiana w obu.
 */
export function anomalyOf(
  name: string,
  quantity: number | null | undefined,
  unit: string,
  batchYield: number | null | undefined,
) {
  if (quantity == null || batchYield == null || batchYield <= 0) return null
  const kg = unit === 'kg' || unit === 'l' ? quantity : unit === 'g' || unit === 'ml' ? quantity / 1000 : null
  if (kg === null) return null
  if (kg > batchYield * 1.5) {
    return `Więcej niż cała partia: ${formatNumber(kg)} kg na ${formatNumber(batchYield)} kg gotowego`
  }
  const key = nameKey(name)
  const rawMeat = key.startsWith('MIESO') || key.startsWith('PODROBY')
  if (!rawMeat && kg > batchYield * 0.2) {
    return `Dodatek to ponad 20% partii: ${formatNumber(kg)} kg na ${formatNumber(batchYield)} kg gotowego`
  }
  return null
}

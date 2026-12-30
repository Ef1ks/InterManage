// Liczby po polsku bez zależności od Intl (Hermes na starszych Androidach ma okrojone locale).

function grouped(value: number, digits: number) {
  const fixed = Math.abs(value).toFixed(digits)
  const [whole, fraction] = fixed.split('.')
  const withSpaces = whole.replace(/\B(?=(\d{3})+(?!\d))/g, ' ')
  return `${value < 0 && Number(fixed) !== 0 ? '−' : ''}${withSpaces}${fraction ? `,${fraction}` : ''}`
}

export const money = (value: number | null | undefined) => (value == null ? '–' : `${grouped(value, 2)} zł`)
/** Kwota w pełnych złotych (wyniki sklepu, gdzie grosze nic nie mówią). */
export const wholeMoney = (value: number | null | undefined) =>
  value == null ? '–' : `${grouped(Math.round(value), 0)} zł`

/** Ilość: całe bez miejsc po przecinku, ułamki do 3 miejsc bez zbędnych zer. */
export function quantity(value: number | null | undefined) {
  if (value == null) return '–'
  if (Number.isInteger(value)) return grouped(value, 0)
  return grouped(value, 3).replace(/,?0+$/, '')
}

export const percent = (value: number | null | undefined) => (value == null ? '–' : `${grouped(value, 1)}%`)

/**
 * Chwila z serwera (z „Z” albo przesunięciem strefy) jako zapis w strefie telefonu; sama data i czas bez strefy zostają
 * bez zmian. Bez tego godziny były o 1-2 godziny za wczesne.
 */
function localIso(iso: string) {
  if (!/T.*(Z|[+-]\d{2}:?\d{2})$/i.test(iso)) return iso
  // Serwer podaje mikrosekundy, a zapis daty ma ich najwyżej trzy.
  const instant = new Date(iso.replace(/(\.\d{3})\d+/, '$1'))
  if (Number.isNaN(instant.getTime())) return iso
  return new Date(instant.getTime() - instant.getTimezoneOffset() * 60_000).toISOString().slice(0, 19)
}

/** RRRR-MM-DD (albo z godziną) → DD.MM.RRRR. */
export function date(iso: string | null | undefined) {
  if (!iso) return '–'
  const [y, m, d] = localIso(iso).slice(0, 10).split('-')
  return `${d}.${m}.${y}`
}

export function shortDate(iso: string) {
  const [, m, d] = localIso(iso).slice(0, 10).split('-')
  return `${d}.${m}`
}

export function dateTime(iso: string | null | undefined) {
  if (!iso) return '–'
  const local = localIso(iso)
  return `${date(local)} ${local.slice(11, 16)}`
}

/** Dzień (RRRR-MM-DD) i godzina (GG:MM) chwili z serwera w strefie telefonu. */
export const dayOf = (iso: string) => localIso(iso).slice(0, 10)
export const timeOf = (iso: string) => localIso(iso).slice(11, 16)

export function addDays(iso: string, days: number) {
  const [y, m, d] = iso.slice(0, 10).split('-').map(Number)
  const value = new Date(Date.UTC(y, m - 1, d + days))
  return value.toISOString().slice(0, 10)
}

export const withoutLeadingZeros = (code: string | null | undefined) => code?.replace(/^0+/, '') ?? ''

/** Oficjalny EAN jest wszędzie tym samym towarem, a kody wagi i sklepu (od 2) w każdym sklepie innym. */
export function isOfficialEan(ean: string | null | undefined) {
  const code = withoutLeadingZeros(ean?.trim())
  return /^\d{8,}$/.test(code) && !(code.length >= 12 && code.startsWith('2'))
}

/** Marża % od sprzedaży brutto, jak w aplikacji. */
export function marginPercent(salePriceGross: number | null, purchaseNet: number | null, vatPercent: number | null) {
  if (salePriceGross == null || purchaseNet == null || vatPercent == null || salePriceGross <= 0) return null
  const net = salePriceGross / (1 + vatPercent / 100)
  return ((net - purchaseNet) / salePriceGross) * 100
}

/** Odmiana po liczbie: 1 zmiana, 3 zmiany, 5 zmian, 12 zmian, 22 zmiany. */
export function plural(count: number, one: string, few: string, many: string) {
  if (count === 1) return one
  const ones = count % 10
  const tens = count % 100
  return ones >= 2 && ones <= 4 && (tens < 12 || tens > 14) ? few : many
}

/** Kwota w pełnych złotych, do raportów (jak `formatZloty` w przeglądarce). */
export const zloty = (value: number | null | undefined) => (value == null ? '–' : `${grouped(Math.round(value), 0)} zł`)

/** Zmiana kwoty ze znakiem: +1 250 zł, −380 zł. */
export const zlotyChange = (value: number) => `${value > 0 ? '+' : ''}${zloty(value)}`

/** Nazwa rejonu bez kodu z kartoteki („01_DELIKATESY” → „DELIKATESY”), bo kod stoi obok. */
export const nomenclatureName = (name: string) => name.replace(/^\d+_/, '')

/** Zmiana w punktach procentowych ze znakiem: +1,2 p.p. */
export const points = (value: number) => `${value >= 0 ? '+' : '−'}${grouped(Math.abs(value), 1)} p.p.`

/** Marża % od sprzedaży brutto z sum (null bez sprzedaży). */
export const shareOf = (part: number | null | undefined, whole: number) =>
  part == null || whole === 0 ? null : (part / whole) * 100

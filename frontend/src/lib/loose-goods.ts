/**
 * Towar na luz: klient kupuje go na wagę, więc nazwa nowego artykułu nie ma gramatury. Ta sama reguła co w backendzie
 * ({@code LooseGoods}), tu dla podrodziny wybranej przez człowieka.
 */

/** Nomenklatury lad i stoisk na wagę; są w nich też opakowania na sztuki, więc sam kod nie wystarcza. */
const LOOSE_CODES = '24 32 33 36 46 1572 1573 1574 1575 1576 1940 3401 3501 3502'.split(' ')
const LOOSE_WORD = /(?<![A-Z])LUZ(?:EM)?(?![A-Z])/i
const MEASURE = /(?<![\d,.+])(?:\d{1,3}\s*[X×*]\s*)?(\d+(?:[.,]\d+)?)\s*(KG|GR|G)(?![A-Z])/i
const LITRES = /\d\s*(?:ML|LTR|CL|L)(?![A-Z])/i

export function isInvoicedPerKg(invoiceUnit: string | null) {
  return /^(kg|kgm|kilogram)\.?$/i.test(invoiceUnit?.trim() ?? '')
}

export function isLooseGoods(
  subfamilyCode: string | null,
  invoiceUnit: string | null,
  ...names: (string | null | undefined)[]
) {
  const known = names.filter((name): name is string => Boolean(name))
  if (known.some((name) => LITRES.test(name))) return false
  if (known.some((name) => LOOSE_WORD.test(name))) return true
  if (!subfamilyCode || !LOOSE_CODES.some((code) => subfamilyCode.startsWith(code))) return false
  if (isInvoicedPerKg(invoiceUnit)) return true
  const match = known.map((name) => MEASURE.exec(name)).find(Boolean)
  if (!match || /[X×*]/i.test(match[0])) return false
  const value = Number(match[1].replace(',', '.'))
  return (match[2].toUpperCase() === 'KG' ? value : value / 1000) >= 1
}

/** Nazwa bez gramatury; sama gramatura zostaje, żeby nazwa nie była pusta. */
export function withoutMeasure(name: string) {
  const text = name.replace(new RegExp(MEASURE.source, 'gi'), ' ').replace(/\s+/g, ' ').trim()
  return text || name
}

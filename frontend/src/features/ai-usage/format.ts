import type { AiFeature, AiUsageSummary } from '@/lib/types'

export const tokenFormat = new Intl.NumberFormat('pl-PL', { useGrouping: 'always' })

const costFormat = new Intl.NumberFormat('pl-PL', {
  style: 'currency',
  currency: 'USD',
  currencyDisplay: 'narrowSymbol',
})

/** Koszt w dolarach; kwota poniżej centa to „< 0,01 $”, brak ceny modelu „–”. */
export function formatCost(cost: number | null) {
  if (cost === null) return '–'
  return cost > 0 && cost < 0.01 ? `< ${costFormat.format(0.01)}` : costFormat.format(cost)
}

export const AI_FEATURE_LABELS: Record<AiFeature, string> = {
  DATA_ENTRY_SUGGESTIONS: 'Wprowadzanie danych: podrodziny artykułów',
  DATA_ENTRY_BRANDS: 'Wprowadzanie danych: nazwy i marki',
  DATA_ENTRY_NAMES: 'Wprowadzanie danych: skracanie nazw',
  MEAT_SCAN: 'Zakup mięsa: odczyt WZ',
  BAKERY_SCAN: 'Weryfikacja piekarni: odczyt WZ',
  PLU_LABEL_SCAN: 'Karta PLU: odczyt etykiety',
  DELIVERY_DOCUMENT_SCAN: 'Przyjęcie dostaw: odczyt dokumentu',
  DELIVERY_ENTRY: 'Przyjęcie dostaw: wprowadzanie',
  DELIVERY_INVOICE_PICK: 'Przyjęcie dostaw: wybór faktury ze zdjęcia',
  LEAFLET_NAME_CHECK: 'Opracowanie gazetki: sprawdzanie artykułów',
  ASSISTANT: 'Asystent AI: pytania o sprzedaż i zakupy',
  WEB_SEARCH: 'Asystent: szukanie w internecie',
  PRODUCE_CALENDAR: 'Zamówienie warzyw: kalendarz sezonowości',
  ORDER_FORM_SCAN: 'Asystent: skan formularza zamówienia',
  DOCUMENT_SCAN: 'Asystent: odczyt dokumentu',
  PRODUCE_LEAFLET: 'Zamówienie warzyw: zapowiedzi gazetki',
  PRICE_OPPORTUNITIES: 'Okazje cenowe: uzasadnienia',
  DEPARTMENT_GROWTH: 'Działy na tle sklepu: wyjaśnienia',
  STOCKTAKE_ANOMALIES: 'Inwentaryzacja: raport anomalii',
  OFFER_NOMENCLATURE: 'Oferty hurtowni: podrodziny nowych towarów',
}

/** Krótki opis zużycia do komunikatu: „Model gemini-…: 12 345 tokenów (2 zapytania)”. */
export function usageLabel(usage: AiUsageSummary) {
  const requests = usage.requests === 1 ? '1 zapytanie' : `${usage.requests} ${plural(usage.requests)}`
  return `Model ${usage.model}: ${tokenFormat.format(usage.totalTokens)} tokenów (${requests})`
}

function plural(count: number) {
  const tens = count % 100
  const ones = count % 10
  return ones >= 2 && ones <= 4 && (tens < 12 || tens > 14) ? 'zapytania' : 'zapytań'
}

import type { AiFeature, AiUsageSummary } from '@/lib/types'

export const tokenFormat = new Intl.NumberFormat('pl-PL', { useGrouping: 'always' })

export const AI_FEATURE_LABELS: Record<AiFeature, string> = {
  DATA_ENTRY_SUGGESTIONS: 'Wprowadzanie danych: uzupełnianie artykułów',
  DATA_ENTRY_NAMES: 'Wprowadzanie danych: skracanie nazw',
  MEAT_SCAN: 'Zakup mięsa: odczyt WZ',
  BAKERY_SCAN: 'Weryfikacja piekarni: odczyt WZ',
  PLU_LABEL_SCAN: 'Karta PLU: odczyt etykiety',
  DELIVERY_DOCUMENT_SCAN: 'Przyjęcie dostaw: odczyt dokumentu',
  DELIVERY_ENTRY: 'Przyjęcie dostaw: wprowadzanie',
  DELIVERY_INVOICE_PICK: 'Przyjęcie dostaw: wybór faktury ze zdjęcia',
  LEAFLET_NAME_CHECK: 'Opracowanie gazetki: sprawdzanie artykułów',
  ASSISTANT: 'Asystent AI: pytania o sprzedaż i zakupy',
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

import { keepPreviousData, useQueries, useQuery } from '@tanstack/react-query'

import { reportsKey } from '@/features/sales/api'
import { api } from '@/lib/api'
import type { ArticleLinkSource } from '@/lib/types'

/** Okresy sprzedaży do wyboru (dni do ostatniego dnia sprzedaży), jak `PriceOpportunityService.PERIODS`. */
export const OPPORTUNITY_PERIODS = [60, 90, 180] as const
export type OpportunityPeriod = (typeof OPPORTUNITY_PERIODS)[number]
export const DEFAULT_OPPORTUNITY_PERIOD: OpportunityPeriod = 90
/** Uzasadnień AI na jedno żądanie (jedno zapytanie do modelu), jak `PriceOpportunityService.NOTE_BATCH`. */
export const NOTE_BATCH = 20

export type OpportunityConfidence = 'HIGH' | 'MEDIUM' | 'LOW'
/**
 * Dowód podwyżki: inne sklepy drożej, nasza podwyżka bez spadku sprzedaży, marża poniżej wymaganej; odwrotnie (cena
 * odstrasza): po naszej podwyżce sprzedaż spadła, inny sklep taniej sprzedaje względnie więcej.
 */
export type OpportunityEvidence = 'MARKET' | 'HISTORY' | 'LOW_MARGIN' | 'LOST_SALES' | 'CHEAPER_SELLS_MORE'

export type OpportunityStore = { id: string; number: string; name: string }

export type OpportunityStrength = {
  quantityPerMonth: number
  saleGrossPerMonth: number
  /** % sztuk sprzedanych poza dniami promocji i gazetki. */
  regularShare: number
  /** Miejsce w sklepie według sztuk poza promocją. */
  rank: number
  steadyMonths: number
  /** % zmiany 3 ostatnich pełnych miesięcy wobec 3 wcześniejszych. */
  trend: number | null
  marginPercent: number | null
}

export type OpportunityStorePrice = {
  storeId: string
  storeNumber: string
  storeName: string
  price: number
  quantityPerMonth: number
  /** Sztuki na 1000 zł obrotu całego sklepu w okresie. */
  demand: number | null
}

export type OpportunityPriceChange = {
  month: string
  priceBefore: number
  priceAfter: number
  quantityBefore: number
  quantityAfter: number
  held: boolean
}

export type OpportunityRaise = {
  price: number
  suggestedPrice: number
  marginNow: number | null
  marginAfter: number | null
  requiredMargin: number | null
  monthlyGain: number
  evidence: OpportunityEvidence[]
  confidence: OpportunityConfidence
  stores: OpportunityStorePrice[]
  history: OpportunityPriceChange | null
}

/** Dlaczego dostawa była jednorazowa: cena nietypowa, dużo taniej niż zwykle w tamtym sklepie, nietypowo duża partia. */
export type OpportunityOneOff = 'OUTLIER' | 'PRICE' | 'QUANTITY'

/** Przyjęcie PZ sklepu; `price` = cena netto za naszą sztukę, ilość i opakowanie jak na bonie. */
export type OpportunityDelivery = {
  storeId: string
  storeNumber: string
  storeName: string
  ourStore: boolean
  documentId: string
  number: string
  date: string
  supplierCode: string | null
  supplierName: string | null
  quantity: number
  packFactor: number
  price: number
  invoiceId: string | null
  invoiceNumber: string | null
  oneOff: OpportunityOneOff | null
}

export type OpportunityPurchase = {
  ours: OpportunityDelivery
  offer: OpportunityDelivery
  sameSupplier: boolean
  monthlyGain: number
  confidence: OpportunityConfidence
  /** Taniej było tylko jednorazowo: osobna kategoria, nie wchodzi do zysku okazji. */
  oneOff: boolean
  /** Ostatnie dostawy wszystkich sklepów, od najnowszej. */
  deliveries: OpportunityDelivery[]
}

/** Cena odstrasza klientów: propozycja obniżki i szacunek, czy zwróci marżę (ujemny zysk = nie zwróci). */
export type OpportunityLower = {
  price: number
  suggestedPrice: number
  quantityNow: number
  quantityExpected: number
  marginNow: number | null
  marginAfter: number | null
  monthlyGain: number
  ourDemand: number
  evidence: OpportunityEvidence[]
  confidence: OpportunityConfidence
  stores: OpportunityStorePrice[]
  history: OpportunityPriceChange | null
}

export type OpportunityMonth = { month: string; quantity: number; price: number | null }

export type OpportunityNote = { why: string; caution: string | null; confidence: OpportunityConfidence }

export type OpportunityRow = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  nomenclature: string | null
  strength: OpportunityStrength
  raise: OpportunityRaise | null
  purchase: OpportunityPurchase | null
  lower: OpportunityLower | null
  monthlyGain: number
  months: OpportunityMonth[]
  note: OpportunityNote | null
  /** Do okna łączenia z tym samym towarem pod innym kodem w innym sklepie; `null` przy jednym sklepie. */
  link: ArticleLinkSource | null
}

export type PriceOpportunityReport = {
  from: string | null
  to: string | null
  purchasesFrom: string
  strongCount: number
  aiAvailable: boolean
  stores: OpportunityStore[]
  rows: OpportunityRow[]
}

const path = (storeId: string) => `/stores/${storeId}/reports/price-opportunities`

export function usePriceOpportunities(storeId: string, days: OpportunityPeriod, nomenclatures: string[]) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'price-opportunities', days, nomenclatures] as const,
    // Serwer trzyma wynik 10 minut, więc zmiana działu i powrót do raportu liczą się od razu.
    staleTime: 5 * 60_000,
    placeholderData: keepPreviousData,
    queryFn: () => {
      const params = new URLSearchParams({ days: String(days) })
      nomenclatures.forEach((code) => params.append('nomenclatures', code))
      return api<PriceOpportunityReport>(`${path(storeId)}?${params}`)
    },
  })
}

/**
 * Uzasadnienia AI pokazanych wierszy bez uzasadnienia, paczkami po {@link NOTE_BATCH}: każda paczka to najwyżej jedno
 * zapytanie do modelu, a serwer zapisuje odpowiedź, więc ponowne otwarcie raportu bierze ją z bazy. Paczki zależą tylko
 * od kolejności wierszy, więc pokazanie kolejnych wierszy dokłada paczkę, a nie pyta od nowa.
 */
export function useOpportunityNotes(storeId: string, days: OpportunityPeriod, itm8s: string[], enabled: boolean) {
  const batches: string[][] = []
  for (let i = 0; i < itm8s.length; i += NOTE_BATCH) batches.push(itm8s.slice(i, i + NOTE_BATCH))
  const results = useQueries({
    queries: batches.map((batch) => ({
      queryKey: [...reportsKey(storeId), 'price-opportunities', days, 'notes', batch] as const,
      enabled,
      staleTime: Infinity,
      retry: 1,
      queryFn: () =>
        api<{ itm8: string; note: OpportunityNote }[]>(`${path(storeId)}/notes?days=${days}`, {
          method: 'POST',
          json: { itm8s: batch },
        }),
    })),
  })
  const notes = new Map<string, OpportunityNote>()
  const pending = new Set<string>()
  let failed = false
  results.forEach((result, index) => {
    result.data?.forEach((item) => notes.set(item.itm8, item.note))
    if (result.isPending && enabled) batches[index].forEach((itm8) => pending.add(itm8))
    failed ||= result.isError
  })
  return { notes, pending, failed, retry: () => results.forEach((result) => result.isError && result.refetch()) }
}

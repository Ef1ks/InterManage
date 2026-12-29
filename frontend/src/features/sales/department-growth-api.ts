import { keepPreviousData, useQueries, useQuery } from '@tanstack/react-query'

import { reportsKey } from '@/features/sales/api'
import type { Periods } from '@/features/sales/periods'
import { api, ApiError } from '@/lib/api'
import type { ArticleLinkSource } from '@/lib/types'

/** Dział wobec wzrostu całego sklepu; `TOO_SMALL`: odstaje, ale sprzedaje za mało, żeby % coś znaczył. */
export type DepartmentStatus = 'ABOVE' | 'BELOW' | 'WITHIN' | 'TOO_SMALL'

export type GrowthCauseKind = 'NEW_ARTICLES' | 'LOST_ARTICLES' | 'PROMOTION' | 'STOCK_GAPS' | 'PRICE' | 'DEMAND'

export type GrowthStore = {
  id: string
  number: string
  name: string
  previous: number | null
  current: number | null
  growth: number | null
  /** Sprzedaż sklepu obejmuje oba okresy; bez tego sklep nie bierze udziału w porównaniu. */
  complete: boolean
}

export type GrowthFamily = {
  code: string
  name: string | null
  previous: number
  current: number
  growth: number | null
  excess: number
}

export type GrowthArticleStore = {
  storeId: string
  /** `UNKNOWN`: kod lokalny bez pary, nie wiadomo, czy sklep ma ten towar. */
  presence: 'SOLD' | 'NOT_SOLD' | 'UNKNOWN'
  previous: number | null
  current: number | null
  growth: number | null
  /** % sprzedaży z dni promocji. */
  currentPromotion: number | null
}

export type GrowthArticle = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  previous: number
  current: number
  growth: number | null
  excess: number
  previousQuantity: number
  currentQuantity: number
  previousPrice: number | null
  currentPrice: number | null
  previousPromotion: number | null
  currentPromotion: number | null
  /** Najdłuższa przerwa w sprzedaży (dni) artykułu, który schodzi regularnie. */
  previousGap: number | null
  currentGap: number | null
  cause: GrowthCauseKind
  stores: GrowthArticleStore[]
  link: ArticleLinkSource | null
}

export type StoreDepartment = {
  storeId: string
  verdict: 'SAME' | 'OPPOSITE' | 'NORMAL' | 'NO_DATA'
  previous: number | null
  current: number | null
  growth: number | null
  difference: number | null
}

/** Artykuł, który sprzedają inne sklepy, a my nie; `storeId`: sklep, który sprzedał najwięcej. */
export type GrowthCandidate = {
  storeId: string
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  current: number
  quantity: number
  storeCount: number
}

export type GrowthNote = {
  why: string
  otherStores: string | null
  actions: string[]
  caution: string | null
  confidence: 'HIGH' | 'MEDIUM' | 'LOW'
}

export type GrowthDepartment = {
  code: string
  name: string | null
  status: DepartmentStatus
  previous: number
  current: number
  growth: number | null
  /** Wzrost działu minus wzrost sklepu, p.p. */
  difference: number | null
  /** O ile zł więcej (mniej), niż gdyby dział rósł jak cały sklep. */
  excess: number
  previousMargin: number | null
  currentMargin: number | null
  causes: { kind: GrowthCauseKind; value: number }[]
  families: GrowthFamily[]
  articles: GrowthArticle[]
  stores: StoreDepartment[]
  candidates: GrowthCandidate[]
  note: GrowthNote | null
}

export type DepartmentGrowthReport = {
  previousFrom: string
  previousTo: string
  currentFrom: string
  currentTo: string
  threshold: number
  aiAvailable: boolean
  /** Dlaczego nie da się porównać okresów; wtedy bez działów. */
  problem: string | null
  /** Święta i niedziele handlowe, które wypadły inaczej w obu okresach. */
  calendar: string[]
  /** Bieżący sklep pierwszy. */
  stores: GrowthStore[]
  departments: GrowthDepartment[]
}

const path = (storeId: string) => `/stores/${storeId}/reports/department-growth`
const query = ({ previous, current }: Periods) =>
  new URLSearchParams({
    previousFrom: previous.from,
    previousTo: previous.to,
    currentFrom: current.from,
    currentTo: current.to,
  })

export function useDepartmentGrowth(storeId: string, periods: Periods, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'department-growth', periods] as const,
    enabled,
    // Serwer trzyma wynik 10 minut, więc powrót do raportu liczy się od razu.
    staleTime: 5 * 60_000,
    placeholderData: keepPreviousData,
    queryFn: () => api<DepartmentGrowthReport>(`${path(storeId)}?${query(periods)}`),
  })
}

/**
 * Wyjaśnienia AI działów bez zapisanego wyjaśnienia: do modelu idzie tylko dział `asked`, czyli rozwinięty przez
 * osobę (szybciej i taniej niż wszystkie naraz). Serwer zapisuje odpowiedź, więc potem raport bierze ją z bazy.
 */
export function useGrowthNotes(storeId: string, periods: Periods, codes: string[], asked: string | null) {
  const results = useQueries({
    queries: codes.map((code) => ({
      queryKey: [...reportsKey(storeId), 'department-growth', periods, 'notes', code] as const,
      enabled: code === asked,
      staleTime: Infinity,
      // 503: serwer sam już ponawiał i pytał zapasowy model. Zerwane połączenie ponawiamy, odpowiedź czeka w bazie.
      retry: (failures: number, error: Error) => failures < 1 && !(error instanceof ApiError && error.status === 503),
      queryFn: () =>
        api<{ code: string; note: GrowthNote }[]>(`${path(storeId)}/notes?${query(periods)}`, {
          method: 'POST',
          json: { codes: [code] },
        }),
    })),
  })
  const notes = new Map<string, GrowthNote>()
  const pending = new Set<string>()
  const failed = new Set<string>()
  results.forEach((result, index) => {
    const code = codes[index]
    const note = result.data?.find((item) => item.code === code)?.note
    if (note) notes.set(code, note)
    else if (result.isFetching || (result.isPending && code === asked)) pending.add(code)
    else if (result.isError || result.isSuccess) failed.add(code)
  })
  const retry = (code: string) => void results[codes.indexOf(code)]?.refetch()
  return { notes, pending, failed, retry }
}

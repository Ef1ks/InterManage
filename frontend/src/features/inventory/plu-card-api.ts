import { useMutation, useQuery } from '@tanstack/react-query'

import type { PluCode } from '@/features/assistant/plu-codes'
import { orderWorking } from '@/features/inventory/price-change-api'
import { api } from '@/lib/api'

/** Wartość Karty PLU wpisana ostatnio z programu; tego, co jest teraz w Mercalys, nie znamy. */
export type SentPluText = { value: string; sentAt: string }

/** Artykuł do okna „Zmień Kartę PLU” na karcie artykułu (PluCardArticle). */
export type PluCardArticle = {
  itm8: string
  name: string | null
  /** Pusty = artykuł nie ma kodu PLU, więc nie ma czego zmieniać. */
  pluCode: string | null
  scaleEan: string | null
  composition: SentPluText | null
  producer: SentPluText | null
  storage: SentPluText | null
  shelfLifeDays: SentPluText | null
  order: PluCode | null
}

const path = (storeId: string) => `/stores/${storeId}/plu-codes`
const WORKING_REFRESH_MS = 15_000

export type PluCardFieldName = 'COMPOSITION' | 'PRODUCER' | 'STORAGE' | 'SHELF_LIFE'

/** Puste pole = bez zmian w Mercalys; do wyczyszczenia służy `clear`. */
export type PluCardChangeRequest = {
  itm8: string
  composition: string | null
  producer: string | null
  storage: string | null
  shelfLifeDays: number | null
  clear: PluCardFieldName[]
}

/** Kod PLU artykułu, teksty wpisane ostatnio z programu i stan ostatniego zlecenia. */
export function usePluCardArticle(storeId: string, itm8: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'plu-codes', 'article', itm8],
    queryFn: () => api<PluCardArticle>(`${path(storeId)}/article?${new URLSearchParams({ itm8 })}`),
    refetchInterval: ({ state }) => (orderWorking(state.data?.order?.status) ? WORKING_REFRESH_MS : false),
  })
}

export function useChangePluCard(storeId: string) {
  return useMutation({
    mutationFn: (change: PluCardChangeRequest) =>
      api<PluCode>(path(storeId), { method: 'POST', json: { ...change, textsOnly: true } }),
  })
}

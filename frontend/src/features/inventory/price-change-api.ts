import { useMutation, useQuery } from '@tanstack/react-query'

import type { PromotionRequest } from '@/features/assistant/promotions'
import { api } from '@/lib/api'

/** Artykuł do okna „Zmień cenę” na karcie artykułu (PriceChangeArticle). */
export type PriceChangeArticle = {
  itm8: string
  ean: string
  name: string | null
  vatPercent: number | null
  /** Obecna cena brutto bez promocji; po udanej zmianie już nowa, zanim przyjdzie raport kartoteki. */
  salePrice: number | null
  /** Netto z ostatniego przyjęcia, a bez niego z kartoteki (wtedy bez daty). */
  lastPurchasePrice: number | null
  lastPurchaseDate: string | null
  requiredMargin: number | null
  /** Ceny zmienia Kierownik i wyżej. */
  allowed: boolean
  /** Ostatnia zmiana ceny tego artykułu; puste ceny = bez zmiany. */
  order: {
    request: PromotionRequest
    price: number | null
    newPurchasePrice: number | null
    createdAt: string
  } | null
}

const path = (storeId: string) => `/stores/${storeId}/promotion-requests`

/** Zmiany przychodzą na żywo (temat `promotion-requests`), odpytywanie jest tylko na zapas. */
const WORKING_REFRESH_MS = 15_000

export const orderWorking = (status: string | undefined) =>
  status === 'LINKING' || status === 'WAITING' || status === 'RUNNING'

/** Obecne ceny artykułu, wymagana marża i stan ostatniej zmiany ceny. */
export function usePriceChangeArticle(storeId: string, itm8: string, enabled = true) {
  return useQuery({
    queryKey: ['stores', storeId, 'promotion-requests', 'article', itm8],
    queryFn: () => api<PriceChangeArticle>(`${path(storeId)}/article?${new URLSearchParams({ itm8 })}`),
    enabled,
    refetchInterval: ({ state }) => (orderWorking(state.data?.order?.request.status) ? WORKING_REFRESH_MS : false),
  })
}

/** Zmiana ceny z karty artykułu: to samo zlecenie co z asystenta. `confirmed`: osoba widziała ostrzeżenie o marży. */
export function useChangePrice(storeId: string) {
  return useMutation({
    mutationFn: ({
      itm8,
      price,
      newPurchasePrice,
      confirmed,
    }: {
      itm8: string
      price: number | null
      newPurchasePrice: number | null
      confirmed: boolean
    }) =>
      api<PromotionRequest[]>(path(storeId), {
        method: 'POST',
        json: { confirmed, items: [{ code: itm8, price, newPurchasePrice }] },
      }),
  })
}

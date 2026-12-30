import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect } from 'react'

import { api } from '@/lib/api'
import type { PluCode } from '@/lib/assistant'
import type { PromotionRequest } from '@/lib/assistant-tasks'
import { onLiveMessage } from '@/lib/live'

/*
 * Zmiana ceny i Karty PLU z karty artykułu, jak w przeglądarce (`features/inventory/price-change-api.ts`
 * i `plu-card-api.ts`): te same zlecenia co z asystenta, makro robi komputer sklepu.
 */

/** `computer`: komputer sklepu, który to robi. */
type OnComputer = { computer?: string | null }

/** Artykuł do okna „Zmień cenę”; ceny zmienia Kierownik i wyżej (`allowed`). */
export type PriceChangeArticle = {
  itm8: string
  vatPercent: number | null
  /** Obecna cena brutto bez promocji; po udanej zmianie już nowa, zanim przyjdzie raport kartoteki. */
  salePrice: number | null
  /** Netto z ostatniego przyjęcia, a bez niego z kartoteki (wtedy bez daty). */
  lastPurchasePrice: number | null
  lastPurchaseDate: string | null
  requiredMargin: number | null
  allowed: boolean
  order: {
    request: PromotionRequest & OnComputer & { itemCount: number }
    price: number | null
    newPurchasePrice: number | null
    createdAt: string
  } | null
}

/** Wartość Karty PLU wpisana ostatnio z programu; tego, co jest teraz w Mercalys, nie znamy. */
export type SentPluText = { value: string; sentAt: string }

export type PluCardArticle = {
  itm8: string
  pluCode: string | null
  scaleEan: string | null
  composition: SentPluText | null
  producer: SentPluText | null
  storage: SentPluText | null
  shelfLifeDays: SentPluText | null
  order: (PluCode & OnComputer & { createdAt: string }) | null
}

export type PluCardFieldName = 'COMPOSITION' | 'PRODUCER' | 'STORAGE' | 'SHELF_LIFE'

/** Puste pole = bez zmian w Mercalys; do wyczyszczenia służy `clear`. */
export type PluCardChangeRequest = {
  composition: string | null
  producer: string | null
  storage: string | null
  shelfLifeDays: number | null
  clear: PluCardFieldName[]
}

export type OrderTool = 'promotion-requests' | 'plu-codes'
export type OrderStep = 'retry' | 'cancel' | 'restore'

/** Zmiany przychodzą na żywo, odpytywanie jest tylko na zapas. */
const WORKING_REFRESH_MS = 15_000

const toolKey = (storeId: string, tool: OrderTool) => ['stores', storeId, tool] as const
const articlePath = (storeId: string, tool: OrderTool, itm8: string) =>
  `/stores/${storeId}/${tool}/article?itm8=${encodeURIComponent(itm8)}`

export const orderWorking = (status: string | undefined) =>
  status === 'LINKING' || status === 'WAITING' || status === 'RUNNING'

export function usePriceChangeArticle(storeId: string, itm8: string) {
  return useQuery({
    queryKey: [...toolKey(storeId, 'promotion-requests'), 'article', itm8],
    queryFn: () => api<PriceChangeArticle>(articlePath(storeId, 'promotion-requests', itm8)),
    refetchInterval: ({ state }) => (orderWorking(state.data?.order?.request.status) ? WORKING_REFRESH_MS : false),
  })
}

export function usePluCardArticle(storeId: string, itm8: string, enabled: boolean) {
  return useQuery({
    queryKey: [...toolKey(storeId, 'plu-codes'), 'article', itm8],
    queryFn: () => api<PluCardArticle>(articlePath(storeId, 'plu-codes', itm8)),
    enabled,
    refetchInterval: ({ state }) => (orderWorking(state.data?.order?.status) ? WORKING_REFRESH_MS : false),
  })
}

export function useChangePrice(storeId: string, itm8: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({
      confirmed,
      ...prices
    }: {
      price: number | null
      newPurchasePrice: number | null
      confirmed: boolean
    }) =>
      api<PromotionRequest[]>(`/stores/${storeId}/promotion-requests`, {
        method: 'POST',
        json: { confirmed, items: [{ code: itm8, ...prices }] },
      }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: toolKey(storeId, 'promotion-requests') }),
  })
}

export function useChangePluCard(storeId: string, itm8: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (change: PluCardChangeRequest) =>
      api<PluCode>(`/stores/${storeId}/plu-codes`, { method: 'POST', json: { itm8, ...change, textsOnly: true } }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: toolKey(storeId, 'plu-codes') }),
  })
}

export function useOrderStep(storeId: string, tool: OrderTool, id: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (step: OrderStep) => api<unknown>(`/stores/${storeId}/${tool}/${id}/${step}`, { method: 'POST' }),
    onSettled: () => queryClient.invalidateQueries({ queryKey: toolKey(storeId, tool) }),
  })
}

/** Makro ruszyło albo skończyło: stan na karcie artykułu odświeża się od razu. */
export function useLiveOrders(storeId: string) {
  const queryClient = useQueryClient()
  useEffect(
    () =>
      onLiveMessage(({ topic }) => {
        if (topic === 'promotion-requests' || topic === 'plu-codes') {
          void queryClient.invalidateQueries({ queryKey: toolKey(storeId, topic) })
        }
      }),
    [queryClient, storeId],
  )
}

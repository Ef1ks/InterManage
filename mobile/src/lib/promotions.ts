import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api } from './api'
import type { EndingPromotion, EndingPromotions, PromotionRemoval } from './types'

const key = (storeId: string) => ['stores', storeId, 'ending-promotions'] as const
const path = (storeId: string) => `/stores/${storeId}/ending-promotions`

/** Promocje zakończone w ostatnim tygodniu i kończące się dziś i jutro, z oznaczeniem „zdjęte”. */
export function useEndingPromotions(storeId: string | undefined) {
  return useQuery({
    queryKey: key(storeId ?? ''),
    queryFn: () => api<EndingPromotions>(path(storeId!)),
    enabled: storeId !== undefined,
    staleTime: 60_000,
    refetchInterval: 5 * 60_000,
  })
}

export type EndingTab = 'AFTER' | 'TODAY' | 'TOMORROW' | 'REMOVED'

/** Zakładka promocji: zdjęte osobno, pozostałe po dniu końca wobec dzisiejszego dnia sklepu. */
export function tabOf(item: EndingPromotion, today: string): EndingTab {
  if (item.removal) return 'REMOVED'
  if (item.endDate < today) return 'AFTER'
  if (item.endDate === today) return 'TODAY'
  return 'TOMORROW'
}

/**
 * Oznaczenie „zdjęte” i jego cofnięcie. Odpowiedź podmienia wiersz w pamięci zapytań, więc lista nie pobiera się od
 * nowa po każdym dotknięciu (pracownik odhacza artykuły jeden po drugim).
 */
export function useRemovalActions(storeId: string) {
  const queryClient = useQueryClient()
  const patch = (itm8: string, endDate: string, removal: PromotionRemoval | null) =>
    queryClient.setQueryData<EndingPromotions>(key(storeId), (data) =>
      data
        ? {
            ...data,
            items: data.items.map((item) =>
              item.itm8 === itm8 && item.endDate === endDate ? { ...item, removal } : item,
            ),
          }
        : data,
    )
  return {
    remove: useMutation({
      mutationFn: (item: EndingPromotion) =>
        api<PromotionRemoval>(`${path(storeId)}/removals`, {
          method: 'POST',
          json: { itm8: item.itm8, endDate: item.endDate },
        }),
      onSuccess: (removal, item) => patch(item.itm8, item.endDate, removal),
    }),
    cancel: useMutation({
      mutationFn: (item: EndingPromotion) =>
        api<void>(`${path(storeId)}/removals/${item.removal!.id}`, { method: 'DELETE' }),
      onSuccess: (_, item) => patch(item.itm8, item.endDate, null),
      onError: () => void queryClient.invalidateQueries({ queryKey: key(storeId) }),
    }),
  }
}

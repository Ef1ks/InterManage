import { useMutation, useQuery } from '@tanstack/react-query'

import { api } from '@/lib/api'
import { queryClient } from '@/lib/query-client'
import type { ProduceOverview, ProducePriceResult } from '@/lib/types'

/** Kontrola cen zakupów świeżych (uprawnienie jak wprowadzanie danych). */
export const producePath = '/kontrola-cen-swiezych'

const path = (storeId: string) => `/stores/${storeId}/produce`

/** Dostawy z warzywami do ustawienia cen; co minutę, bo dochodzą z wprowadzanych faktur i dostaw z bazy. */
export function useProduceOverview(storeId: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'produce'],
    queryFn: () => api<ProduceOverview>(path(storeId)),
    refetchInterval: 60_000,
  })
}

/** Akceptacja całej dostawy: pozycje zostają w obecnej cenie, a dostawa znika z tabeli od razu. */
export function useAcceptProduceBatch(storeId: string) {
  return useMutation({
    mutationFn: (batchId: string) => api<void>(`${path(storeId)}/batches/${batchId}/accept`, { method: 'POST' }),
  })
}

/**
 * Cofa akceptację dostawy („Przywróć” w powiadomieniu). Zwykłe wywołanie, nie hook: karta dostawy znika po
 * akceptacji, a powiadomienie zostaje.
 */
export async function restoreProduceBatch(storeId: string, batchId: string) {
  await api<void>(`${path(storeId)}/batches/${batchId}/restore`, { method: 'POST' })
  await queryClient.invalidateQueries({ queryKey: ['stores', storeId, 'produce'] })
}

export function useChangeProducePrices(storeId: string) {
  return useMutation({
    mutationFn: (items: { lineId: string; price: number }[]) =>
      api<ProducePriceResult>(`${path(storeId)}/prices`, { method: 'POST', json: { items } }),
  })
}

/** Warzywa innego sklepu do okna łączenia artykułów. */
export function useProduceLinkCandidates(storeId: string, otherStoreIds: string[], enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'produce', 'link-candidates', otherStoreIds],
    queryFn: async () =>
      Object.fromEntries(
        await Promise.all(
          otherStoreIds.map(
            async (id) =>
              [
                id,
                await api<{ itm8: string; name: string | null; brand: string | null; nomenclature: string | null }[]>(
                  `${path(storeId)}/link-candidates?store=${id}`,
                ),
              ] as const,
          ),
        ),
      ),
    enabled: enabled && otherStoreIds.length > 0,
  })
}

export const producePdfPath = (storeId: string, batchId: string) => `${path(storeId)}/batches/${batchId}/pdf`

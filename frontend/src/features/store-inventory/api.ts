import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { collectorFilesKey } from '@/features/collectors/files-api'
import { api } from '@/lib/api'
import type { AgentMacroJob, InventoryArticles, InventoryDetails, StoreInventory } from '@/lib/types'

/*
 * Inwentura prowadzona w Mercalys. Należą do niej pliki inwentaryzacji wgrane od początku liczenia; każdy wchodzi do
 * Mercalys raz, czego pilnuje serwer (`CollectorFile.load.again`).
 */

export const inventoryKey = (storeId: string) => ['stores', storeId, 'inventories'] as const
const basePath = (storeId: string) => `/stores/${storeId}/inventories`
const PAGE = 100

export function useInventories(storeId: string) {
  return useQuery({
    queryKey: [...inventoryKey(storeId), 'list'],
    queryFn: () => api<StoreInventory[]>(basePath(storeId)),
  })
}

/** Trwająca inwentura; `inventory` puste, gdy żadnej nie ma. */
export function useCurrentInventory(storeId: string, enabled = true) {
  return useQuery({
    queryKey: [...inventoryKey(storeId), 'current'],
    queryFn: () => api<{ inventory: StoreInventory | null }>(`${basePath(storeId)}/current`),
    enabled,
  })
}

export function useInventoryDetails(storeId: string, id: string) {
  return useQuery({
    queryKey: [...inventoryKey(storeId), id, 'details'],
    queryFn: () => api<InventoryDetails>(`${basePath(storeId)}/${id}`),
  })
}

export function useInventoryArticles(storeId: string, id: string, search: string) {
  return useInfiniteQuery({
    queryKey: [...inventoryKey(storeId), id, 'articles', search],
    queryFn: ({ pageParam }) =>
      api<InventoryArticles>(
        `${basePath(storeId)}/${id}/articles?search=${encodeURIComponent(search)}&offset=${pageParam}&limit=${PAGE}`,
      ),
    initialPageParam: 0,
    getNextPageParam: (last, pages) => (pages.length * PAGE < last.total ? pages.length * PAGE : undefined),
    placeholderData: (previous) => previous,
  })
}

export type SaveInventory = { number: number; name: string; startedAt: string }

export function useSaveInventory(storeId: string, id?: string) {
  return useMutation({
    mutationFn: (json: SaveInventory) =>
      api<StoreInventory>(id ? `${basePath(storeId)}/${id}` : basePath(storeId), { method: id ? 'PUT' : 'POST', json }),
  })
}

export function useCloseInventory(storeId: string) {
  return useMutation({
    mutationFn: ({ id, action }: { id: string; action: 'close' | 'reopen' }) =>
      api<StoreInventory>(`${basePath(storeId)}/${id}/${action}`, { method: 'POST' }),
  })
}

/** Wczytanie pliku inwentaryzacji makrem; `confirmed`: osoba sprawdziła, że w Mercalys go nie ma. */
export function useLoadInventoryFile(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    meta: { invalidates: false },
    mutationFn: ({ fileId, ...json }: { fileId: string; copies: number; confirmed: boolean; agentId?: string }) =>
      api<AgentMacroJob>(`/stores/${storeId}/collector-files/${fileId}/load`, { method: 'POST', json }),
    onSettled: () => {
      void queryClient.invalidateQueries({ queryKey: collectorFilesKey(storeId) })
      void queryClient.invalidateQueries({ queryKey: inventoryKey(storeId) })
      void queryClient.invalidateQueries({ queryKey: ['stores', storeId, 'agent-macros', 'recent'] })
    },
  })
}

import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { collectorFilesKey } from '@/features/collectors/files-api'
import { api } from '@/lib/api'
import type {
  AgentMacroJob,
  InventoryArticles,
  InventoryDetails,
  InventoryFilterOptions,
  InventoryNomenclature,
  InventoryProgress,
  StoreInventory,
} from '@/lib/types'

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

/** `query`: filtry z `filterQuery`. */
export function useInventoryArticles(storeId: string, id: string, query: string) {
  return useInfiniteQuery({
    queryKey: [...inventoryKey(storeId), id, 'articles', query],
    queryFn: ({ pageParam }) =>
      api<InventoryArticles>(`${basePath(storeId)}/${id}/articles?${query}&offset=${pageParam}&limit=${PAGE}`),
    initialPageParam: 0,
    getNextPageParam: (last, pages) => (pages.length * PAGE < last.total ? pages.length * PAGE : undefined),
    placeholderData: (previous) => previous,
  })
}

export const inventoryPdfPath = (storeId: string, id: string, query: string) =>
  `${basePath(storeId)}/${id}/articles/pdf?${query}`

export function useInventoryNomenclatures(storeId: string, id: string) {
  return useQuery({
    queryKey: [...inventoryKey(storeId), id, 'nomenclatures'],
    queryFn: () => api<InventoryNomenclature[]>(`${basePath(storeId)}/${id}/nomenclatures`),
  })
}

export function useInventoryProgress(storeId: string, id: string) {
  return useQuery({
    queryKey: [...inventoryKey(storeId), id, 'progress'],
    queryFn: () => api<InventoryProgress>(`${basePath(storeId)}/${id}/progress`),
  })
}

export function useInventoryFilterOptions(storeId: string, id: string) {
  return useQuery({
    queryKey: [...inventoryKey(storeId), id, 'filter-options'],
    queryFn: () => api<InventoryFilterOptions>(`${basePath(storeId)}/${id}/filter-options`),
  })
}

/** `previous`: ilość, którą widzi osoba; serwer odrzuca zmianę, gdy w tym czasie doszła lista. */
export function useCorrectQuantity(storeId: string, id: string) {
  return useMutation({
    mutationFn: (json: { code: string; previous: number | null; quantity: number }) =>
      api<void>(`${basePath(storeId)}/${id}/corrections`, { method: 'POST', json }),
  })
}

export function useUndoCorrection(storeId: string, id: string) {
  return useMutation({
    mutationFn: (correctionId: string) =>
      api<void>(`${basePath(storeId)}/${id}/corrections/${correctionId}`, { method: 'DELETE' }),
  })
}

/** Zatrzymuje stany na ostatnim raporcie, bez czekania na raport z wybranego dnia. */
export function useFreezeStocks(storeId: string, id: string) {
  return useMutation({
    mutationFn: () => api<StoreInventory>(`${basePath(storeId)}/${id}/freeze`, { method: 'POST' }),
  })
}

export type SaveInventory = { number: number; name: string; startedAt: string; stockDate: string }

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

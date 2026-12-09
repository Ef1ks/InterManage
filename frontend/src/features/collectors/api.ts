import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api } from '@/lib/api'
import type { CollectorLog, CollectorNightSync, StoreCollector } from '@/lib/types'

const collectorsKey = (storeId: string) => ['stores', storeId, 'collectors'] as const

/** Kolektory sklepu; `waiting` (ktoś właśnie łączy kolektor) odświeża listę częściej. */
export function useCollectors(storeId: string, { enabled = true, waiting = false } = {}) {
  return useQuery({
    queryKey: collectorsKey(storeId),
    queryFn: () => api<StoreCollector[]>(`/stores/${storeId}/collectors`),
    enabled,
    refetchInterval: waiting ? 3_000 : 30_000,
  })
}

function useCollectorMutation<T>(storeId: string, request: (value: T) => Promise<StoreCollector[]>) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: request,
    onSuccess: (data) => queryClient.setQueryData(collectorsKey(storeId), data),
    meta: { invalidates: false },
  })
}

export function useAddCollector(storeId: string) {
  return useCollectorMutation(storeId, (name: string) =>
    api<StoreCollector[]>(`/stores/${storeId}/collectors`, { method: 'POST', json: { name } }),
  )
}

export function useCollectorCode(storeId: string) {
  return useCollectorMutation(storeId, (id: string) =>
    api<StoreCollector[]>(`/stores/${storeId}/collectors/${id}/code`, { method: 'POST' }),
  )
}

export function useRemoveCollector(storeId: string) {
  return useCollectorMutation(storeId, (id: string) =>
    api<StoreCollector[]>(`/stores/${storeId}/collectors/${id}`, { method: 'DELETE' }),
  )
}

/** Dzienniki wysłane z kolektora (Menu → Wyślij dziennik), od najnowszego. */
export function useCollectorLogs(storeId: string, collectorId: string | null) {
  return useQuery({
    queryKey: [...collectorsKey(storeId), collectorId, 'logs'],
    queryFn: () => api<CollectorLog[]>(`/stores/${storeId}/collectors/${collectorId}/logs`),
    enabled: collectorId !== null,
  })
}

export const collectorLogUrl = (storeId: string, collectorId: string, logId: string) =>
  `/api/stores/${storeId}/collectors/${collectorId}/logs/${logId}`

export function useRestoreCollector(storeId: string) {
  return useCollectorMutation(storeId, (id: string) =>
    api<StoreCollector[]>(`/stores/${storeId}/collectors/${id}/restore`, { method: 'POST' }),
  )
}

const nightKey = (storeId: string) => ['stores', storeId, 'collectors-night'] as const

/** Noce z łączeniem kolektorów od 22:00 do 5:00. */
export function useCollectorNight(storeId: string) {
  return useQuery({
    queryKey: nightKey(storeId),
    queryFn: () => api<CollectorNightSync>(`/stores/${storeId}/collectors/night`),
  })
}

function useNightMutation<T>(storeId: string, request: (value: T) => Promise<CollectorNightSync>) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: request,
    onSuccess: (data) => queryClient.setQueryData(nightKey(storeId), data),
    meta: { invalidates: false },
  })
}

/** Łączenie w nocy od nocy `firstNight` (najwcześniej jutro) przez `nights` nocy. */
export function useEnableCollectorNight(storeId: string) {
  return useNightMutation(storeId, (value: { firstNight: string; nights: number }) =>
    api<CollectorNightSync>(`/stores/${storeId}/collectors/night`, { method: 'PUT', json: value }),
  )
}

export function useDisableCollectorNight(storeId: string) {
  return useNightMutation(storeId, () =>
    api<CollectorNightSync>(`/stores/${storeId}/collectors/night`, { method: 'DELETE' }),
  )
}

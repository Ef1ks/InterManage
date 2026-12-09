import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api } from '@/lib/api'
import type { PluPriorityReport, PluPriorityRunResult } from '@/lib/types'

const path = (storeId: string) => `/stores/${storeId}/plu-priorities`
const key = (storeId: string) => ['stores', storeId, 'plu-priorities'] as const

export function usePluPriorities(storeId: string) {
  return useQuery({ queryKey: key(storeId), queryFn: () => api<PluPriorityReport>(path(storeId)) })
}

/** Zakładanie PLU po aktualizacji danych na komputerze sklepu (ta sama funkcja co w Ustawieniach sklepu). */
export function useAutomaticPluPriorities(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (enabled: boolean) =>
      api<PluPriorityReport>(`${path(storeId)}/automatic`, { method: 'PUT', json: { enabled } }),
    onSuccess: (report) => {
      queryClient.setQueryData(key(storeId), report)
      void queryClient.invalidateQueries({ queryKey: ['stores', storeId, 'agents', 'features'] })
    },
    meta: { invalidates: false },
  })
}

/** Lista od nowa, np. po makrze na komputerze sklepu. */
export function useRefreshPluPriorities(storeId: string) {
  const queryClient = useQueryClient()
  return () => queryClient.invalidateQueries({ queryKey: key(storeId) })
}

/** Zlecenie zaznaczonych: makrem (treść wraca do schowka) albo jako zrobione ręcznie. */
export function useRunPluPriorities(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ macro, itm8s }: { macro: boolean; itm8s: string[] }) =>
      api<PluPriorityRunResult>(`${path(storeId)}/${macro ? 'macro' : 'runs'}`, { method: 'POST', json: { itm8s } }),
    onSuccess: (result) => queryClient.setQueryData(key(storeId), result.report),
    meta: { invalidates: false },
  })
}

export function useUndoPluPriorities(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ ids, restore = false }: { ids: string[]; restore?: boolean }) =>
      api<PluPriorityReport>(`${path(storeId)}/runs/${restore ? 'restore' : 'undo'}`, {
        method: 'POST',
        json: { ids },
      }),
    onSuccess: (report) => queryClient.setQueryData(key(storeId), report),
    meta: { invalidates: false },
  })
}

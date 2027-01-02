import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { meQueryKey } from '@/features/auth/api'
import type { LayoutContent, LayoutVersion } from '@/features/page-layout/types'
import { api } from '@/lib/api'
import type { Me } from '@/lib/types'

const path = '/settings/page-layouts'
const historyKey = ['settings', 'page-layouts'] as const

export function useLayoutHistory(enabled: boolean) {
  return useQuery({ queryKey: historyKey, queryFn: () => api<LayoutVersion[]>(path), enabled })
}

/** Zapis w jednym sklepie albo (`storeId: null`) we wszystkich. Menu zmienia się od razu, bez czekania na odświeżenie. */
export function useSaveLayout() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (request: { storeId: string | null; content: LayoutContent }) =>
      api<LayoutVersion[]>(path, { method: 'POST', json: request }),
    onSuccess: (history) => {
      queryClient.setQueryData(historyKey, history)
      const [saved] = history
      queryClient.setQueryData<Me | null>(meQueryKey, (me) => {
        if (!me) return me
        const stores = { ...me.pageLayouts?.stores }
        for (const storeId of saved.activeStores) stores[storeId] = saved.id
        return {
          ...me,
          pageLayouts: { stores, layouts: { ...me.pageLayouts?.layouts, [saved.id]: saved.content } },
        }
      })
    },
  })
}

/** Sklepy, w których ta wersja dalej obowiązuje, wracają do poprzedniej. */
export function useUndoLayout() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (id: string) => api<LayoutVersion[]>(`${path}/${id}/undo`, { method: 'POST' }),
    onSuccess: async (history) => {
      queryClient.setQueryData(historyKey, history)
      await queryClient.invalidateQueries({ queryKey: meQueryKey })
    },
  })
}

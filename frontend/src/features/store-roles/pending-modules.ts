import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { useCurrentUser } from '@/features/auth/api'
import { api } from '@/lib/api'
import type { PermissionCategoryInfo, PermissionLevel, PermissionModule } from '@/lib/types'

/** Nowe moduły bez uprawnień i rangi (po stałym kluczu), którym można je dać we wszystkich sklepach. */
export type PendingModules = {
  pending: PermissionCategoryInfo[]
  ranks: { key: string; name: string; storeCount: number }[]
}

const pendingModulesKey = ['settings', 'permission-modules'] as const

/** Tylko właściciel: pozostali nie dostają zapytania. */
export function usePendingModules() {
  const { owner } = useCurrentUser()
  return useQuery({
    queryKey: pendingModulesKey,
    queryFn: () => api<PendingModules>('/settings/permission-modules'),
    enabled: owner,
    staleTime: Infinity,
  })
}

/** Decyzja dla wszystkich sklepów: poziomy rang, a bez żadnego zostaje tylko dla Aderona. */
export function useReviewModule() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ module, levels }: { module: PermissionModule; levels: Record<string, PermissionLevel> }) =>
      api<PendingModules>(`/settings/permission-modules/${module}/review`, { method: 'POST', json: { levels } }),
    onSuccess: (modules) => queryClient.setQueryData(pendingModulesKey, modules),
  })
}

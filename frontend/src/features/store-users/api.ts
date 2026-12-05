import { useQuery } from '@tanstack/react-query'

import { api } from '@/lib/api'
import type { StoreUser } from '@/lib/types'

/** Konta z dostępem do sklepu (uprawnienie „Zakładanie kont”). */
export function useStoreUsers(storeId: string | undefined) {
  return useQuery({
    queryKey: ['store-users', storeId],
    queryFn: () => api<StoreUser[]>(`/stores/${storeId}/users`),
    enabled: !!storeId,
  })
}

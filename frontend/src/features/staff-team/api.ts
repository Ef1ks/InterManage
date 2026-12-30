import { useQuery } from '@tanstack/react-query'

import { api } from '@/lib/api'
import type { TeamNow } from '@/lib/types'

export const TEAM_PATH = '/w-pracy'

/** Adres „Aktualnie w pracy” z działem, do którego strona ma się przewinąć. */
export const teamPath = (departmentId?: string) => (departmentId ? `${TEAM_PATH}?dzial=${departmentId}` : TEAM_PATH)

export const teamKey = (storeId: string) => ['staff', storeId, 'team-now'] as const

/** Zespół teraz: jedno zapytanie dla pulpitu i strony, co minutę, bo odbicia przychodzą z czytnika. */
export function useTeamNow(storeId: string, enabled = true) {
  return useQuery({
    queryKey: teamKey(storeId),
    queryFn: () => api<TeamNow>(`/stores/${storeId}/staff/team-now`),
    enabled,
    refetchInterval: 60_000,
  })
}

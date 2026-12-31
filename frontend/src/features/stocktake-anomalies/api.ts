import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { useCurrentUser } from '@/features/auth/api'
import { api } from '@/lib/api'
import type { AnomalyDetails, AnomalyOverview } from '@/lib/types'

/*
 * Anomalie inwentaryzacji: `sourceId` to wgrany wydruk (Weryfikacja inwentury) albo inwentaryzacja z Mercalys. Raport
 * powstaje w tle na serwerze i zostaje zapisany dla wszystkich, więc stronę można w tym czasie zamknąć.
 */

const path = (storeId: string, sourceId: string) => `/stores/${storeId}/stocktake-anomalies/${sourceId}`
const key = (storeId: string, sourceId: string) => ['stores', storeId, 'stocktake-anomalies', sourceId] as const

export const anomalyPdfPath = (storeId: string, sourceId: string, reportId: string) =>
  `${path(storeId, sourceId)}/reports/${reportId}/pdf`

export function useAnomalies(storeId: string, sourceId: string) {
  return useQuery({
    queryKey: [...key(storeId, sourceId), 'overview'],
    queryFn: () => api<AnomalyOverview>(path(storeId, sourceId)),
    refetchInterval: (query) =>
      query.state.data?.scopes.some((scope) => scope.report?.status === 'RUNNING') ? 5_000 : false,
  })
}

/** Raport działu; dopóki się liczy, pyta o niego co 2 s, a gotowy odświeża też listę działów. */
export function useAnomalyReport(storeId: string, sourceId: string, reportId: string) {
  const queryClient = useQueryClient()
  return useQuery({
    queryKey: [...key(storeId, sourceId), 'reports', reportId],
    queryFn: async () => {
      const report = await api<AnomalyDetails>(`${path(storeId, sourceId)}/reports/${reportId}`)
      const overviewKey = [...key(storeId, sourceId), 'overview']
      const listed = queryClient
        .getQueryData<AnomalyOverview>(overviewKey)
        ?.scopes.find((scope) => scope.report?.id === reportId)?.report
      if (listed && listed.status !== report.status) void queryClient.invalidateQueries({ queryKey: overviewKey })
      return report
    },
    refetchInterval: (query) => (query.state.data?.status === 'RUNNING' ? 2_000 : false),
  })
}

export function useSetPreviousDate(storeId: string, sourceId: string) {
  return useMutation({
    mutationFn: (previousDate: string) =>
      api<void>(`${path(storeId, sourceId)}/previous-date`, { method: 'PUT', json: { previousDate } }),
  })
}

export function useStartAnomalies(storeId: string, sourceId: string) {
  return useMutation({
    mutationFn: (regions: string) =>
      api<void>(`${path(storeId, sourceId)}/reports`, { method: 'POST', json: { regions } }),
  })
}

/** „Sprawdzone” przy pozycji: od razu na ekranie, a przy błędzie wraca poprzedni stan. */
export function useCheckAnomaly(storeId: string, sourceId: string, reportId: string) {
  const queryClient = useQueryClient()
  const me = useCurrentUser()
  const reportKey = [...key(storeId, sourceId), 'reports', reportId]
  return useMutation({
    meta: { invalidates: false },
    mutationFn: (json: { key: string; checked: boolean }) =>
      api<void>(`${path(storeId, sourceId)}/checks`, { method: 'POST', json }),
    onMutate: async (change) => {
      await queryClient.cancelQueries({ queryKey: reportKey })
      const previous = queryClient.getQueryData<AnomalyDetails>(reportKey)
      queryClient.setQueryData<AnomalyDetails>(reportKey, (report) => {
        if (!report) return report
        const others = report.checks.filter((check) => check.key !== change.key)
        return {
          ...report,
          checks: change.checked
            ? [...others, { key: change.key, checkedBy: me.displayName, checkedAt: new Date().toISOString() }]
            : others,
        }
      })
      return { previous }
    },
    onError: (_error, _change, context) => queryClient.setQueryData(reportKey, context?.previous),
    onSettled: () => void queryClient.invalidateQueries({ queryKey: reportKey }),
  })
}

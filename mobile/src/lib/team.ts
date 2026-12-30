import { useEffect } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'

import { api } from './api'
import { onLiveMessage } from './live'
import type { TeamNow, TeamPerson } from './types'

/** Zespół teraz: po odbiciu karty odświeża go wiadomość na żywo, a zmiany w grafiku pytanie co minutę. */
export function useTeamNow(storeId: string) {
  const queryClient = useQueryClient()
  useEffect(
    () =>
      onLiveMessage((message) => {
        if (message.topic === 'staff-time') {
          void queryClient.invalidateQueries({ queryKey: ['stores', storeId, 'team-now'] })
        }
      }),
    [queryClient, storeId],
  )
  return useQuery({
    queryKey: ['stores', storeId, 'team-now'],
    queryFn: () => api<TeamNow>(`/stores/${storeId}/staff/team-now`),
    refetchInterval: 60_000,
  })
}

const hm = (time: string) => time.slice(0, 5).replace(/^0/, '')

/** „od 6:02, zmiana do 14:00”; godziny przychodzą tylko osobom z dostępem do Czasu pracy. */
export function hoursOf(person: TeamPerson): string | null {
  const parts: string[] = []
  if (person.since) parts.push(`od ${hm(person.since.slice(11))}`)
  if (person.end) {
    parts.push(
      person.since || !person.start ? `zmiana do ${hm(person.end)}` : `zmiana ${hm(person.start)}–${hm(person.end)}`,
    )
  }
  return parts.length > 0 ? parts.join(', ') : null
}

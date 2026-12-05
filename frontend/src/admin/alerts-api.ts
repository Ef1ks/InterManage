import { useInfiniteQuery, useMutation, useQuery } from '@tanstack/react-query'

import type { AdminLogPage } from '@/admin/monitor-api'
import { api } from '@/lib/api'

export type AlertSeverity = 'HIGH' | 'MEDIUM' | 'LOW'

export type AdminAlert = {
  id: string
  rule: string
  ruleLabel: string
  severity: AlertSeverity
  subject: string
  title: string
  detail: string | null
  link: string | null
  firstSeenAt: string
  lastSeenAt: string
  occurrences: number
  notifiedAt: string | null
  resolvedAt: string | null
  resolvedByName: string | null
}

export type AlertSummary = { open: number; openHigh: number; lastCheckAt: string | null; enabled: boolean }
export type AlertRule = { rule: string; label: string; description: string; severity: AlertSeverity }

/** Licznik do menu: odświeżany co 30 s na każdej stronie panelu. */
export function useAlertSummary(enabled = true) {
  return useQuery({
    enabled,
    queryKey: ['admin', 'alerts', 'summary'],
    queryFn: () => api<AlertSummary>('/admin/alerts/summary'),
    refetchInterval: 30_000,
  })
}

export function useOpenAlerts() {
  return useQuery({
    queryKey: ['admin', 'alerts', 'open'],
    queryFn: () => api<AdminAlert[]>('/admin/alerts/open'),
    refetchInterval: 30_000,
  })
}

export function useResolvedAlerts(enabled: boolean) {
  return useInfiniteQuery({
    queryKey: ['admin', 'alerts', 'resolved'],
    queryFn: ({ pageParam }) => {
      const params = pageParam ? `?beforeAt=${encodeURIComponent(pageParam.at)}&beforeId=${pageParam.id}` : ''
      return api<AdminLogPage<AdminAlert>>(`/admin/alerts/resolved${params}`)
    },
    initialPageParam: null as { at: string; id: string } | null,
    getNextPageParam: (last) => {
      const item = last.items.at(-1)
      return last.hasMore && item ? { at: item.lastSeenAt, id: item.id } : null
    },
    enabled,
  })
}

export function useAlertRules() {
  return useQuery({
    queryKey: ['admin', 'alerts', 'rules'],
    queryFn: () => api<AlertRule[]>('/admin/alerts/rules'),
    staleTime: Infinity,
  })
}

export function useResolveAlert() {
  return useMutation({
    mutationFn: (id: string) => api<AdminAlert>(`/admin/alerts/${id}/resolve`, { method: 'POST' }),
  })
}

export function useReopenAlert() {
  return useMutation({
    mutationFn: (id: string) => api<AdminAlert>(`/admin/alerts/${id}/reopen`, { method: 'POST' }),
  })
}

export function useResolveAllAlerts() {
  return useMutation({
    mutationFn: () => api<{ resolved: number }>('/admin/alerts/resolve-all', { method: 'POST' }),
  })
}

export function useCheckAlerts() {
  return useMutation({
    mutationFn: () => api<AlertSummary>('/admin/alerts/check', { method: 'POST' }),
  })
}

import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import type { DateRange } from '@/features/sales/periods'
import { api } from '@/lib/api'
import type {
  AgentMacroJob,
  HourlySales,
  MarketReportKind,
  MarketStatus,
  TillPriceChanges,
  TodayPanel,
  TodaySales,
  TodaySalesArticle,
} from '@/lib/types'

const statusKey = (storeId: string) => ['stores', storeId, 'market'] as const
const reportKey = (storeId: string) => ['stores', storeId, 'reports', 'market'] as const

export const MARKET_REPORT_TITLES: Record<MarketReportKind, string> = {
  HOURLY_SALES: 'Sprzedaż godzinowa',
  PRICE_CHANGES: 'Zmiany cen na kasie',
}

/** Logowanie do Marketu (bez hasła) i stan pobranych dni; po każdym raporcie odświeża je zdarzenie na żywo. */
export function useMarketStatus(storeId: string) {
  return useQuery({
    queryKey: statusKey(storeId),
    queryFn: () => api<MarketStatus>(`/stores/${storeId}/market`),
  })
}

function useStatusMutation<T>(storeId: string, mutationFn: (request: T) => Promise<MarketStatus>) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn,
    onSuccess: (data) => queryClient.setQueryData(statusKey(storeId), data),
    meta: { invalidates: false },
  })
}

export const useSaveMarketAccount = (storeId: string) =>
  useStatusMutation(storeId, (request: { login: string; password: string }) =>
    api<MarketStatus>(`/stores/${storeId}/market/account`, { method: 'PUT', json: request }),
  )

export const useRequestMarketDays = (storeId: string) =>
  useStatusMutation(storeId, (request: { reports: MarketReportKind[]; from: string; to: string; again: boolean }) =>
    api<MarketStatus>(`/stores/${storeId}/market/days`, { method: 'POST', json: request }),
  )

/** „Pobierz teraz”: dzisiejsza sprzedaż godzinowa. */
export const useRunMarket = (storeId: string) =>
  useMutation({ mutationFn: () => api<AgentMacroJob>(`/stores/${storeId}/market/run`, { method: 'POST' }) })

export function useHourlySales(storeId: string, day: string) {
  return useQuery({
    queryKey: [...reportKey(storeId), 'hourly', day],
    queryFn: () => api<HourlySales>(`/stores/${storeId}/reports/hourly-sales?day=${day}`),
    placeholderData: keepPreviousData,
  })
}

export function useTillPriceChanges(storeId: string, { from, to }: DateRange, enabled: boolean) {
  return useQuery({
    queryKey: [...reportKey(storeId), 'price-changes', from, to],
    queryFn: () => api<TillPriceChanges>(`/stores/${storeId}/reports/till-price-changes?from=${from}&to=${to}`),
    placeholderData: keepPreviousData,
    enabled,
  })
}

/** Panel „Dzisiaj” na pulpicie; odświeża go zdarzenie na żywo po każdym pobraniu. */
export function useTodayPanel(storeId: string) {
  return useQuery({
    queryKey: [...reportKey(storeId), 'today'],
    queryFn: () => api<TodayPanel>(`/stores/${storeId}/reports/today`),
  })
}

export function useTodaySales(storeId: string) {
  return useQuery({
    queryKey: [...reportKey(storeId), 'today-sales'],
    queryFn: () => api<TodaySales>(`/stores/${storeId}/reports/today-sales`),
  })
}

/** Artykuły podrodziny (pusty kod = bez nomenklatury), dopiero po jej rozwinięciu. */
export function useTodaySalesArticles(storeId: string, code: string) {
  return useQuery({
    queryKey: [...reportKey(storeId), 'today-sales', 'articles', code],
    queryFn: () =>
      api<TodaySalesArticle[]>(`/stores/${storeId}/reports/today-sales/articles?${new URLSearchParams({ code })}`),
  })
}

/** „Pobierz teraz”: dzisiejsza sprzedaż z Mercalys. */
export const useRunTodaySales = (storeId: string) =>
  useMutation({
    mutationFn: () => api<AgentMacroJob>(`/stores/${storeId}/reports/today-sales/run`, { method: 'POST' }),
  })

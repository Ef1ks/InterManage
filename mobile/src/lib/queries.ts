import { useEffect } from 'react'
import {
  keepPreviousData,
  queryOptions,
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
  type InfiniteData,
  type QueryClient,
} from '@tanstack/react-query'

import { api, ApiError } from './api'
import { addDays, withoutLeadingZeros } from './format'
import { onLiveMessage } from './live'
import type {
  ArticleDelivery,
  ArticleProtocol,
  DashboardSettings,
  MySchedule,
  ProductListItem,
  ProductListPage,
  ProductPriceHistory,
  SalesArticle,
  SalesHistory,
  SalesReportsOverview,
  TodayPanel,
} from './types'

const reports = (storeId: string) => `/stores/${storeId}/reports`

export type LookupResult =
  | { kind: 'found'; itm8: string }
  | { kind: 'several'; items: ProductListItem[]; page: ProductListPage }
  | { kind: 'none' }

const productPage = (storeId: string, query: string, page = 0) =>
  api<ProductListPage>(`/stores/${storeId}/products?${new URLSearchParams({ query, page: String(page) })}`)

/**
 * Kod z aparatu albo wpisany: jak pole EAN w Magazynie. Główny EAN ma pierwszeństwo (krótki kod bywa początkiem
 * dłuższych), jeden wynik otwiera się od razu, kilka daje listę do wyboru.
 */
export async function lookupArticle(storeId: string, code: string): Promise<LookupResult> {
  const wanted = code.trim()
  const page = await productPage(storeId, wanted)
  // Jak `pickScanned` w Magazynie: artykuł spoza najnowszego raportu kartoteki ma ten EAN tylko z dawnego raportu,
  // więc wygrywa jedyny artykuł z ostatniego raportu (kod jako multikod, np. po połączeniu ITM8 w systemie sklepu).
  const exactItems = page.items.filter((item) => withoutLeadingZeros(item.ean) === withoutLeadingZeros(wanted))
  const others = page.items.filter((item) => item.inLastReport)
  const exact =
    exactItems.find((item) => item.inLastReport) ??
    (exactItems.length > 0 && others.length === 1 && page.total === page.items.length ? others[0] : exactItems[0])
  if (exact) return { kind: 'found', itm8: exact.itm8 }
  if (page.total === 1 && page.items[0]) return { kind: 'found', itm8: page.items[0].itm8 }
  if (page.items.length > 0) return { kind: 'several', items: page.items, page }
  return { kind: 'none' }
}

const productSearchKey = (storeId: string, query: string) => ['stores', storeId, 'product-list', query]

/** Artykuły pasujące do hasła, kolejne strony przy przewijaniu; przy zmianie hasła poprzednia lista zostaje do nowej. */
export function useProductSearch(storeId: string, query: string) {
  return useInfiniteQuery({
    queryKey: productSearchKey(storeId, query),
    queryFn: ({ pageParam }) => productPage(storeId, query, pageParam),
    initialPageParam: 0,
    getNextPageParam: (last, _pages, lastPage) => (last.hasMore ? lastPage + 1 : undefined),
    enabled: query !== '',
    placeholderData: keepPreviousData,
  })
}

/** Strona znaleziona już na ekranie głównym: lista otwiera się od razu, bez drugiego takiego samego zapytania. */
export function rememberProductSearch(client: QueryClient, storeId: string, query: string, page: ProductListPage) {
  client.setQueryData<InfiniteData<ProductListPage, number>>(productSearchKey(storeId, query), {
    pages: [page],
    pageParams: [0],
  })
}

export function useReportsOverview(storeId: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'reports'],
    queryFn: () => api<SalesReportsOverview>(reports(storeId)),
  })
}

/** Karta „Dzisiaj”: sprzedaż w trakcie dnia; po każdym pobraniu w sklepie odświeża ją wiadomość na żywo. */
export function useTodayPanel(storeId: string) {
  const queryClient = useQueryClient()
  useEffect(
    () =>
      onLiveMessage((message) => {
        if (message.topic === 'market-reports' || message.topic === 'today-sales') {
          void queryClient.invalidateQueries({ queryKey: ['stores', storeId, 'today'] })
        }
      }),
    [queryClient, storeId],
  )
  return useQuery({
    queryKey: ['stores', storeId, 'today'],
    queryFn: () => api<TodayPanel>(`${reports(storeId)}/today`),
  })
}

/** Artykuł z kartoteki; `null`, gdy go w niej nie ma. */
export function useArticle(storeId: string, itm8: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'article', itm8],
    queryFn: async () => {
      try {
        return await api<SalesArticle>(`${reports(storeId)}/articles/${itm8}`)
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return null
        throw error
      }
    },
  })
}

export function useSalesHistory(storeId: string, itm8: string, range: { from: string; to: string } | null) {
  return useQuery({
    queryKey: ['stores', storeId, 'article', itm8, 'history', range],
    queryFn: () => api<SalesHistory>(`${reports(storeId)}/sales-history?${new URLSearchParams({ ...range!, itm8 })}`),
    enabled: range != null,
  })
}

export function useDeliveries(storeId: string, itm8: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'article', itm8, 'deliveries'],
    queryFn: () => api<ArticleDelivery[]>(`${reports(storeId)}/articles/${itm8}/deliveries`),
  })
}

export function useProtocols(storeId: string, itm8: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'article', itm8, 'protocols'],
    queryFn: () => api<ArticleProtocol[]>(`${reports(storeId)}/articles/${itm8}/protocols`),
  })
}

const DASHBOARD_SETTINGS_KEY = ['dashboard-settings'] as const

/** Ustawienia pulpitu konta (co pokazuje wykres wyników sklepu), wspólne z aplikacją w przeglądarce. */
export function useDashboardSettings(enabled = true) {
  return useQuery({
    queryKey: DASHBOARD_SETTINGS_KEY,
    queryFn: () => api<DashboardSettings>('/auth/dashboard-settings'),
    staleTime: Infinity,
    enabled,
  })
}

export function useSaveDashboardSettings() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (settings: DashboardSettings) =>
      api<DashboardSettings>('/auth/dashboard-settings', { method: 'PUT', json: settings }),
    // Wykres przełącza się od razu, a przy błędzie wraca do zapisanego.
    onMutate: (settings) => {
      const previous = queryClient.getQueryData<DashboardSettings>(DASHBOARD_SETTINGS_KEY)
      queryClient.setQueryData(DASHBOARD_SETTINGS_KEY, settings)
      return { previous }
    },
    onError: (_error, _settings, context) => queryClient.setQueryData(DASHBOARD_SETTINGS_KEY, context?.previous),
    onSuccess: (saved) => queryClient.setQueryData(DASHBOARD_SETTINGS_KEY, saved),
  })
}

/** Sprzedaż całego sklepu dzień po dniu (bez artykułu i nomenklatury). */
export function useStoreHistory(storeId: string, range: { from: string; to: string } | null) {
  return useQuery({
    queryKey: ['stores', storeId, 'store-history', range],
    queryFn: () => api<SalesHistory>(`${reports(storeId)}/sales-history?${new URLSearchParams(range!)}`),
    enabled: range != null,
    staleTime: 10 * 60 * 1000,
  })
}

const myScheduleQuery = (range: { from: string; to: string }) =>
  queryOptions({
    queryKey: ['my-schedule', range],
    queryFn: () => api<MySchedule>(`/me/schedule?${new URLSearchParams(range)}`),
  })

/** Własny grafik zalogowanego pracownika (ostatnie publikacje). */
export const useMySchedule = (range: { from: string; to: string }) => useQuery(myScheduleQuery(range))

/** Tydzień grafiku; sąsiednie pobierają się z wyprzedzeniem, żeby strzałka pokazała je od razu. */
export function useMyScheduleWeek(monday: string) {
  const client = useQueryClient()
  const query = useMySchedule({ from: monday, to: addDays(monday, 6) })
  const loaded = query.isSuccess
  useEffect(() => {
    if (!loaded) return
    for (const start of [addDays(monday, 7), addDays(monday, -7)]) {
      void client.prefetchQuery({ ...myScheduleQuery({ from: start, to: addDays(start, 6) }), staleTime: 60_000 })
    }
  }, [client, monday, loaded])
  return query
}

export function usePrices(storeId: string, itm8: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'article', itm8, 'prices'],
    queryFn: () => api<ProductPriceHistory>(`/stores/${storeId}/products/${itm8}/prices`),
  })
}

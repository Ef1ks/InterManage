import { keepPreviousData, useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { sendInChunks, uploadReport } from '@/features/imports/report-upload'
import type { DateRange, Periods } from '@/features/sales/periods'
import { api, ApiError, downloadFile, downloadPostedFile, printFile, printPostedFile } from '@/lib/api'
import type {
  LoyaltyStatus,
  ArticleCodes,
  ArticleDelivery,
  InStockRotation,
  ArticleMea,
  ArticleProtocol,
  ArticleRowsPage,
  DeliveryReviewLine,
  ReportExclusions,
  CadencierImport,
  CadencierOverview,
  CounterMetric,
  CounterReport,
  CounterStoreOption,
  DeliCostsOverview,
  GratisReport,
  GratisStoresReport,
  IncidentImport,
  IncidentOverview,
  NomenclatureOption,
  DailySalesGrouping,
  DailySalesLayout,
  DailySalesLevel,
  DailySalesMeasure,
  DailySalesReport,
  PeriodSalesArticle,
  PeriodSalesBreakdown,
  PeriodSalesDepth,
  PeriodSalesReport,
  PeriodSalesSlice,
  PeriodSalesWeekStart,
  PeriodSummary,
  PeriodSummaryLevel,
  DeliveryLineHints,
  LowMarginReport,
  ArticleMarginReport,
  ShelfPriceReport,
  OverpaymentReport,
  PriceCheckCategory,
  PriceCheckReport,
  PriceCheckReview,
  PriceCheckSettings,
  PriceCheckStatus,
  PromotionReport,
  ProtocolKind,
  ProtocolReport,
  SupplierTurnoverReport,
  TurnoverCategory,
  TurnoverAnswer,
  TurnoverFileResult,
  TurnoverRule,
  TurnoverRuleImport,
  TurnoverSupplier,
  ProtocolReportGrouping,
  ProtocolReportsOverview,
  ProfitTarget,
  ProfitTargetProgress,
  RegionBudget,
  SalesArticle,
  SalesComparison,
  SalesHistory,
  SalesPromotionShare,
  SalesReportsOverview,
  TopSalesLevel,
  TopSalesMetric,
  TopSalesPartner,
  TopSalesReport,
  SlowMovingExcludedItem,
  ArticleExclusionReason,
  ArticleExclusionReport,
  ReportExcludedArticle,
  LossControlGroup,
  LossControlSettlements,
  SlowMovingReport,
  ArticleListReport,
  StockGapReport,
  BasketArticleDetails,
  MissingAssortmentCategory,
  MissingAssortmentReport,
  NegativeStockDelivery,
  NegativeStockReport,
  PlacedOrderImport,
  ZeroStockOrderFilter,
  ZeroStockReport,
} from '@/lib/types'

/** Raporty liczą się z zapisanej sprzedaży sklepu, więc sklep jest częścią klucza. */
export const reportsKey = (storeId: string) => ['stores', storeId, 'reports'] as const
/**
 * Raporty liczą się z importów sprzedaży i dokumentów; import (jak każda mutacja) unieważnia wszystkie zapytania, więc
 * wynik może zostać świeży dłużej: powrót do raportu albo poprzedniego okresu nie liczy go od nowa w bazie.
 */
const REPORT_STALE_TIME = 10 * 60_000

const reportsPath = (storeId: string) => `/stores/${storeId}/reports`

/** Za jakie dni jest sprzedaż i z kiedy jest najnowszy raport. */
export function useSalesReportsOverview(storeId: string, enabled = true) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'overview'],
    queryFn: () => api<SalesReportsOverview>(reportsPath(storeId)),
    enabled,
  })
}

/**
 * Porównanie sprzedaży albo koszty garmażu: ten sam widok, ale koszty garmażu liczą tylko rejon 36, a w miejsce
 * zakupu FIFO mają wartość protokołów reprezentacji (koszt i marża tylko przy całym garmażu).
 */
export type ReportKind = 'sales' | 'deli'

/** Skąd są koszty garmażu: najnowszy raport dokumentów (protokoły reprezentacji) i do kiedy sięgają. */
export function useDeliCostsOverview(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'deli-costs'],
    queryFn: () => api<DeliCostsOverview>(`${reportsPath(storeId)}/deli-costs`),
    enabled,
  })
}

/** Cała nomenklatura sklepu (ok. 2,5 tys. pozycji) do filtra raportów. */
export function useSalesNomenclatures(storeId: string, enabled = true) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'nomenclatures'],
    queryFn: () => api<NomenclatureOption[]>(`${reportsPath(storeId)}/nomenclatures`),
    staleTime: 5 * 60_000,
    enabled,
  })
}

/**
 * Jeden poziom porównania sprzedaży: bez {@code parent} rejony, z kodem rejonu jego rodziny, z kodem rodziny
 * podrodziny, a z kodem podrodziny artykuły. {@code unassigned} to artykuły bez nomenklatury. {@code filter} to
 * wybrane pozycje nomenklatury (pusty = cały sklep). {@code compareStore} dokłada aktualną sprzedaż drugiego sklepu.
 */
export const salesComparisonKey = (
  storeId: string,
  kind: ReportKind,
  periods: Periods,
  filter: string[],
  parent: string,
  unassigned = false,
  compareStore: string | null = null,
  change: ComparisonChange = 'ALL',
  scope: SalesScope = 'ALL',
) =>
  [
    ...reportsKey(storeId),
    `${kind}-comparison`,
    periods,
    filter,
    parent,
    unassigned,
    compareStore,
    change,
    scope,
  ] as const

/** Filtr porównania po artykułach: same spadki albo wzrosty, a grupy sumują tylko takie artykuły. */
export type ComparisonChange = 'ALL' | 'DECLINE' | 'GROWTH'

/** Jaka część sprzedaży w wierszach: całość, tylko dni promocji albo całość bez nich (jak kafelki „W promocji”). */
export type SalesScope = 'ALL' | 'PROMOTION' | 'REGULAR'

export function useSalesComparison(
  storeId: string,
  kind: ReportKind,
  periods: Periods,
  filter: string[],
  parent: string,
  unassigned = false,
  compareStore: string | null = null,
  change: ComparisonChange = 'ALL',
  scope: SalesScope = 'ALL',
) {
  return useQuery({
    queryKey: salesComparisonKey(storeId, kind, periods, filter, parent, unassigned, compareStore, change, scope),
    staleTime: REPORT_STALE_TIME,
    queryFn: () => {
      const params = new URLSearchParams({
        previousFrom: periods.previous.from,
        previousTo: periods.previous.to,
        currentFrom: periods.current.from,
        currentTo: periods.current.to,
        parent,
      })
      if (unassigned) params.set('unassigned', 'true')
      if (compareStore) params.set('compareStore', compareStore)
      if (change !== 'ALL') params.set('change', change)
      if (scope !== 'ALL') params.set('scope', scope)
      filter.forEach((code) => params.append('nomenclatures', code))
      return api<SalesComparison>(`${reportsPath(storeId)}/${kind}-comparison?${params}`)
    },
    // Po zmianie okresu tabela nie znika, tylko podmienia liczby po wczytaniu.
    placeholderData: keepPreviousData,
  })
}

/**
 * Sprzedaż brutto z dni promocji w obu okresach porównania (lista promocji, gazetki, MEA, cena poniżej zwykłej), z tym
 * samym filtrem nomenklatury. Osobne zapytanie (do kilku sekund rok do roku), więc kafelek nie wstrzymuje tabeli.
 */
export function useSalesPromotionShare(storeId: string, periods: Periods, filter: string[], enabled = true) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'sales-comparison-promotions', periods, filter] as const,
    staleTime: REPORT_STALE_TIME,
    enabled,
    queryFn: () => {
      const params = new URLSearchParams({
        previousFrom: periods.previous.from,
        previousTo: periods.previous.to,
        currentFrom: periods.current.from,
        currentTo: periods.current.to,
      })
      filter.forEach((code) => params.append('nomenclatures', code))
      return api<SalesPromotionShare>(`${reportsPath(storeId)}/sales-comparison/promotions?${params}`)
    },
    placeholderData: keepPreviousData,
  })
}

/** Wydruk porównania: poziom rozwinięcia całości i pozycje rozwinięte ponad niego ({@code brak} = bez nomenklatury). */
export type ComparisonPrintRequest = {
  previousFrom: string
  previousTo: string
  currentFrom: string
  currentTo: string
  previousLabel: string
  nomenclatures: string[]
  depth: 'REGION' | 'FAMILY' | 'SUBFAMILY' | 'ARTICLE'
  expanded: string[]
  scope: SalesScope
  change: ComparisonChange
  gross: boolean
}

/** PDF porównania sprzedaży (POST, bo lista rozwiniętych pozycji bywa długa): wydruk albo pobranie. */
export const printComparison = (storeId: string, request: ComparisonPrintRequest, mode: 'print' | 'download') =>
  mode === 'print'
    ? printPostedFile(`${reportsPath(storeId)}/sales-comparison/pdf`, request)
    : downloadPostedFile(`${reportsPath(storeId)}/sales-comparison/pdf`, request, 'porownanie-sprzedazy.pdf')

/** Czego wykres: artykułu albo pozycji nomenklatury ({@code code} pusty = cały sklep, {@code unassigned} = bez nomenklatury). */
export type SalesChartTarget =
  | {
      kind: 'article'
      itm8: string
      name: string | null
      ean: string | null
      brand: string | null
    }
  | {
      kind: 'group'
      code: string
      unassigned: boolean
      name: string
      levelLabel: string
    }

/** Sprzedaż dzień po dniu do wykresu; grupa z tym samym filtrem nomenklatury co tabela, żeby się zgadzały. */
export function useSalesHistory(
  storeId: string,
  kind: ReportKind,
  target: SalesChartTarget,
  range: DateRange,
  filter: string[],
  enabled = true,
) {
  return useQuery({
    enabled,
    queryKey: [
      ...reportsKey(storeId),
      `${kind}-history`,
      target.kind === 'article' ? target.itm8 : target,
      range,
      filter,
    ],
    staleTime: REPORT_STALE_TIME,
    queryFn: () => {
      const params = new URLSearchParams({ from: range.from, to: range.to })
      if (target.kind === 'article') {
        params.set('itm8', target.itm8)
      } else {
        params.set('parent', target.code)
        if (target.unassigned) params.set('unassigned', 'true')
        filter.forEach((code) => params.append('nomenclatures', code))
      }
      return api<SalesHistory>(`${reportsPath(storeId)}/${kind}-history?${params}`)
    },
    placeholderData: keepPreviousData,
  })
}

/** Ostatnie dostawy artykułu (przyjęcia PZ), od najnowszej. */
export function useArticleDeliveries(storeId: string, itm8: string | null) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'article', itm8, 'deliveries'],
    queryFn: () => api<ArticleDelivery[]>(`${reportsPath(storeId)}/articles/${itm8}/deliveries`),
    enabled: itm8 != null,
  })
}

/** Ile wierszy karty artykułu (dostawy, protokoły) przychodzi na raz; kolejne doczytuje przewijanie. */
export const ARTICLE_PAGE_SIZE = 15

/** Sortowanie i wyszukiwanie listy w karcie artykułu (po stronie serwera). */
export type ArticleListParams = { query: string; sort: string; direction: 'asc' | 'desc' }

function useArticleRows<T>(storeId: string, itm8: string | null, list: string, params: ArticleListParams) {
  return useInfiniteQuery({
    queryKey: [...reportsKey(storeId), 'article', itm8, list, 'page', params],
    queryFn: ({ pageParam }) => {
      const search = new URLSearchParams({
        offset: String(pageParam),
        limit: String(ARTICLE_PAGE_SIZE),
        sort: params.sort,
        direction: params.direction,
      })
      if (params.query.trim()) search.set('query', params.query.trim())
      return api<ArticleRowsPage<T>>(`${reportsPath(storeId)}/articles/${itm8}/${list}/page?${search}`)
    },
    initialPageParam: 0,
    getNextPageParam: (_last, pages) => {
      const loaded = pages.reduce((sum, page) => sum + page.items.length, 0)
      return loaded < (pages.at(-1)?.total ?? 0) ? loaded : undefined
    },
    enabled: itm8 != null,
    // Przy zmianie sortowania albo wyszukiwania tabela nie znika, tylko podmienia się po wczytaniu.
    placeholderData: keepPreviousData,
  })
}

/** Dostawy artykułu w karcie, po {@link ARTICLE_PAGE_SIZE}, z sortowaniem i wyszukiwaniem na serwerze. */
export function useArticleDeliveryRows(storeId: string, itm8: string | null, params: ArticleListParams) {
  return useArticleRows<ArticleDelivery>(storeId, itm8, 'deliveries', params)
}

/** Protokoły artykułu w karcie, jak dostawy. */
export function useArticleProtocolRows(storeId: string, itm8: string | null, params: ArticleListParams) {
  return useArticleRows<ArticleProtocol>(storeId, itm8, 'protocols', params)
}

/** Gazetki MEA artykułu, które trwają albo dopiero będą: rozrzuty i zamówione kartony. */
export function useArticleMea(storeId: string, itm8: string | null) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'article', itm8, 'mea'],
    queryFn: () => api<ArticleMea[]>(`${reportsPath(storeId)}/articles/${itm8}/mea`),
    enabled: itm8 != null,
  })
}

/** Poprzednie gazetki MEA artykułu z zamówieniem (z aplikacji albo z eMEA): kartony na rozrzuty, od najnowszej. */
export function useArticleMeaHistory(storeId: string, itm8: string | null) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'article', itm8, 'mea', 'history'],
    queryFn: () => api<ArticleMea[]>(`${reportsPath(storeId)}/articles/${itm8}/mea/history`),
    enabled: itm8 != null,
  })
}

/** Ostatnie protokoły artykułu inne niż przyjęcia i korekty, od najnowszego. */
export function useArticleProtocols(storeId: string, itm8: string | null) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'article', itm8, 'protocols'],
    queryFn: () => api<ArticleProtocol[]>(`${reportsPath(storeId)}/articles/${itm8}/protocols`),
    enabled: itm8 != null,
  })
}

/** Kody artykułu: EAN-y z kartoteki, multikodów i par z raportów oraz inne artykuły z tymi kodami. */
export function useArticleCodes(storeId: string, itm8: string, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'article', itm8, 'codes'],
    queryFn: () => api<ArticleCodes>(`${reportsPath(storeId)}/articles/${itm8}/codes`),
    enabled,
  })
}

/** Artykuł z kartoteki; {@code null}, gdy go w niej nie ma (sprzedaż artykułu spoza kartoteki). */
export function useSalesArticle(storeId: string, itm8: string | null) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'article', itm8],
    queryFn: async () => {
      try {
        return await api<SalesArticle>(`${reportsPath(storeId)}/articles/${itm8}`)
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return null
        throw error
      }
    },
    enabled: itm8 != null,
  })
}

/** Podsumowanie sprzedaży i strat za okres (rejony w grupach z budżetem). */
export function usePeriodSummary(storeId: string, range: DateRange, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'period-summary', range],
    staleTime: REPORT_STALE_TIME,
    queryFn: () =>
      api<PeriodSummary>(
        `${reportsPath(storeId)}/period-summary?${new URLSearchParams({ from: range.from, to: range.to })}`,
      ),
    enabled,
    placeholderData: keepPreviousData,
  })
}

/** Roczne cele zysku sklepu (ustawienia podsumowania sprzedaży i strat). */
export function useProfitTargets(storeId: string, enabled = true) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'profit-targets'],
    queryFn: () => api<ProfitTarget[]>(`${reportsPath(storeId)}/profit-targets`),
    enabled,
  })
}

/** Zapis celu roku; oba pola puste usuwają cel. Zapis unieważnia wszystkie zapytania (także postęp). */
export function useSaveProfitTarget(storeId: string) {
  return useMutation({
    mutationFn: ({
      year,
      marginValue,
      marginAfterLossesValue,
    }: {
      year: number
      marginValue: number | null
      marginAfterLossesValue: number | null
    }) =>
      api<ProfitTarget[]>(`${reportsPath(storeId)}/profit-targets/${year}`, {
        method: 'PUT',
        json: { marginValue, marginAfterLossesValue },
      }),
  })
}

/** Ile z celu roku osiągnięto od 1 stycznia do {@code to}. */
export function useProfitTargetProgress(storeId: string, to: string, enabled = true) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'profit-targets', 'progress', to],
    staleTime: REPORT_STALE_TIME,
    queryFn: () =>
      api<ProfitTargetProgress>(`${reportsPath(storeId)}/profit-targets/progress?${new URLSearchParams({ to })}`),
    enabled,
  })
}

/** Protokoły do raportu protokołów (bez wyłączonych w Ustawieniach sklepu) i do kiedy są wgrane dokumenty. */
export function useProtocolReportsOverview(storeId: string) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'protocols'],
    queryFn: () => api<ProtocolReportsOverview>(`${reportsPath(storeId)}/protocols`),
  })
}

export type ProtocolReportQuery = {
  protocol: ProtocolKind
  grouping: ProtocolReportGrouping
  level: 'REGION' | 'FAMILY' | 'SUBFAMILY'
  range: DateRange
  /** {@code null} = bez porównania. */
  previous: DateRange | null
  /** Kody nomenklatury dowolnego poziomu; puste = cały sklep. */
  nomenclatures: string[]
  /** Marki z linii protokołu; puste = wszystkie. */
  brands: string[]
}

/** Protokół za okres (opcjonalnie z okresem porównywanym), po artykule, marce, ostatnim dostawcy albo nomenklaturze. */
export function useProtocolReport(storeId: string, query: ProtocolReportQuery, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'protocols', query],
    staleTime: REPORT_STALE_TIME,
    queryFn: () => {
      const params = new URLSearchParams({ grouping: query.grouping, from: query.range.from, to: query.range.to })
      if (query.grouping === 'NOMENCLATURE') params.set('level', query.level)
      if (query.previous) {
        params.set('previousFrom', query.previous.from)
        params.set('previousTo', query.previous.to)
      }
      query.nomenclatures.forEach((code) => params.append('nomenclatures', code))
      query.brands.forEach((brand) => params.append('brands', brand))
      return api<ProtocolReport>(`${reportsPath(storeId)}/protocols/${query.protocol}?${params}`)
    },
    enabled,
    placeholderData: keepPreviousData,
  })
}

export type ProtocolReportPrint = ProtocolReportQuery & {
  /** Klucze grup do wydruku; pusta lista = wszystkie. */
  groups: string[]
  articles: boolean
  /** Grupy zaznaczone tylko częściowo: klucz grupy → ITM8 zaznaczonych artykułów. */
  groupArticles: Record<string, string[]>
  /** Dostawcy do kontroli strat, których dotyczy wydruk (nazwy w nagłówku). */
  controlGroups: string[]
}

const protocolPdfRequest = (storeId: string, print: ProtocolReportPrint) => ({
  path: `${reportsPath(storeId)}/protocols/${print.protocol}/pdf`,
  body: {
    grouping: print.grouping,
    level: print.grouping === 'NOMENCLATURE' ? print.level : null,
    from: print.range.from,
    to: print.range.to,
    previousFrom: print.previous?.from ?? null,
    previousTo: print.previous?.to ?? null,
    groups: print.groups,
    articles: print.articles,
    groupArticles: print.groupArticles,
    controlGroups: print.controlGroups,
    nomenclatures: print.nomenclatures,
    brands: print.brands,
  },
})

/** Wydruk raportu protokołu z wybranymi grupami (np. marką do pokazania dostawcy). */
export function useProtocolReportPdf(storeId: string) {
  return {
    print: useMutation({
      mutationFn: (print: ProtocolReportPrint) => {
        const { path, body } = protocolPdfRequest(storeId, print)
        return printPostedFile(path, body)
      },
      meta: { invalidates: false },
    }),
    download: useMutation({
      mutationFn: (print: ProtocolReportPrint) => {
        const { path, body } = protocolPdfRequest(storeId, print)
        return downloadPostedFile(path, body, 'protokol.pdf')
      },
      meta: { invalidates: false },
    }),
  }
}

/** Rozwinięty wiersz podsumowania: `parent` = kod rejonu, rodziny albo podrodziny; `unassigned` = bez nomenklatury. */
export function usePeriodSummaryChildren(storeId: string, range: DateRange, parent: string, unassigned: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'period-summary', range, 'children', parent, unassigned],
    staleTime: REPORT_STALE_TIME,
    queryFn: () =>
      api<PeriodSummaryLevel>(
        `${reportsPath(storeId)}/period-summary/children?${new URLSearchParams({
          from: range.from,
          to: range.to,
          parent,
          unassigned: String(unassigned),
        })}`,
      ),
  })
}

const summaryPdfPath = (storeId: string, range: DateRange) =>
  `${reportsPath(storeId)}/period-summary/pdf?${new URLSearchParams({ from: range.from, to: range.to })}`

/** Wydruk podsumowania: PDF od razu w oknie drukowania albo zapis pliku. */
export function usePeriodSummaryPdf(storeId: string) {
  return {
    print: useMutation({
      mutationFn: (range: DateRange) => printFile(summaryPdfPath(storeId, range)),
      meta: { invalidates: false },
    }),
    download: useMutation({
      mutationFn: (range: DateRange) => downloadFile(summaryPdfPath(storeId, range), 'podsumowanie.pdf'),
      meta: { invalidates: false },
    }),
  }
}

/** Miesiące raportu gratisów: od i do (RRRR-MM). */
export type MonthRange = { from: string; to: string }

/** Raport przyjętych gratisów za miesiące (kafelek na miesiąc, przy kilku też podsumowanie). */
export function useGratisReport(storeId: string, range: MonthRange) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'gratis', range],
    staleTime: REPORT_STALE_TIME,
    queryFn: () => api<GratisReport>(`${reportsPath(storeId)}/gratis?${new URLSearchParams(range)}`),
    placeholderData: keepPreviousData,
  })
}

/** Przyjęte gratisy i straty wszystkich sklepów konta z dostępem do Raportów. */
export function useGratisStoresReport(storeId: string, range: MonthRange) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'gratis-stores', range],
    staleTime: REPORT_STALE_TIME,
    queryFn: () => api<GratisStoresReport>(`${reportsPath(storeId)}/gratis/stores?${new URLSearchParams(range)}`),
    placeholderData: keepPreviousData,
  })
}

const gratisPdfPath = (storeId: string, range: MonthRange) =>
  `${reportsPath(storeId)}/gratis/pdf?${new URLSearchParams(range)}`

/** Wydruk raportu gratisów: PDF od razu w oknie drukowania albo zapis pliku. */
export function useGratisReportPdf(storeId: string) {
  return {
    print: useMutation({
      mutationFn: (range: MonthRange) => printFile(gratisPdfPath(storeId, range)),
      meta: { invalidates: false },
    }),
    download: useMutation({
      mutationFn: (range: MonthRange) => downloadFile(gratisPdfPath(storeId, range), 'gratisy.pdf'),
      meta: { invalidates: false },
    }),
  }
}

const zeroStockQuery = (codes: string[]) => new URLSearchParams(codes.map((code) => ['nomenclatures', code])).toString()

/** Raport zerówek dla potwierdzonego wyboru nomenklatury. */
export function useZeroStock(storeId: string, codes: string[]) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'zero-stock', codes],
    enabled: codes.length > 0,
    staleTime: REPORT_STALE_TIME,
    queryFn: () => api<ZeroStockReport>(`${reportsPath(storeId)}/zero-stock?${zeroStockQuery(codes)}`),
    placeholderData: keepPreviousData,
  })
}

/** {@code separateRegions}: każdy dział (rejon) od nowej kartki. */
type ZeroStockPdfQuery = { codes: string[]; orders: ZeroStockOrderFilter; separateRegions?: boolean }

const zeroStockPdfPath = (storeId: string, { codes, orders, separateRegions = false }: ZeroStockPdfQuery) =>
  `${reportsPath(storeId)}/zero-stock/pdf?${zeroStockQuery(codes)}&orders=${orders}&separateRegions=${separateRegions}`

/** Wydruk raportu zerówek z kodami kreskowymi: PDF od razu w oknie drukowania albo zapis pliku. */
export function useZeroStockPdf(storeId: string) {
  return {
    print: useMutation({
      mutationFn: (query: ZeroStockPdfQuery) => printFile(zeroStockPdfPath(storeId, query)),
      meta: { invalidates: false },
    }),
    download: useMutation({
      mutationFn: (query: ZeroStockPdfQuery) => downloadFile(zeroStockPdfPath(storeId, query), 'zerowki.pdf'),
      meta: { invalidates: false },
    }),
  }
}

const placedOrdersPath = (storeId: string) => `${reportsPath(storeId)}/zero-stock/placed-orders`

/** Wgrane zamówienia, z którymi porównywane są zerówki; {@code null}, gdy sklep ich nie ma. */
export function usePlacedOrders(storeId: string) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'placed-orders'],
    queryFn: async () => (await api<PlacedOrderImport | undefined>(placedOrdersPath(storeId))) ?? null,
  })
}

export function useImportPlacedOrders(storeId: string) {
  return useMutation({
    mutationFn: (file: File) => {
      const formData = new FormData()
      formData.append('file', file)
      return api<PlacedOrderImport>(placedOrdersPath(storeId), { method: 'POST', formData })
    },
  })
}

export function useRemovePlacedOrders(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api<void>(`${placedOrdersPath(storeId)}/${id}`, { method: 'DELETE' }),
  })
}

export function useRestorePlacedOrders(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api<void>(`${placedOrdersPath(storeId)}/${id}/restore`, { method: 'POST' }),
  })
}

export type StockGapQuery = {
  minWeekly: number
  maxStock: number
  noDeliveryDays: number
  nomenclatures: string[]
}

/** Braki towaru: zakładki, wyszukiwarkę i sortowanie robi strona, bo pozycji jest najwyżej kilkaset. */
export function useStockGaps(storeId: string, query: StockGapQuery, enabled: boolean) {
  const { nomenclatures, ...thresholds } = query
  const search = new URLSearchParams(Object.entries(thresholds).map(([key, value]) => [key, String(value)]))
  nomenclatures.forEach((code) => search.append('nomenclatures', code))
  return useQuery({
    queryKey: [...reportsKey(storeId), 'stock-gaps', query],
    enabled,
    staleTime: REPORT_STALE_TIME,
    queryFn: () => api<StockGapReport>(`${reportsPath(storeId)}/stock-gaps?${search}`),
    placeholderData: keepPreviousData,
  })
}

export type MissingAssortmentQuery = {
  months: number
  silentDays: number
  /** Zamiast braków artykuły ze stanem najwyżej takim, bez względu na sprzedaż. */
  maxStock: number | null
  nomenclatures: string[]
}

const missingAssortmentPath = (storeId: string) => `${reportsPath(storeId)}/missing-assortment`
const missingAssortmentKey = (storeId: string) => [...reportsKey(storeId), 'missing-assortment'] as const

/** Brakujący asortyment: kategorie, dostawcę, wyszukiwanie i sortowanie robi strona. */
export function useMissingAssortment(storeId: string, query: MissingAssortmentQuery, enabled: boolean) {
  const search = new URLSearchParams({ months: String(query.months) })
  if (query.maxStock == null) search.set('silentDays', String(query.silentDays))
  else search.set('maxStock', String(query.maxStock))
  query.nomenclatures.forEach((code) => search.append('nomenclatures', code))
  return useQuery({
    queryKey: [...missingAssortmentKey(storeId), query],
    enabled,
    staleTime: REPORT_STALE_TIME,
    queryFn: () => api<MissingAssortmentReport>(`${missingAssortmentPath(storeId)}?${search}`),
    placeholderData: keepPreviousData,
  })
}

/** Dostawcy i ceny wielu artykułów naraz do koszyka zakupowego (POST, bo zaznaczonych bywa kilkaset). */
export function useBasketPreview(storeId: string, itm8s: string[]) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'basket-preview', itm8s],
    enabled: itm8s.length > 0,
    staleTime: REPORT_STALE_TIME,
    queryFn: () =>
      api<BasketArticleDetails[]>(`${reportsPath(storeId)}/basket/preview`, { method: 'POST', json: { itm8s } }),
  })
}

/** Stan i rotacja na stanie (sprzedaż tygodniowa z dni, w których towar był) do okna zamówienia. */
export function useInStockRotation(storeId: string, itm8s: string[]) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'in-stock-rotation', itm8s],
    enabled: itm8s.length > 0,
    staleTime: REPORT_STALE_TIME,
    queryFn: () =>
      api<InStockRotation[]>(`${reportsPath(storeId)}/in-stock-rotation`, { method: 'POST', json: { itm8s } }),
  })
}

export type MissingAssortmentChange =
  | { action: 'create'; name: string }
  | { action: 'rename'; id: string; name: string }
  | { action: 'delete' | 'restore'; id: string }
  | { action: 'assign'; items: { itm8: string; categoryId: string | null; shortDate: boolean }[] }

/**
 * Zmiany kategorii i przypisań. Raport liczy się kilka sekund, więc zamiast pobierać go od nowa podmieniamy w nim
 * kategorie i przypisania artykułów.
 */
export function useChangeMissingAssortment(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (change: MissingAssortmentChange) => {
      const path = `${missingAssortmentPath(storeId)}/categories`
      switch (change.action) {
        case 'create':
          return api<MissingAssortmentCategory[]>(path, { method: 'POST', json: { name: change.name } })
        case 'rename':
          return api<MissingAssortmentCategory[]>(`${path}/${change.id}`, {
            method: 'PUT',
            json: { name: change.name },
          })
        case 'delete':
          return api<MissingAssortmentCategory[]>(`${path}/${change.id}`, { method: 'DELETE' })
        case 'restore':
          return api<MissingAssortmentCategory[]>(`${path}/${change.id}/restore`, { method: 'POST' })
        case 'assign':
          return api<MissingAssortmentCategory[]>(`${missingAssortmentPath(storeId)}/assignments`, {
            method: 'PUT',
            json: { items: change.items },
          })
      }
    },
    onSuccess: (categories, change) => {
      const assigned = change.action === 'assign' ? new Map(change.items.map((i) => [i.itm8, i])) : null
      if (change.action === 'delete' || change.action === 'restore') {
        // Usunięcie i przywrócenie zmienia, które przypisania są widoczne: to zna tylko serwer.
        void queryClient.invalidateQueries({ queryKey: missingAssortmentKey(storeId) })
        return
      }
      queryClient.setQueriesData<MissingAssortmentReport>({ queryKey: missingAssortmentKey(storeId) }, (report) =>
        report
          ? {
              ...report,
              categories,
              items: assigned
                ? report.items.map((item) => ({ ...item, ...assigned.get(item.itm8) }))
                : report.items,
            }
          : report,
      )
    },
    meta: { invalidates: false },
  })
}

export type NegativeStockQuery = {
  delivery: NegativeStockDelivery
  days: number
  from: string | null
  to: string | null
  withProduction: boolean
  nomenclatures: string[]
  /** O ile % stan podobnego artykułu na plusie może się różnić od brakującej ilości. */
  pairTolerance: number
}

/** Ujemne stany: sortowanie i wyszukiwanie robi strona, bo artykułów jest 2-3 tys. */
export function useNegativeStock(storeId: string, query: NegativeStockQuery, enabled: boolean) {
  const search = new URLSearchParams({
    delivery: query.delivery,
    days: String(query.days),
    withProduction: String(query.withProduction),
    pairTolerance: String(query.pairTolerance),
  })
  if (query.delivery === 'DELIVERED_IN' && query.from && query.to) {
    search.set('from', query.from)
    search.set('to', query.to)
  }
  query.nomenclatures.forEach((code) => search.append('nomenclatures', code))
  return useQuery({
    queryKey: [...reportsKey(storeId), 'negative-stock', query],
    enabled,
    staleTime: REPORT_STALE_TIME,
    queryFn: () => api<NegativeStockReport>(`${reportsPath(storeId)}/negative-stock?${search}`),
    placeholderData: keepPreviousData,
  })
}

export type SlowMovingSort = 'value' | 'name' | 'itm8' | 'supplier' | 'delivery' | 'stock' | 'sold' | 'rotation'

export type SlowMovingQuery = {
  range: DateRange
  maxRotation: number
  nomenclatures: string[]
  category: string | null
  supplier: string | null
  cadencier: 'WITH' | 'WITHOUT' | null
  origin: 'BASE' | 'OUTSIDE' | null
  minStockValue: number | null
  query: string
  withoutDeliveries: boolean
  withRawMaterials: boolean
  deliveryDays: number | null
  sort: SlowMovingSort
  direction: 'asc' | 'desc'
}

function slowMovingParams({ range, nomenclatures, ...filters }: SlowMovingQuery) {
  const params = new URLSearchParams(range)
  nomenclatures.forEach((code) => params.append('nomenclatures', code))
  Object.entries(filters).forEach(([key, value]) => {
    if (value != null && value !== '' && value !== false) params.set(key, String(value))
  })
  return params
}

/** Filtry liczy serwer, żeby wydruk miał dokładnie to, co ekran. */
export function useSlowMoving(storeId: string, query: SlowMovingQuery, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'slow-moving', query],
    enabled,
    staleTime: REPORT_STALE_TIME,
    queryFn: () => api<SlowMovingReport>(`${reportsPath(storeId)}/slow-moving?${slowMovingParams(query)}`),
    placeholderData: keepPreviousData,
  })
}

const slowMovingPdfPath = (storeId: string, query: SlowMovingQuery) =>
  `${reportsPath(storeId)}/slow-moving/pdf?${slowMovingParams(query)}`

/** Wydruk niesprzedających się artykułów: PDF od razu w oknie drukowania albo zapis pliku. */
export function useSlowMovingPdf(storeId: string) {
  return {
    print: useMutation({
      mutationFn: (query: SlowMovingQuery) => printFile(slowMovingPdfPath(storeId, query)),
      meta: { invalidates: false },
    }),
    download: useMutation({
      mutationFn: (query: SlowMovingQuery) => downloadFile(slowMovingPdfPath(storeId, query), 'niesprzedajace-sie.pdf'),
      meta: { invalidates: false },
    }),
  }
}

const slowMovingExcludedPath = (storeId: string) => `${reportsPath(storeId)}/slow-moving/excluded`

/** Artykuły pominięte w raporcie niesprzedających się, wspólne dla całego sklepu. */
const controlGroupsPath = (storeId: string) => `${reportsPath(storeId)}/protocols/control-groups`
const controlGroupsKey = (storeId: string) => [...reportsKey(storeId), 'loss-control-groups']

/** Dostawcy do kontroli strat (własne grupy artykułów z kolorem) w raporcie protokołów, wspólni dla sklepu. */
export function useLossControlGroups(storeId: string) {
  return useQuery({
    queryKey: controlGroupsKey(storeId),
    queryFn: () => api<LossControlGroup[]>(controlGroupsPath(storeId)),
  })
}

export type LossControlChange =
  | { action: 'create'; name: string; color: string; supplierId: string | null }
  | { action: 'update'; id: string; name: string; color: string; supplierId: string | null }
  | { action: 'delete' | 'restore'; id: string }
  | { action: 'add' | 'remove'; id: string; itm8s: string[] }

/** Każda zmiana zwraca całą listę, więc podmieniamy ją bez przeładowania raportu. */
export function useChangeLossControlGroups(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (change: LossControlChange) => {
      const path = controlGroupsPath(storeId)
      switch (change.action) {
        case 'create':
          return api<LossControlGroup[]>(path, {
            method: 'POST',
            json: { name: change.name, color: change.color, supplierId: change.supplierId },
          })
        case 'update':
          return api<LossControlGroup[]>(`${path}/${change.id}`, {
            method: 'PUT',
            json: { name: change.name, color: change.color, supplierId: change.supplierId },
          })
        case 'delete':
          return api<LossControlGroup[]>(`${path}/${change.id}`, { method: 'DELETE' })
        case 'restore':
          return api<LossControlGroup[]>(`${path}/${change.id}/restore`, { method: 'POST' })
        case 'add':
          return api<LossControlGroup[]>(`${path}/${change.id}/articles`, {
            method: 'POST',
            json: { itm8s: change.itm8s },
          })
        case 'remove':
          return api<LossControlGroup[]>(`${path}/${change.id}/articles/remove`, {
            method: 'POST',
            json: { itm8s: change.itm8s },
          })
      }
    },
    onSuccess: (groups) => {
      queryClient.setQueryData(controlGroupsKey(storeId), groups)
      // Podpięty dostawca i usunięta grupa zmieniają rozliczenia gratisami.
      void queryClient.invalidateQueries({ queryKey: [...controlGroupsKey(storeId), 'settlements'] })
    },
    meta: { invalidates: false },
  })
}

/** Gratisy za pokrycie strat dostawców do kontroli z miesiącem rozliczenia w miesiącach okresu raportu. */
export function useLossControlSettlements(storeId: string, range: DateRange, enabled: boolean) {
  return useQuery({
    queryKey: [...controlGroupsKey(storeId), 'settlements', range.from, range.to],
    queryFn: () =>
      api<LossControlSettlements>(`${controlGroupsPath(storeId)}/settlements?from=${range.from}&to=${range.to}`),
    enabled,
    placeholderData: keepPreviousData,
  })
}

const excludedArticlesPath = (storeId: string, report: ArticleExclusionReport) =>
  `${reportsPath(storeId)}/excluded-articles/${report}`

/** Artykuły zdjęte z raportu stanów (Ujemne stany, Zerówki), wspólne dla sklepu. */
export function useReportExcludedArticles(storeId: string, report: ArticleExclusionReport) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'excluded-articles', report],
    queryFn: () => api<ReportExcludedArticle[]>(excludedArticlesPath(storeId, report)),
  })
}

/** Zdejmuje artykuły z raportu z powodem; raport liczy się od nowa (unieważnienie po mutacji). */
export function useExcludeReportArticles(storeId: string, report: ArticleExclusionReport) {
  return useMutation({
    mutationFn: ({ itm8s, reason }: { itm8s: string[]; reason: ArticleExclusionReason }) =>
      api<ReportExcludedArticle[]>(excludedArticlesPath(storeId, report), { method: 'POST', json: { itm8s, reason } }),
  })
}

/** Artykuł wraca do raportu. */
export function useRemoveReportExcluded(storeId: string, report: ArticleExclusionReport) {
  return useMutation({
    mutationFn: (id: string) => api<void>(`${excludedArticlesPath(storeId, report)}/${id}`, { method: 'DELETE' }),
  })
}

export function useSlowMovingExcluded(storeId: string) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'slow-moving-excluded'],
    queryFn: () => api<SlowMovingExcludedItem[]>(slowMovingExcludedPath(storeId)),
  })
}

export function useExcludeSlowMoving(storeId: string) {
  return useMutation({
    mutationFn: (itm8: string) =>
      api<SlowMovingExcludedItem>(slowMovingExcludedPath(storeId), { method: 'POST', json: { itm8 } }),
  })
}

export function useRemoveSlowMovingExcluded(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api<void>(`${slowMovingExcludedPath(storeId)}/${id}`, { method: 'DELETE' }),
  })
}

/** Budżet rejonów (docelowa marża i max straty) z ustawień sklepu. */
export function useRegionBudgets(storeId: string, enabled = true) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'region-budgets'],
    queryFn: () => api<RegionBudget[]>(`${reportsPath(storeId)}/region-budgets`),
    enabled,
  })
}

export function useSaveRegionBudgets(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (budgets: { regionCode: string; marginPercent: number | null; maxLossPercent: number | null }[]) =>
      api<RegionBudget[]>(`${reportsPath(storeId)}/region-budgets`, { method: 'PUT', json: { budgets } }),
    onSuccess: (budgets) => queryClient.setQueryData([...reportsKey(storeId), 'region-budgets'], budgets),
  })
}

const priceCheckPath = (storeId: string) => `${reportsPath(storeId)}/price-check`
const priceCheckSettingsKey = (storeId: string) => [...reportsKey(storeId), 'price-check', 'settings'] as const

/** Zakup bazowy poza bazą: przyjęcia z ostatnich 30 dni z artykułami z cadencier od innych dostawców. */
export function usePriceCheck(storeId: string) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'price-check', 'report'],
    queryFn: () => api<PriceCheckReport>(priceCheckPath(storeId)),
  })
}

export type TopSalesQuery = {
  range: DateRange
  metric: TopSalesMetric
  level: TopSalesLevel
  limit: number
  minQuantity: number
  filter: string[]
  /** Marki z kartoteki. */
  brands: string[]
  /** Kody ostatniego dostawcy z przyjęć PZ. */
  suppliers: string[]
  compared: string[]
  rankStore: string
}

/** Topy sprzedażowe; top ilościowy sprawdza promocje, więc za rok liczy się kilka sekund. */
export function useTopSales(storeId: string, query: TopSalesQuery, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'top-sales', query],
    staleTime: REPORT_STALE_TIME,
    placeholderData: keepPreviousData,
    queryFn: () => api<TopSalesReport>(`${reportsPath(storeId)}/top-sales?${topSalesParams(query)}`),
    enabled,
  })
}

const topSalesParams = (query: TopSalesQuery) => {
  const params = new URLSearchParams({
    from: query.range.from,
    to: query.range.to,
    metric: query.metric,
    level: query.level,
    limit: String(query.limit),
    minQuantity: String(query.minQuantity),
    rankStore: query.rankStore,
  })
  query.filter.forEach((code) => params.append('nomenclatures', code))
  query.brands.forEach((brand) => params.append('brands', brand))
  query.suppliers.forEach((supplier) => params.append('suppliers', supplier))
  query.compared.forEach((store) => params.append('compareStores', store))
  return params
}

/** Sprzedaż za okres: filtry raportu (bez okresu tylko nomenklatura, marka, dostawca i wyszukiwanie). */
export type PeriodSalesQuery = {
  range: DateRange
  nomenclatures: string[]
  brands: string[]
  suppliers: string[]
  query: string
  /** Sklep porównania (swój albo zaprzyjaźniony); jego sprzedaż z tymi samymi filtrami stoi obok naszej. */
  compareStore: string | null
  /** Sklepy zsumowane z bieżącym; nie razem z `compareStore`. */
  joinStores: string[]
}

const periodSalesParams = (query: PeriodSalesQuery) => {
  const params = new URLSearchParams({ from: query.range.from, to: query.range.to })
  query.nomenclatures.forEach((code) => params.append('nomenclatures', code))
  query.brands.forEach((brand) => params.append('brands', brand))
  query.suppliers.forEach((supplier) => params.append('suppliers', supplier))
  if (query.query.trim()) params.set('query', query.query.trim())
  if (query.compareStore) params.set('compareStore', query.compareStore)
  query.joinStores.forEach((store) => params.append('joinStores', store))
  return params
}

export function usePeriodSales(storeId: string, query: PeriodSalesQuery, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'period-sales', query],
    staleTime: REPORT_STALE_TIME,
    placeholderData: keepPreviousData,
    queryFn: () => api<PeriodSalesReport>(`${reportsPath(storeId)}/period-sales?${periodSalesParams(query)}`),
    enabled,
  })
}

/** Artykuły podrodziny (`brak` = bez nomenklatury) z tymi samymi filtrami. */
export function usePeriodSalesArticles(storeId: string, query: PeriodSalesQuery, parent: string) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'period-sales', 'articles', query, parent],
    staleTime: REPORT_STALE_TIME,
    queryFn: () => {
      const params = periodSalesParams(query)
      params.set('parent', parent)
      return api<PeriodSalesArticle[]>(`${reportsPath(storeId)}/period-sales/articles?${params}`)
    },
  })
}

/** Sumy okresów podziału do podglądu na stronie (ten sam podział co wydruk). */
export function usePeriodSalesPeriods(
  storeId: string,
  query: PeriodSalesQuery,
  breakdown: PeriodSalesBreakdown,
  weekStart: PeriodSalesWeekStart,
  enabled: boolean,
) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'period-sales', 'periods', query, breakdown, weekStart],
    staleTime: REPORT_STALE_TIME,
    placeholderData: keepPreviousData,
    queryFn: () => {
      const params = periodSalesParams(query)
      params.set('breakdown', breakdown)
      params.set('weekStart', weekStart)
      return api<PeriodSalesSlice[]>(`${reportsPath(storeId)}/period-sales/periods?${params}`)
    },
    enabled: enabled && breakdown !== 'NONE',
  })
}

export type PeriodSalesPrint = {
  query: PeriodSalesQuery
  depth: PeriodSalesDepth
  breakdown: PeriodSalesBreakdown
  weekStart: PeriodSalesWeekStart
}

const periodSalesFilePath = (
  storeId: string,
  kind: 'pdf' | 'xlsx',
  { query, depth, breakdown, weekStart }: PeriodSalesPrint,
) => {
  const params = periodSalesParams(query)
  params.set('depth', depth)
  if (breakdown !== 'NONE') {
    params.set('breakdown', breakdown)
    if (breakdown === 'WEEK') params.set('weekStart', weekStart)
  }
  return `${reportsPath(storeId)}/period-sales/${kind}?${params}`
}

export function usePeriodSalesPdf(storeId: string) {
  return {
    print: useMutation({
      mutationFn: (print: PeriodSalesPrint) => printFile(periodSalesFilePath(storeId, 'pdf', print)),
      meta: { invalidates: false },
    }),
    download: useMutation({
      mutationFn: (print: PeriodSalesPrint) => downloadFile(periodSalesFilePath(storeId, 'pdf', print), 'sprzedaz.pdf'),
      meta: { invalidates: false },
    }),
    excel: useMutation({
      mutationFn: (print: PeriodSalesPrint) =>
        downloadFile(periodSalesFilePath(storeId, 'xlsx', print), 'sprzedaz.xlsx'),
      meta: { invalidates: false },
    }),
    /** EAN-y wszystkich artykułów raportu (te same filtry) do pliku .lst. */
    eans: useMutation({
      mutationFn: (query: PeriodSalesQuery) =>
        api<string[]>(`${reportsPath(storeId)}/period-sales/eans?${periodSalesParams(query)}`),
      meta: { invalidates: false },
    }),
  }
}

/** Wydruk topów: te same filtry co ekran, `groups` = kody pozycji (`brak` = bez nomenklatury), puste = wszystkie. */
export type TopSalesPrint = { query: TopSalesQuery; groups: string[] }

const topSalesPdfPath = (storeId: string, { query, groups }: TopSalesPrint) => {
  const params = topSalesParams(query)
  groups.forEach((group) => params.append('groups', group))
  return `${reportsPath(storeId)}/top-sales/pdf?${params}`
}

export function useTopSalesPdf(storeId: string) {
  return {
    print: useMutation({
      mutationFn: (print: TopSalesPrint) => printFile(topSalesPdfPath(storeId, print)),
      meta: { invalidates: false },
    }),
    download: useMutation({
      mutationFn: (print: TopSalesPrint) => downloadFile(topSalesPdfPath(storeId, print), 'topy.pdf'),
      meta: { invalidates: false },
    }),
  }
}

/** Sklepy zaprzyjaźnione do porównania w topach sprzedażowych. */
export function useTopSalesPartners(storeId: string) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'top-sales', 'stores'],
    queryFn: () => api<TopSalesPartner[]>(`${reportsPath(storeId)}/top-sales/stores`),
  })
}

/** Raport lady: wybrane rejony 24, 36, 46 w bieżącym sklepie i porównywanych. */
export type CounterQuery = {
  range: DateRange
  regions: string[]
  stores: string[]
}

const counterParams = (query: CounterQuery) => {
  const params = new URLSearchParams({ from: query.range.from, to: query.range.to })
  query.regions.forEach((code) => params.append('regions', code))
  query.stores.forEach((store) => params.append('stores', store))
  return params
}

export function useCounterReport(storeId: string, query: CounterQuery, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'counter', query],
    staleTime: REPORT_STALE_TIME,
    placeholderData: keepPreviousData,
    queryFn: () => api<CounterReport>(`${reportsPath(storeId)}/counter?${counterParams(query)}`),
    enabled,
  })
}

/** Sklepy do porównania w raporcie lady: dostępne użytkownikowi i zaprzyjaźnione. */
export function useCounterStores(storeId: string) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'counter', 'stores'],
    queryFn: () => api<CounterStoreOption[]>(`${reportsPath(storeId)}/counter/stores`),
  })
}

export type CounterPrint = CounterQuery & { metrics: CounterMetric[]; basis: 'GROSS' | 'NET'; articles: boolean }

const counterPdfPath = (storeId: string, print: CounterPrint) => {
  const params = counterParams(print)
  print.metrics.forEach((metric) => params.append('metrics', metric))
  params.set('basis', print.basis)
  params.set('articles', String(print.articles))
  return `${reportsPath(storeId)}/counter/pdf?${params}`
}

export function useCounterPdf(storeId: string) {
  return {
    print: useMutation({
      mutationFn: (print: CounterPrint) => printFile(counterPdfPath(storeId, print)),
      meta: { invalidates: false },
    }),
    download: useMutation({
      mutationFn: (print: CounterPrint) => downloadFile(counterPdfPath(storeId, print), 'raport-lady.pdf'),
      meta: { invalidates: false },
    }),
  }
}

/** Przepłacone artykuły: przyjęcia z ostatnich 30 dni droższe niż poprzednie dostawy. */
export function useOverpayments(storeId: string, maxReferenceDays: number) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'overpayments', maxReferenceDays],
    queryFn: () => api<OverpaymentReport>(`${reportsPath(storeId)}/overpayments?maxReferenceDays=${maxReferenceDays}`),
    placeholderData: keepPreviousData,
  })
}

/** Marże poza normą z przyjęć z ostatnich `days` dni (najwyżej 365). */
export function useLowMargins(storeId: string, days: number) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'low-margins', days],
    queryFn: () => api<LowMarginReport>(`${reportsPath(storeId)}/low-margins?days=${days}`),
    placeholderData: keepPreviousData,
  })
}

/** Cały bon przyjęcia z oceną marży, pobierany dopiero po rozwinięciu przyjęcia w weryfikacji przyjęć. */
export function useLowMarginBon(storeId: string, documentId: string) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'low-margins', 'bon', documentId],
    queryFn: () => api<DeliveryReviewLine[]>(`${reportsPath(storeId)}/low-margins/deliveries/${documentId}/lines`),
    staleTime: REPORT_STALE_TIME,
  })
}

/** Filtry raportu artykułów z za niską marżą; daty RRRR-MM-DD, puste = bez filtra. */
export type ArticleMarginFilters = {
  minGap: number
  deliveredFrom?: string
  deliveredTo?: string
  soldFrom?: string
  soldTo?: string
}

/**
 * Artykuły z marżą niższą od wymaganej o co najmniej `minGap` punktów (aktualna cena na kasie, ostatni zakup), z
 * okresem przyjęcia PZ i okresem sprzedaży.
 */
export function useArticleMargins(storeId: string, filters: ArticleMarginFilters) {
  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(filters)) {
    if (value !== undefined && value !== '') query.set(key, String(value))
  }
  return useQuery({
    queryKey: [...reportsKey(storeId), 'article-margins', filters],
    staleTime: REPORT_STALE_TIME,
    queryFn: () => api<ArticleMarginReport>(`${reportsPath(storeId)}/article-margins?${query}`),
    placeholderData: keepPreviousData,
  })
}

/** Oznacza artykuły jako sprawdzone pod kątem za niskiej marży; zwraca id wpisów do „Cofnij”. */
export function useArticleMarginVerifications(storeId: string) {
  const queryClient = useQueryClient()
  const refresh = () => queryClient.invalidateQueries({ queryKey: [...reportsKey(storeId), 'article-margins'] })
  const path = `${reportsPath(storeId)}/article-margins/verifications`
  const verify = useMutation({
    mutationFn: (body: {
      items: {
        itm8: string
        salePrice: number
        purchasePrice: number
        marginPercent: number
        lastPurchaseDate: string | null
      }[]
      note: string
    }) => api<string[]>(path, { method: 'POST', json: body }),
    onSuccess: refresh,
    meta: { invalidates: false },
  })
  const cancel = useMutation({
    mutationFn: (ids: string[]) => api<void>(`${path}/cancel`, { method: 'POST', json: { ids } }),
    onSuccess: refresh,
    meta: { invalidates: false },
  })
  const restore = useMutation({
    mutationFn: (ids: string[]) => api<void>(`${path}/restore`, { method: 'POST', json: { ids } }),
    onSuccess: refresh,
    meta: { invalidates: false },
  })
  return { verify, cancel, restore }
}

/** Promocje trwające dziś (bez gazetki) z marżą na cenie promocyjnej. */
export function useCurrentPromotions(storeId: string) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'current-promotions'],
    staleTime: REPORT_STALE_TIME,
    queryFn: () => api<ArticleMarginReport>(`${reportsPath(storeId)}/current-promotions`),
  })
}

/** Ceny na półce poza regułą: gazetka, cadencier, marża wymagana (`minGap` = dopuszczalne odchylenie w pkt). */
export function useShelfPrices(storeId: string, minGap: number) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'shelf-prices', minGap],
    staleTime: REPORT_STALE_TIME,
    queryFn: () => api<ShelfPriceReport>(`${reportsPath(storeId)}/shelf-prices?minGap=${minGap}`),
    placeholderData: keepPreviousData,
  })
}

/** Ocena artykułów przyjęcia PZ do kolorów na bonie (marża wobec wymaganej, promocje, cadencier). */
export function useDeliveryLineHints(storeId: string, documentId: string, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'low-margins', 'delivery', documentId],
    queryFn: () => api<DeliveryLineHints>(`${reportsPath(storeId)}/low-margins/deliveries/${documentId}`),
    enabled,
  })
}

/** Progi marży raportu marż poza normą dla sklepu; raport pobiera się od nowa. */
export function useSetLowMarginGaps(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (gaps: { lowGap: number; highGap: number }) =>
      api<LowMarginReport>(`${reportsPath(storeId)}/low-margins/settings`, { method: 'PUT', json: gaps }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [...reportsKey(storeId), 'low-margins'] }),
    meta: { invalidates: false },
  })
}

/** Raporty weryfikujące zakupy z własnymi listami pomijanych nomenklatur i dostawców. */
export type ExclusionReport = ReviewedReport | 'ARTICLE_MARGIN' | 'SHELF_PRICE'

const exclusionsKey = (storeId: string, report: ExclusionReport) => [...reportsKey(storeId), 'exclusions', report]
const exclusionsPath = (storeId: string, report: ExclusionReport) => `${reportsPath(storeId)}/exclusions/${report}`

/** Pomijane nomenklatury i dostawcy raportu, z dostawcami sklepu do wyboru. */
export function useReportExclusions(storeId: string, report: ExclusionReport) {
  return useQuery({
    queryKey: exclusionsKey(storeId, report),
    queryFn: () => api<ReportExclusions>(exclusionsPath(storeId, report)),
  })
}

/**
 * Zastępuje jedną z list raportu. Odpowiedź podmienia listy od razu, a raporty pobierają się od nowa, bo zmieniają
 * się ich artykuły.
 */
export function useSetReportExclusions(storeId: string, report: ExclusionReport, list: 'nomenclatures' | 'suppliers') {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (codes: string[]) =>
      api<ReportExclusions>(`${exclusionsPath(storeId, report)}/${list}`, {
        method: 'PUT',
        json: list === 'nomenclatures' ? { codes } : { supplierCodes: codes },
      }),
    onSuccess: (data) => {
      queryClient.setQueryData(exclusionsKey(storeId, report), data)
      return queryClient.invalidateQueries({
        queryKey: reportsKey(storeId),
        predicate: (query) => query.queryKey[2] !== 'exclusions' && query.queryKey[2] !== 'nomenclatures',
      })
    },
    scope: { id: `exclusions-${report}-${list}-${storeId}` },
    meta: { invalidates: false },
  })
}

/** Skuteczność promocji kończących się w okresie (najwyżej 92 dni; liczy się kilka sekund). */
export function usePromotionReport(storeId: string, range: DateRange, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'promotions', range],
    staleTime: REPORT_STALE_TIME,
    queryFn: () =>
      api<PromotionReport>(
        `${reportsPath(storeId)}/promotions?${new URLSearchParams({ from: range.from, to: range.to })}`,
      ),
    enabled,
    placeholderData: keepPreviousData,
  })
}

/** Lista artykułów obecnych w cadencier (Ustawienia sklepu): ile ich jest i ostatnie wgrania. */
export function useCadencier(storeId: string, enabled = true) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'price-check', 'cadencier'],
    queryFn: () => api<CadencierOverview>(`${priceCheckPath(storeId)}/cadencier`),
    enabled,
  })
}

export function useImportCadencier(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (file: File) =>
      uploadReport<CadencierImport>(queryClient, storeId, 'CADENCIER', `${priceCheckPath(storeId)}/cadencier`, file),
  })
}

/** Incydenty zamówień do bazy: najnowszy dzień i ostatnie wgrania. */
export function useIncidents(storeId: string, enabled = true) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'price-check', 'incidents'],
    queryFn: () => api<IncidentOverview>(`${priceCheckPath(storeId)}/incidents`),
    enabled,
  })
}

export function useImportIncidents(storeId: string) {
  return useMutation({
    mutationFn: (file: File) => sendInChunks<IncidentImport>(storeId, `${priceCheckPath(storeId)}/incidents`, file),
  })
}

/** Minimalna marża artykułu z cadencier kupionego u innego dostawcy (Ustawienia sklepu). */
export function usePriceCheckSettings(storeId: string, enabled = true) {
  return useQuery({
    queryKey: priceCheckSettingsKey(storeId),
    queryFn: () => api<PriceCheckSettings>(`${priceCheckPath(storeId)}/settings`),
    enabled,
  })
}

export function useSavePriceCheckSettings(storeId: string) {
  return useMutation({
    mutationFn: (minMarginPercent: number | null) =>
      api<PriceCheckSettings>(`${priceCheckPath(storeId)}/settings`, { method: 'PUT', json: { minMarginPercent } }),
  })
}

/** Własne kategorie raportu (druga linia zakładek), w kolejności dodania. */
export function usePriceCheckCategories(storeId: string) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'price-check', 'categories'],
    queryFn: () => api<PriceCheckCategory[]>(`${priceCheckPath(storeId)}/categories`),
  })
}

/** Dodanie, zmiana, usunięcie (znacznik) i przywrócenie kategorii raportu. */
export function usePriceCheckCategoryActions(storeId: string) {
  const path = `${priceCheckPath(storeId)}/categories`
  return {
    save: useMutation({
      mutationFn: ({ id, name, regionCodes }: { id?: string; name: string; regionCodes: string[] }) =>
        api<PriceCheckCategory>(id ? `${path}/${id}` : path, {
          method: id ? 'PUT' : 'POST',
          json: { name, regionCodes },
        }),
    }),
    remove: useMutation({
      mutationFn: (id: string) => api<void>(`${path}/${id}`, { method: 'DELETE' }),
    }),
    restore: useMutation({
      mutationFn: (id: string) => api<PriceCheckCategory>(`${path}/${id}/restore`, { method: 'POST' }),
    }),
  }
}

/** Raport, którego dotyczy status wyjaśniania: statusy obu raportów są niezależne. */
export type ReviewedReport = 'BASE_PURCHASE' | 'OVERPAYMENT' | 'LOW_MARGIN'

/** Klucz zapytań raportu ze statusami wyjaśniania (wszystkie okresy i progi). */
const reviewedReportKey = (storeId: string, report: ReviewedReport) =>
  ({
    BASE_PURCHASE: [...reportsKey(storeId), 'price-check', 'report'],
    OVERPAYMENT: [...reportsKey(storeId), 'overpayments'],
    LOW_MARGIN: [...reportsKey(storeId), 'low-margins'],
  })[report]

/** Przyjęcie każdej cofniętej zmiany statusu, do przywrócenia jej z toastu. */
const reviewDocuments = new Map<string, string>()

type ReviewedReportData = { deliveries: { id: string; review: PriceCheckReview | null; history: PriceCheckReview[] }[] }

/**
 * Status wyjaśniania przyjęcia: nowy wpis, cofnięcie (znacznik) i przywrócenie; każde zwraca historię. Historia trafia
 * od razu do raportu w pamięci zapytań, bez przeliczania raportu (kilka sekund na produkcji: historia dostaw,
 * przepłacone, zakup poza bazą), bo status niczego w nim nie zmienia poza samym przyjęciem. Raport jest tylko
 * oznaczony jako nieaktualny, więc policzy się od nowa przy następnym wejściu.
 */
export function usePriceReviewActions(storeId: string, report: ReviewedReport) {
  const queryClient = useQueryClient()
  const reportPath = {
    BASE_PURCHASE: priceCheckPath(storeId),
    OVERPAYMENT: `${reportsPath(storeId)}/overpayments`,
    LOW_MARGIN: `${reportsPath(storeId)}/low-margins`,
  }[report]
  const queryKey = reviewedReportKey(storeId, report)

  /**
   * Podmienia historię przyjęcia: wskazanego id albo tego, w którego historii jest zmiana `reviewId` (po cofnięciu
   * zmiany nie ma jej już w historii, więc przyjęcie zostaje zapamiętane do przywrócenia).
   */
  const applyHistory = (history: PriceCheckReview[], match: { documentId?: string; reviewId?: string }) => {
    let documentId = match.documentId ?? (match.reviewId ? reviewDocuments.get(match.reviewId) : undefined)
    if (!documentId && match.reviewId) {
      for (const [, data] of queryClient.getQueriesData<ReviewedReportData>({ queryKey })) {
        documentId ??= data?.deliveries?.find((d) => d.history.some((entry) => entry.id === match.reviewId))?.id
      }
    }
    if (!documentId) return void queryClient.invalidateQueries({ queryKey })
    if (match.reviewId) reviewDocuments.set(match.reviewId, documentId)
    queryClient.setQueriesData<ReviewedReportData>({ queryKey }, (data) => {
      if (!data?.deliveries) return data
      const owns = (delivery: ReviewedReportData['deliveries'][number]) => delivery.id === documentId
      if (!data.deliveries.some(owns)) return data
      return {
        ...data,
        deliveries: data.deliveries.map((delivery) =>
          owns(delivery) ? { ...delivery, review: history[0] ?? null, history } : delivery,
        ),
      }
    })
    void queryClient.invalidateQueries({ queryKey, refetchType: 'none' })
  }

  return {
    review: useMutation({
      mutationFn: ({ documentId, status, note }: { documentId: string; status: PriceCheckStatus; note: string }) =>
        api<PriceCheckReview[]>(`${reportPath}/documents/${documentId}/reviews`, {
          method: 'POST',
          json: { status, note },
        }),
      onSuccess: (history, { documentId }) => applyHistory(history, { documentId }),
      meta: { invalidates: false },
    }),
    remove: useMutation({
      mutationFn: (reviewId: string) =>
        api<PriceCheckReview[]>(`${priceCheckPath(storeId)}/reviews/${reviewId}`, { method: 'DELETE' }),
      onSuccess: (history, reviewId) => applyHistory(history, { reviewId }),
      meta: { invalidates: false },
    }),
    restore: useMutation({
      mutationFn: (reviewId: string) =>
        api<PriceCheckReview[]>(`${priceCheckPath(storeId)}/reviews/${reviewId}/restore`, { method: 'POST' }),
      onSuccess: (history, reviewId) => applyHistory(history, { reviewId }),
      meta: { invalidates: false },
    }),
  }
}

/** Dostawcy z przyjęć PZ sklepu do wyboru w obrotach z dostawcami. */
export function useTurnoverSuppliers(storeId: string) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'supplier-turnover', 'suppliers'],
    staleTime: REPORT_STALE_TIME,
    queryFn: () => api<TurnoverSupplier[]>(`${reportsPath(storeId)}/supplier-turnover/suppliers`),
  })
}

/** Zakup netto od dostawcy po miesiącach i nomenklaturze. */
export function useSupplierTurnover(storeId: string, supplier: string | null, range: DateRange, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'supplier-turnover', supplier, range],
    staleTime: REPORT_STALE_TIME,
    queryFn: () =>
      api<SupplierTurnoverReport>(
        `${reportsPath(storeId)}/supplier-turnover?${new URLSearchParams({ supplier: supplier!, from: range.from, to: range.to })}`,
      ),
    enabled: enabled && supplier != null,
    placeholderData: keepPreviousData,
  })
}

/** Uzupełnia szablon obrotów z dostawcami z portalu; `month` (RRRR-MM) puste = miesiąc z pliku. */
export function useFillTurnoverFile(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({
      file,
      month,
      answers = {},
    }: {
      file: File
      month: string | null
      /** Niezapisane odpowiedzi: NIP|kod → id kategorii albo `skip`. */
      answers?: Record<string, TurnoverAnswer>
    }) => {
      const formData = new FormData()
      formData.append('file', file)
      if (month) formData.append('month', month)
      for (const [key, answer] of Object.entries(answers)) formData.append('answer', `${key}=${answer}`)
      return api<TurnoverFileResult>(`${reportsPath(storeId)}/supplier-turnover/file`, { method: 'POST', formData })
    },
    // Szablon zapamiętuje dostawców DDD sklepu, więc wierność (i ostrzeżenie o braku szablonu) liczy się od nowa.
    // Reszta danych się nie zmienia, stąd bez unieważniania wszystkiego.
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [...reportsKey(storeId), 'loyalty'] }),
    meta: { invalidates: false },
  })
}

/**
 * Odpowiedzi pliku obrotów zapisywane w sklepie (`SALES:EDIT`, wspólne dla sklepów): z okna i z poprawnego pliku z
 * portalu.
 */
export function useTurnoverRuleActions(storeId: string) {
  return {
    save: useMutation({
      mutationFn: ({
        month,
        answers,
      }: {
        month: string
        answers: { nip: string; supplierName: string; code: string; categoryId: string | null }[]
      }) =>
        api<TurnoverRule[]>(`${reportsPath(storeId)}/supplier-turnover/rules?${new URLSearchParams({ month })}`, {
          method: 'POST',
          json: { answers },
        }),
    }),
    fromFile: useMutation({
      mutationFn: ({ file, month }: { file: File; month: string | null }) => {
        const formData = new FormData()
        formData.append('file', file)
        if (month) formData.append('month', month)
        return api<TurnoverRuleImport>(`${reportsPath(storeId)}/supplier-turnover/rules/from-file`, {
          method: 'POST',
          formData,
        })
      },
    }),
  }
}

const turnoverCategoriesPath = '/settings/supplier-turnover/categories'
const turnoverCategoriesKey = ['settings', 'supplier-turnover', 'categories'] as const

/** Kategorie pliku obrotów (wspólne dla aplikacji, tylko właściciel). */
export function useTurnoverCategories(enabled = true) {
  return useQuery({
    queryKey: turnoverCategoriesKey,
    queryFn: () => api<TurnoverCategory[]>(turnoverCategoriesPath),
    enabled,
  })
}

export function useTurnoverCategoryActions() {
  return {
    save: useMutation({
      mutationFn: ({ id, name, nomenclatureCodes }: { id?: string; name: string; nomenclatureCodes: string[] }) =>
        api<TurnoverCategory>(id ? `${turnoverCategoriesPath}/${id}` : turnoverCategoriesPath, {
          method: id ? 'PUT' : 'POST',
          json: { name, nomenclatureCodes },
        }),
    }),
    remove: useMutation({
      mutationFn: (id: string) => api<void>(`${turnoverCategoriesPath}/${id}`, { method: 'DELETE' }),
    }),
    restore: useMutation({
      mutationFn: (id: string) => api<TurnoverCategory>(`${turnoverCategoriesPath}/${id}/restore`, { method: 'POST' }),
    }),
    fromTemplate: useMutation({
      mutationFn: (file: File) => {
        const formData = new FormData()
        formData.append('file', file)
        return api<TurnoverCategory[]>(`${turnoverCategoriesPath}/from-template`, { method: 'POST', formData })
      },
    }),
  }
}

const turnoverRulesPath = '/settings/supplier-turnover/rules'

/** Zapamiętane odpowiedzi pliku obrotów (lista w Ustawieniach, tylko właściciel). */
export function useTurnoverRules(enabled = true) {
  return useQuery({
    queryKey: ['settings', 'supplier-turnover', 'rules'],
    queryFn: () => api<TurnoverRule[]>(turnoverRulesPath),
    enabled,
  })
}

export function useTurnoverRuleSettingsActions() {
  return {
    remove: useMutation({
      mutationFn: (id: string) => api<void>(`${turnoverRulesPath}/${id}`, { method: 'DELETE' }),
    }),
    restore: useMutation({
      mutationFn: (id: string) => api<TurnoverRule>(`${turnoverRulesPath}/${id}/restore`, { method: 'POST' }),
    }),
  }
}

export function useDailySales(storeId: string, range: DateRange, grouping: DailySalesGrouping, enabled: boolean) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'daily-sales', range, grouping],
    staleTime: REPORT_STALE_TIME,
    placeholderData: keepPreviousData,
    queryFn: () =>
      api<DailySalesReport>(
        `${reportsPath(storeId)}/daily-sales?${new URLSearchParams({ from: range.from, to: range.to, grouping })}`,
      ),
    enabled,
  })
}

export type DailySalesPrint = {
  range: DateRange
  level: DailySalesLevel
  measure: DailySalesMeasure
  layout: DailySalesLayout
  grouping: DailySalesGrouping
}

const dailySalesPdfPath = (storeId: string, print: DailySalesPrint) =>
  `${reportsPath(storeId)}/daily-sales/pdf?${new URLSearchParams({
    from: print.range.from,
    to: print.range.to,
    level: print.level,
    measure: print.measure,
    layout: print.layout,
    grouping: print.grouping,
  })}`

export function useDailySalesPdf(storeId: string) {
  return {
    print: useMutation({
      mutationFn: (print: DailySalesPrint) => printFile(dailySalesPdfPath(storeId, print)),
      meta: { invalidates: false },
    }),
    download: useMutation({
      mutationFn: (print: DailySalesPrint) => downloadFile(dailySalesPdfPath(storeId, print), 'sprzedaz-dzienna.pdf'),
      meta: { invalidates: false },
    }),
  }
}

/** Filtry, grupowanie i kolumny listy artykułów; puste wartości nie trafiają do adresu zapytania. */
export type ArticleListQuery = Record<string, string | string[] | boolean | null>

function articleListParams(query: ArticleListQuery) {
  const params = new URLSearchParams()
  Object.entries(query).forEach(([key, value]) => {
    if (Array.isArray(value)) value.forEach((item) => params.append(key, item))
    else if (value != null && value !== '' && value !== false) params.set(key, String(value))
  })
  return params
}

/** Podgląd listy artykułów: liczby i grupy z całości, artykuły do limitu podglądu. Filtry liczy serwer. */
export function useArticleList(storeId: string, query: ArticleListQuery) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'article-list', query],
    staleTime: REPORT_STALE_TIME,
    queryFn: () => api<ArticleListReport>(`${reportsPath(storeId)}/article-list?${articleListParams(query)}`),
    placeholderData: keepPreviousData,
  })
}

const articleListFile = (storeId: string, kind: 'pdf' | 'xlsx', query: ArticleListQuery) =>
  `${reportsPath(storeId)}/article-list/${kind}?${articleListParams(query)}`

/** Wydruk listy artykułów (PDF od razu w oknie drukowania albo zapis pliku) i Excel. */
export function useArticleListFiles(storeId: string) {
  return {
    print: useMutation({
      mutationFn: (query: ArticleListQuery) => printFile(articleListFile(storeId, 'pdf', query)),
      meta: { invalidates: false },
    }),
    pdf: useMutation({
      mutationFn: (query: ArticleListQuery) =>
        downloadFile(articleListFile(storeId, 'pdf', query), 'lista-artykulow.pdf'),
      meta: { invalidates: false },
    }),
    xlsx: useMutation({
      mutationFn: (query: ArticleListQuery) =>
        downloadFile(articleListFile(storeId, 'xlsx', query), 'lista-artykulow.xlsx'),
      meta: { invalidates: false },
    }),
  }
}

/** Wierność na bieżąco: baza + DDD wobec FIFO, po rejonach i departamentach. */
export function useLoyalty(storeId: string, range: DateRange, enabled = true) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'loyalty', range],
    staleTime: REPORT_STALE_TIME,
    queryFn: () =>
      api<LoyaltyStatus>(`${reportsPath(storeId)}/loyalty?${new URLSearchParams({ from: range.from, to: range.to })}`),
    enabled,
    placeholderData: keepPreviousData,
  })
}

/** Wierność: wiersz wierności dla kategorii pliku obrotów w sklepie (`null` = nie liczyć). */
export function useSetLoyaltyCategory(storeId: string) {
  return useMutation({
    mutationFn: ({ categoryId, regionCode }: { categoryId: string; regionCode: string | null }) =>
      api<void>(`${reportsPath(storeId)}/loyalty/categories/${categoryId}`, { method: 'PUT', json: { regionCode } }),
  })
}

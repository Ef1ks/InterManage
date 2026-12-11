import {
  keepPreviousData,
  infiniteQueryOptions,
  type InfiniteData,
  useInfiniteQuery,
  useMutation,
  useQueries,
  useQuery,
  useQueryClient,
  type QueryClient,
} from '@tanstack/react-query'

import { api } from '@/lib/api'
import { BACKGROUND, BACKGROUND_STALE, livePoll } from '@/lib/poll'
import type { SortState } from '@/lib/table-sort'
import type {
  PendingArticle,
  DataEntryCatalogArticle,
  DataEntryCatalogListPage,
  CorrectionDelivery,
  CorrectionDeliveryLine,
  DataEntryDelivery,
  DataEntryCatalogProduct,
  DataEntryInvoice,
  DataEntryInvoiceItem,
  DataEntryInvoicePage,
  DataEntrySkippedSupplier,
  BaseSupplierCode,
  BaseSupplierCodeAssignment,
  DataEntryXmlDocument,
  DataEntryXmlExport,
  DepositKind,
  InvoiceClosing,
  PromoPriceItem,
  InvoiceBulkResult,
  InvoiceMarkKind,
  KsefInvoice,
  KsefInvoicePage,
  SupplierRuleMode,
  NomenclatureItem,
  PriceBenchmark,
  PriceControlFiles,
  SuggestionResponse,
  SuggestionStatus,
} from '@/lib/types'

import { parseNumber } from './grid-values'

const path = (storeId: string) => `/stores/${storeId}/data-entry`

/**
 * Wczytana faktura z listy faktur KSeF (po numerze i id): czy jest już w systemie sklepu (`deliveries`: przyjęcie z jej
 * numerem albo przypięty dokument w sklepie firmy) i czy to korekta. `null`, gdy jej nie widać na liście.
 */
export function useLoadedKsefInvoice(storeId: string, invoiceId: string | null, number: string | null) {
  return useQuery({
    queryKey: ['stores', storeId, 'ksef', 'loaded-invoice', invoiceId, number],
    queryFn: async () => {
      const params = new URLSearchParams({ query: number ?? '', showSkipped: 'true' })
      const page = await api<KsefInvoicePage>(`/stores/${storeId}/ksef/invoices?${params}`)
      return page.invoices.find((invoice: KsefInvoice) => invoice.id === invoiceId) ?? null
    },
    enabled: Boolean(invoiceId && number),
  })
}

/** Przyjęcie PZ z raportu do tabeli: faktury KSeF przyjęcia i linie bonu po korektach. */
export const fetchDataEntryDelivery = (storeId: string, documentId: string) =>
  api<DataEntryDelivery>(`${path(storeId)}/deliveries/${documentId}`)

/**
 * Wolne kody 240001-242999 do zakładania artykułów ważonych (pełne EAN-y, np. 2400010000000), bez zajętych w kartotece,
 * multikodach i szkicach artykułów. Pobierane przy każdym otwarciu okna, bo kartoteka zmienia się w ciągu dnia.
 */
export function useFreeScaleCodes(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'data-entry', 'free-scale-codes'],
    queryFn: () => api<string[]>(`${path(storeId)}/free-scale-codes`),
    enabled,
    staleTime: 0,
  })
}

/** Kody kaucji sklepu z listy opakowań zwrotnych (Import danych): do makr ustawiających kaucję na karcie artykułu. */
export function useDepositKinds(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'deposit-kinds'],
    queryFn: () => api<DepositKind[]>(`/stores/${storeId}/deposit-kinds`),
    enabled,
  })
}

/**
 * Cała nomenklatura sklepu: nazwy rejonów, rodzin i podrodzin w tabeli, wyszukiwarka podrodzin i marża wymagana do
 * ceny sugerowanej. Marżę zmienia się zwykle w Ustawieniach sklepu w drugiej karcie, więc powrót do karty z tabelą
 * zawsze pobiera ją od nowa i ceny sugerowane od razu się przeliczają.
 */
export function useDataEntryNomenclature(storeId: string, enabled = true) {
  return useQuery({
    queryKey: ['stores', storeId, 'data-entry', 'nomenclatures'],
    queryFn: () => api<NomenclatureItem[]>(`${path(storeId)}/nomenclatures`),
    enabled,
    refetchOnWindowFocus: 'always',
  })
}

/** Mediany ceny zakupu w podrodzinach kartoteki: oznaczenie nowych artykułów dużo tańszych od podobnych. */
export function usePriceBenchmarks(storeId: string, enabled = true) {
  return useQuery({
    queryKey: ['stores', storeId, 'data-entry', 'price-benchmarks'],
    queryFn: () => api<PriceBenchmark[]>(`${path(storeId)}/price-benchmarks`),
    enabled,
    staleTime: 60 * 60_000,
  })
}

/**
 * Pozycje faktury z KSeF z artykułami z kartoteki, EAN z wybranego źródła (AUTO, GTIN, INDEX, EXTRA:klucz, NAME).
 * Za pierwszym razem serwer pobiera XML z KSeF, potem bierze go z bazy.
 */
export function useInvoiceLines(storeId: string, invoiceId: string | null, source: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'data-entry', 'invoice', invoiceId, source],
    queryFn: () => api<DataEntryInvoice>(`${path(storeId)}/invoices/${invoiceId}?source=${encodeURIComponent(source)}`),
    enabled: invoiceId !== null,
    // Przy zmianie źródła tej samej faktury poprzedni wynik zostaje na ekranie, przy innej fakturze - nie.
    placeholderData: (previous) => (previous?.invoiceId === invoiceId ? previous : undefined),
    staleTime: 60_000,
    retry: false,
  })
}

/** Bony do faktury korygującej: najpierw faktur korygowanych, potem pasujące do `query` (bez niego dostawcy korekty). */
export function useCorrectionDeliveries(storeId: string, invoiceId: string | null, query: string, enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'data-entry', 'correction-deliveries', invoiceId, query],
    queryFn: () =>
      api<CorrectionDelivery[]>(
        `${path(storeId)}/invoices/${invoiceId}/correction-deliveries?query=${encodeURIComponent(query)}`,
      ),
    enabled: enabled && invoiceId !== null,
    // Przy zmianie wyszukiwania poprzedni wynik zostaje na ekranie, przy innej fakturze nie: podpiąłby się jej bon.
    placeholderData: (previous, previousQuery) => (previousQuery?.queryKey[4] === invoiceId ? previous : undefined),
  })
}

/**
 * Linie kilku bonów korekty naraz (główny i kolejne): `lines` = `null`, gdy bonu nie ma w raportach albo linie się
 * jeszcze wczytują (`pending`).
 */
export function useCorrectionBons(
  storeId: string,
  invoiceId: string | null,
  deliveries: { id: string | null; number: string }[],
  enabled = true,
) {
  const results = useQueries({
    queries: deliveries.map((delivery) => ({
      queryKey: ['stores', storeId, 'data-entry', 'correction-delivery-lines', invoiceId, delivery.id],
      queryFn: () =>
        api<CorrectionDeliveryLine[]>(
          `${path(storeId)}/invoices/${invoiceId}/correction-deliveries/${delivery.id}/lines`,
        ),
      enabled: enabled && invoiceId !== null && delivery.id !== null,
    })),
  })
  return {
    bons: deliveries.map((delivery, index) => ({ number: delivery.number, lines: results[index]?.data ?? null })),
    pending: deliveries.some((delivery, index) => delivery.id !== null && results[index]?.isPending),
    error: results.some((result) => result.isError),
  }
}

/** Linie bonu po wcześniejszych korektach; `documentId` puste = bon spoza raportów albo jeszcze nie potrzebne. */
export function useCorrectionDeliveryLines(storeId: string, invoiceId: string | null, documentId: string | null) {
  return useQuery({
    queryKey: ['stores', storeId, 'data-entry', 'correction-delivery-lines', invoiceId, documentId],
    queryFn: () =>
      api<CorrectionDeliveryLine[]>(`${path(storeId)}/invoices/${invoiceId}/correction-deliveries/${documentId}/lines`),
    enabled: invoiceId !== null && documentId !== null,
  })
}

/** 100 ostatnich plików XML zapisanych w sklepie przez „Zapisz XML”, od najnowszego. */
export function useXmlHistory(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'data-entry', 'xml-history'],
    queryFn: () => api<DataEntryXmlExport[]>(`${path(storeId)}/xml-history`),
    enabled,
  })
}

const closingsKey = (storeId: string) => ['stores', storeId, 'data-entry', 'invoice-closings'] as const

/** Faktury z zapisanych plików XML: do zamknięcia i już wygenerowane do skryptu. */
export function useInvoiceClosings(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: closingsKey(storeId),
    queryFn: () => api<InvoiceClosing[]>(`${path(storeId)}/invoice-closings`),
    enabled,
  })
}

/** Oznaczenie wygenerowanych, usunięcie (znacznik) i „Przywróć”; każda zmiana zwraca listę. */
export function useInvoiceClosingChange(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ action, ids }: { action: 'generated' | 'delete' | 'restore'; ids: string[] }) =>
      api<InvoiceClosing[]>(`${path(storeId)}/invoice-closings/${action}`, { method: 'POST', json: { ids } }),
    onSuccess: (list) => queryClient.setQueryData(closingsKey(storeId), list),
    meta: { invalidates: false },
  })
}

/** Nowe artykuły faktur są wprowadzone: szkice w bazie jak po „Tak” przy zapisie (ich „Cofnij”: product-drafts/undo). */
export function useConfirmClosingArticles(storeId: string) {
  return useMutation({
    mutationFn: (ids: string[]) =>
      api<{ createdIds: string[]; knownCount: number; withoutEanCount: number }>(
        `${path(storeId)}/invoice-closings/new-articles`,
        { method: 'POST', json: { ids } },
      ),
  })
}

const promoPricesKey = (storeId: string) => ['stores', storeId, 'data-entry', 'promo-prices'] as const

/** Ceny zwykłe artykułów w promocji: do makra i już wygenerowane. */
export function usePromoPrices(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: promoPricesKey(storeId),
    queryFn: () => api<PromoPriceItem[]>(`${path(storeId)}/promo-prices`),
    enabled,
  })
}

export type PromoPriceAdd = {
  document: string | null
  items: Pick<PromoPriceItem, 'ean' | 'itm8' | 'name' | 'salePrice' | 'vatCode' | 'promoPrice' | 'promoTo'>[]
}

/** Dodanie artykułów z dokumentu; ten sam EAN, który jeszcze czeka, dostaje nowszą cenę. */
export function useAddPromoPrices(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (body: PromoPriceAdd) =>
      api<PromoPriceItem[]>(`${path(storeId)}/promo-prices`, { method: 'POST', json: body }),
    onSuccess: (list) => queryClient.setQueryData(promoPricesKey(storeId), list),
    meta: { invalidates: false },
  })
}

/** Oznaczenie wygenerowanych, usunięcie (znacznik) i „Przywróć”; każda zmiana zwraca listę. */
export function usePromoPriceChange(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ action, ids }: { action: 'generated' | 'delete' | 'restore'; ids: string[] }) =>
      api<PromoPriceItem[]>(`${path(storeId)}/promo-prices/${action}`, { method: 'POST', json: { ids } }),
    onSuccess: (list) => queryClient.setQueryData(promoPricesKey(storeId), list),
    meta: { invalidates: false },
  })
}

const temporaryKey = (storeId: string) => ['stores', storeId, 'data-entry', 'xml-temporary'] as const

/** Zapisy tymczasowe sklepu (najwyżej 10), od najnowszego. */
export function useTemporaryXml(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: temporaryKey(storeId),
    queryFn: () => api<DataEntryXmlExport[]>(`${path(storeId)}/xml-temporary`),
    enabled,
  })
}

/** „Zapisz tymczasowo”: plik XML z tabeli i cała tabela (`draft`, JSON), bez zapisu na dysku. */
export function useSaveTemporaryXml(storeId: string) {
  return useMutation({
    mutationFn: (body: { export: ExportPayload; draft: string }) =>
      api<DataEntryXmlExport>(`${path(storeId)}/xml-temporary`, { method: 'POST', json: body }),
  })
}

/** Usunięcie zapisu tymczasowego (znacznik) i „Przywróć”; obie zwracają listę po zmianie. */
export function useTemporaryXmlChange(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ id, restore }: { id: string; restore: boolean }) =>
      api<DataEntryXmlExport[]>(`${path(storeId)}/xml-temporary/${id}${restore ? '/restore' : ''}`, {
        method: restore ? 'POST' : 'DELETE',
      }),
    onSuccess: (list) => queryClient.setQueryData(temporaryKey(storeId), list),
    meta: { invalidates: false },
  })
}

/** Plik z historii albo zapis tymczasowy jako dokument do tabeli. */
export function fetchXmlHistoryDocument(storeId: string, id: string) {
  return api<DataEntryXmlDocument>(`${path(storeId)}/xml-history/${id}`)
}

export const xmlHistoryFilePath = (storeId: string, id: string) => `${path(storeId)}/xml-history/${id}/file`

/** Plik XML faktury z dysku jako dokument do tabeli (nic nie zapisuje). */
export function readXmlFile(storeId: string, file: File) {
  const formData = new FormData()
  formData.append('file', file)
  return api<DataEntryXmlDocument>(`${path(storeId)}/xml-documents`, { method: 'POST', formData })
}

/** Filtry okna wczytywania faktur (zapamiętane w przeglądarce, bez wyszukiwania). */
export type InvoicePickerFilters = {
  kind: 'INVOICES' | 'CORRECTIONS'
  /** NEW: do wczytania, DONE: wczytane, pobrane i nie moje, ALL: wszystkie. */
  status: 'NEW' | 'DONE' | 'ALL'
  /**
   * MINE: faktury sklepu (IDWew, adres dostawy, PZ w sklepie; korekta też przez fakturę korygowaną) i nierozpoznane
   * (domyślnie), ALL: IDWew sklepu i bez IDWew, OWN: tylko IDWew sklepu, NONE: tylko bez IDWew.
   */
  internalId: 'MINE' | 'ALL' | 'OWN' | 'NONE'
  showSkipped: boolean
  /** Tylko faktury z przyjęciem PZ w sklepie i korekty faktur, które je mają. */
  myDeliveries: boolean
  /** Przy korektach: bez korekt tylko na kwoty (nieodczytane zostają). */
  quantityChanges: boolean
}

const invoicesKey = (storeId: string) => ['stores', storeId, 'data-entry', 'invoices'] as const

/** Faktury albo korekty do wczytania, strony po 100 (kolejne przy przewijaniu), najnowsze na górze. */
export function useDataEntryInvoices(storeId: string, filters: InvoicePickerFilters, query: string) {
  return useInfiniteQuery({ ...dataEntryInvoicesOptions(storeId, filters, query), placeholderData: keepPreviousData })
}

/**
 * Lista okna pobrana zawczasu (wejście na stronę), żeby okno otwierało się z gotową listą; zapytanie przechodzi
 * wszystkie faktury firmy, więc trwa. Pobrana lista zostaje w pamięci dłużej niż inne (gcTime).
 */
export function prefetchDataEntryInvoices(queryClient: QueryClient, storeId: string, filters: InvoicePickerFilters) {
  return queryClient.prefetchInfiniteQuery(dataEntryInvoicesOptions(storeId, filters, ''))
}

function dataEntryInvoicesOptions(storeId: string, filters: InvoicePickerFilters, query: string) {
  return infiniteQueryOptions({
    queryKey: [...invoicesKey(storeId), filters, query],
    gcTime: 30 * 60_000,
    queryFn: ({ pageParam }) => {
      const params = new URLSearchParams({
        page: String(pageParam),
        kind: filters.kind,
        status: filters.status,
        internalId: filters.internalId,
        showSkipped: String(filters.showSkipped),
        myDeliveries: String(filters.myDeliveries),
        quantityChanges: String(filters.quantityChanges),
      })
      if (query) params.set('query', query)
      return api<DataEntryInvoicePage>(`${path(storeId)}/invoices?${params}`)
    },
    initialPageParam: 0,
    getNextPageParam: (last: DataEntryInvoicePage, pages: DataEntryInvoicePage[]) =>
      last.hasMore ? pages.length : undefined,
  })
}

/** Lista w oknie wczytywania po zmianie statusu faktury (znacznik, pobranie, wydruk). */
export function useRefreshDataEntryInvoices(storeId: string) {
  const queryClient = useQueryClient()
  return () => queryClient.invalidateQueries({ queryKey: invoicesKey(storeId) })
}

type InvoicesData = InfiniteData<DataEntryInvoicePage, number>

/**
 * Znacznik od razu w zapamiętanych listach okna: wczytana / nie moja znika z „Do wczytania” (inaczej wisiała tam do
 * końca ponownego pobrania listy, kilka sekund), na pozostałych listach zmienia się jej status. Pobranie listy
 * z serwera i tak potem poprawia resztę (np. powrót faktury z dokumentem do „Wczytane”).
 */
function applyMark(queryClient: QueryClient, storeId: string, invoiceId: string, kind: InvoiceMarkKind | null) {
  if (kind === 'DOWNLOADED') return
  for (const [key, data] of queryClient.getQueriesData<InvoicesData>({ queryKey: invoicesKey(storeId) })) {
    if (!data) continue
    const filters = key[4] as InvoicePickerFilters | undefined
    const remove = kind !== null && filters?.status === 'NEW'
    let removed = 0
    const pages = data.pages.map((page) => {
      const invoices = remove
        ? page.invoices.filter((item) => item.invoice.id !== invoiceId)
        : page.invoices.map((item) =>
            item.invoice.id === invoiceId
              ? { ...item, status: kind, statusAt: kind ? new Date().toISOString() : null }
              : item,
          )
      removed += page.invoices.length - invoices.length
      return { ...page, invoices }
    })
    if (removed > 0) pages[0] = { ...pages[0], matchingCount: Math.max(0, pages[0].matchingCount - removed) }
    queryClient.setQueryData<InvoicesData>(key, { ...data, pages })
  }
}

/** Znacznik faktury (wczytana, nie moja) albo powrót na listę "Do wczytania" ({@code kind} = null). */
export function useMarkInvoice(storeId: string) {
  const queryClient = useQueryClient()
  const refresh = useRefreshDataEntryInvoices(storeId)
  return useMutation({
    mutationFn: ({ invoiceId, kind }: { invoiceId: string; kind: InvoiceMarkKind | null }) =>
      kind
        ? api<DataEntryInvoiceItem>(`${path(storeId)}/invoices/${invoiceId}/marks`, { method: 'POST', json: { kind } })
        : api<DataEntryInvoiceItem>(`${path(storeId)}/invoices/${invoiceId}/marks`, { method: 'DELETE' }),
    onMutate: async ({ invoiceId, kind }) => {
      // Pobieranie listy w toku przywróciłoby fakturę starą odpowiedzią.
      await queryClient.cancelQueries({ queryKey: invoicesKey(storeId) })
      applyMark(queryClient, storeId, invoiceId, kind)
    },
    // Także po błędzie: lista wraca do stanu z serwera.
    onSettled: () => refresh(),
    meta: { invalidates: false },
  })
}

export type InvoiceBulkAction = 'LOADED' | 'NOT_MINE' | 'RESTORE'

/** Zaznaczone faktury: podane albo wszystkie pasujące do filtrów listy bez wykluczonych. */
export type InvoiceBulkSelection =
  { invoiceIds: string[] } | { filter: InvoicePickerFilters & { query: string }; excludeIds: string[] }

/** Działanie na zaznaczonych fakturach (wczytane, nie moje, z powrotem do wczytania) i jego „Cofnij”. */
export function useBulkInvoices(storeId: string) {
  const refresh = useRefreshDataEntryInvoices(storeId)
  const run = useMutation({
    mutationFn: ({ action, selection }: { action: InvoiceBulkAction; selection: InvoiceBulkSelection }) =>
      api<InvoiceBulkResult>(`${path(storeId)}/invoices/bulk`, { method: 'POST', json: { action, ...selection } }),
    onSuccess: () => refresh(),
    meta: { invalidates: false },
  })
  const undo = useMutation({
    mutationFn: (result: InvoiceBulkResult) =>
      api<void>(`${path(storeId)}/invoices/bulk/undo`, {
        method: 'POST',
        json: { createdMarkIds: result.createdMarkIds, deletedMarkIds: result.deletedMarkIds },
      }),
    onSuccess: () => refresh(),
    meta: { invalidates: false },
  })
  return { run, undo }
}

/** Wydruk faktury: podstawowy (pozycje, opis, dokumenty WZ) albo pełna faktura. */
export type InvoicePrintVariant = 'BASIC' | 'FULL'

export const invoicePdfPath = (storeId: string, invoiceId: string, variant: InvoicePrintVariant) =>
  `${path(storeId)}/invoices/${invoiceId}/pdf?variant=${variant}`

const skippedKey = (storeId: string) => ['stores', storeId, 'data-entry', 'skipped-suppliers'] as const

export function useSkippedSuppliers(storeId: string) {
  return useQuery({
    queryKey: skippedKey(storeId),
    queryFn: () => api<DataEntrySkippedSupplier[]>(`${path(storeId)}/skipped-suppliers`),
  })
}

/** Pomijanie dostawcy w oknie wczytywania: dodanie, usunięcie z listy (znacznik) i przywrócenie. */
export function useSkipSupplier(storeId: string) {
  const queryClient = useQueryClient()
  const refresh = () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: skippedKey(storeId) }),
      queryClient.invalidateQueries({ queryKey: invoicesKey(storeId) }),
    ])
  return useMutation({
    mutationFn: (
      action:
        | { type: 'skip'; sellerNip: string; sellerName: string | null; mode: SupplierRuleMode }
        | { type: 'unskip'; id: string }
        | { type: 'restore'; id: string },
    ) =>
      action.type === 'skip'
        ? api<DataEntrySkippedSupplier>(`${path(storeId)}/skipped-suppliers`, {
            method: 'POST',
            json: { sellerNip: action.sellerNip, sellerName: action.sellerName, mode: action.mode },
          })
        : action.type === 'unskip'
          ? api<void>(`${path(storeId)}/skipped-suppliers/${action.id}`, { method: 'DELETE' }).then(() => null)
          : api<DataEntrySkippedSupplier>(`${path(storeId)}/skipped-suppliers/${action.id}/restore`, {
              method: 'POST',
            }),
    onSuccess: () => refresh(),
    meta: { invalidates: false },
  })
}

const baseCodesKey = (storeId: string) => ['stores', storeId, 'data-entry', 'base-supplier-codes'] as const

/** Kody dostawców z refaktur bazy z przypisaniami (wspólne dla firmy). */
export function useBaseSupplierCodes(storeId: string, enabled = true) {
  return useQuery({
    queryKey: baseCodesKey(storeId),
    queryFn: () => api<BaseSupplierCode[]>(`${path(storeId)}/base-supplier-codes`),
    enabled,
  })
}

/** Przypisanie kodu z bazy do dostawcy z listy albo nazwy, usunięcie (znacznik) i przywrócenie. */
export function useBaseSupplierCodeChange(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (
      action:
        | { type: 'assign'; code: string; supplierId: string | null; name: string | null }
        | { type: 'remove'; id: string }
        | { type: 'restore'; id: string },
    ) =>
      action.type === 'assign'
        ? api<BaseSupplierCodeAssignment>(`${path(storeId)}/base-supplier-codes/${encodeURIComponent(action.code)}`, {
            method: 'PUT',
            json: { supplierId: action.supplierId, name: action.name },
          })
        : action.type === 'remove'
          ? api<void>(`${path(storeId)}/base-supplier-codes/assignments/${action.id}`, { method: 'DELETE' }).then(
              () => null,
            )
          : api<BaseSupplierCodeAssignment>(`${path(storeId)}/base-supplier-codes/assignments/${action.id}/restore`, {
              method: 'POST',
            }),
    onSuccess: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: baseCodesKey(storeId) }),
        queryClient.invalidateQueries({ queryKey: invoicesKey(storeId) }),
      ]),
    meta: { invalidates: false },
  })
}

/** Artykuły z kartoteki dla wpisanych albo wklejonych EAN-ów. */
export function lookupProducts(storeId: string, eans: string[]) {
  const params = new URLSearchParams()
  eans.forEach((ean) => params.append('ean', ean))
  return api<DataEntryCatalogProduct[]>(`${path(storeId)}/products?${params}`)
}

/**
 * Filtry nad kolumnami listy towarów: w tekstach `*` = dowolny ciąg znaków, `?` = jeden znak; nomenklatura to kod
 * (początek kodu podrodziny) albo nazwa poziomu; dostawca to kod albo fragment nazwy dostawcy z przyjęć PZ z ostatnich
 * 6 miesięcy; ceny od-do jak wpisane (błędna liczba jest pomijana).
 */
export type CatalogListFilters = {
  /** Pole „Szukaj”: każde słowo w nazwie, marce, EAN-ie albo ITM8. */
  query: string
  itm8: string
  ean: string
  name: string
  brand: string
  supplier: string
  nomenclature: string
  purchaseFrom: string
  purchaseTo: string
  saleFrom: string
  saleTo: string
}

const PRICE_FILTERS = new Set(['purchaseFrom', 'purchaseTo', 'saleFrom', 'saleTo'])

/** Kolumny, po których serwer sortuje listę towarów. */
export type CatalogSortKey =
  'itm8' | 'ean' | 'name' | 'brand' | 'nomenclature' | 'purchase' | 'sale' | 'stock' | 'rotation'

/** Lista towarów z kartoteki, strony po 100 (kolejne przy przewijaniu), posortowana w bazie (puste na końcu). */
export function useCatalogList(
  storeId: string,
  filters: CatalogListFilters,
  sort: SortState<CatalogSortKey>,
  enabled: boolean,
) {
  return useInfiniteQuery({
    queryKey: ['stores', storeId, 'data-entry', 'catalog', filters, sort],
    queryFn: ({ pageParam }) => fetchCatalogPage(storeId, filters, sort, pageParam),
    initialPageParam: 0,
    getNextPageParam: (last, pages) => (last.hasMore ? pages.length : undefined),
    placeholderData: keepPreviousData,
    enabled,
  })
}

/** Jedna strona listy towarów (100 artykułów); też do pobrania wszystkich wyfiltrowanych naraz. */
export function fetchCatalogPage(
  storeId: string,
  filters: CatalogListFilters,
  sort: SortState<CatalogSortKey>,
  page: number,
) {
  const params = new URLSearchParams({ page: String(page) })
  Object.entries(filters).forEach(([key, value]) => {
    if (!PRICE_FILTERS.has(key)) {
      if (value.trim()) params.set(key, value.trim())
      return
    }
    const price = parseNumber(value)
    if (price !== null && price !== undefined) params.set(key, String(price))
  })
  params.set('sort', sort.key)
  params.set('direction', sort.direction)
  return api<DataEntryCatalogListPage>(`${path(storeId)}/catalog?${params}`)
}

/**
 * Propozycje artykułów do przypięcia pozycji bez EAN-u: podobne nazwy z kartoteki (pg_trgm i początki słów, bo
 * kartoteka skraca nazwy), najpierw towar dostawcy o tym NIP-ie.
 */
export function useLinkSuggestions(storeId: string, text: string, sellerNip: string | null, enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'data-entry', 'link-suggestions', text, sellerNip],
    queryFn: () => {
      const params = new URLSearchParams({ text })
      if (sellerNip) params.set('sellerNip', sellerNip)
      return api<DataEntryCatalogArticle[]>(`${path(storeId)}/link-suggestions?${params}`)
    },
    enabled: enabled && text.trim() !== '',
  })
}

/** Artykuły wprowadzone do programu sklepu, których nie ma jeszcze w kartotece (do przypisania pozycji faktury). */
export function usePendingArticles(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'data-entry', 'product-drafts'],
    queryFn: () => api<PendingArticle[]>(`${path(storeId)}/product-drafts`),
    enabled,
  })
}

export type ProductLinkResponse = { id: string; code: string; product: DataEntryCatalogProduct }

/** Przypięcie kodu pozycji dostawcy do artykułu; tabela sama podmienia swoje wiersze. */
export function useLinkProduct(storeId: string) {
  return useMutation({
    mutationFn: (payload: { sellerNip: string; code: string; itm8: string }) =>
      api<ProductLinkResponse>(`${path(storeId)}/links`, { method: 'POST', json: payload }),
    meta: { invalidates: false },
  })
}

/** Odpięcie (znacznik): kolejne wczytanie faktury pokaże pozycję bez artykułu. */
export function useUnlinkProduct(storeId: string) {
  return useMutation({
    mutationFn: (linkId: string) => api<void>(`${path(storeId)}/links/${linkId}`, { method: 'DELETE' }),
    meta: { invalidates: false },
  })
}

export type SuggestionPayload = {
  invoiceId: string | null
  sellerNip: string | null
  sellerName: string | null
  examples: { invoiceName: string; catalogName: string; brand: string | null }[]
  items: {
    key: string
    ean: string | null
    invoiceName: string
    invoiceUnit: string | null
    /** Ilość i cena z faktury: AI rozpoznaje po nich, czy sztuka to puszka, czy wielopak. */
    quantity: number | null
    unitNet: number | null
  }[]
}

/** "Uzupełnij z AI": nazwa, marka, nomenklatura, rodzaj sprzedaży i waga nowych artykułów. */
export function useSuggest(storeId: string) {
  return useMutation({
    mutationFn: (payload: SuggestionPayload) =>
      api<SuggestionResponse>(`${path(storeId)}/suggestions`, { method: 'POST', json: payload }),
    meta: { invalidates: false },
  })
}

/** Tabela do pliku XML faktury; numer, data i NIP w pliku idą z faktury KSeF `invoiceId`. */
export type ExportPayload = {
  invoiceId: string | null
  invoiceNumber: string | null
  sellerName: string | null
  /** Bez faktury z KSeF: NIP i data z dokumentu wczytanego z pliku XML. */
  sellerNip: string | null
  issueDate: string | null
  /** Dostawca z listy sklepu wybrany zamiast sprzedawcy z dokumentu. */
  supplierId: string | null
  rows: {
    suggestionId: string | null
    ean: string | null
    quantity: number | null
    unitNet: number | null
    invoiceUnit: string | null
    name: string
    brand: string | null
    vatPercent: number | null
    salePrice: number | null
    cadencierPrice: number | null
    subfamilyCode: string | null
    unit: string
    netContent: number
    status: SuggestionStatus | null
    known: boolean
  }[]
}

/**
 * Nowe i zmienione artykuły do pliku CADBEZP (.xls) dla programu sklepu, zapisywanego razem z plikiem XML. Dostawca
 * i numer tylko do nazwy pliku; {@code purchasePrice} to cena zakupu netto sztuki sprzedaży.
 */
/** Artykuły z kartoteki ze zmienioną w tabeli ceną sprzedaży do pliku CTRLPRIX (dostawca jak w pliku XML). */
export type PriceControlPayload = {
  supplierId: string | null
  sellerNip: string | null
  invoiceNumber: string | null
  rows: { ean: string; salePrice: number }[]
}

const priceControlKey = (storeId: string) => ['stores', storeId, 'data-entry', 'price-control-files'] as const
const priceControlCountKey = (storeId: string) => ['stores', storeId, 'data-entry', 'price-control-pending'] as const

/** Niewgrane zmiany cen sklepu (wszystkie) i ostatnie wgrane. */
export function usePriceControlFiles(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: priceControlKey(storeId),
    queryFn: () => fetchPriceControlFiles(storeId),
    enabled,
  })
}

export const fetchPriceControlFiles = (storeId: string) =>
  api<PriceControlFiles>(`${path(storeId)}/price-control-files`)

/** Liczba niewgranych zmian cen (licznik w menu i baner); od razu po wiadomości `price-control`. */
export function usePriceControlPendingCount(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: priceControlCountKey(storeId),
    queryFn: () => api<{ count: number }>(`${path(storeId)}/price-control-files/pending-count`),
    enabled,
    refetchInterval: livePoll(5 * 60_000),
    staleTime: BACKGROUND_STALE,
    meta: BACKGROUND,
    select: (data) => data.count,
  })
}

/** Lista po zmianie (odpowiedź serwera) i nowy licznik; reszty aplikacji to nie dotyczy. */
export function applyPriceControlFiles(queryClient: QueryClient, storeId: string, files: PriceControlFiles) {
  queryClient.setQueryData(priceControlKey(storeId), files)
  queryClient.setQueryData(priceControlCountKey(storeId), { count: files.pending.length })
}

/** Zmiany cen widziane w folderze z końcówką .TraiteN (program sklepu je wczytał). */
export const sendPriceControlSeen = (storeId: string, files: { id: string; processedCount: number }[]) =>
  api<PriceControlFiles>(`${path(storeId)}/price-control-files/seen`, { method: 'POST', json: { files } })

export type PriceControlAction = 'mark-loaded' | 'unmark-loaded' | 'delete' | 'restore'

/** Ręczne oznaczenie wgrania, jego cofnięcie, usunięcie z listy (znacznik) i przywrócenie. */
export function usePriceControlChange(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ id, action }: { id: string; action: PriceControlAction }) => {
      const base = `${path(storeId)}/price-control-files/${id}`
      if (action === 'mark-loaded') return api<PriceControlFiles>(`${base}/loaded`, { method: 'PUT' })
      if (action === 'unmark-loaded') return api<PriceControlFiles>(`${base}/loaded`, { method: 'DELETE' })
      if (action === 'delete') return api<PriceControlFiles>(base, { method: 'DELETE' })
      return api<PriceControlFiles>(`${base}/restore`, { method: 'POST' })
    },
    onSuccess: (files) => applyPriceControlFiles(queryClient, storeId, files),
    meta: { invalidates: false },
  })
}

export type ProductFilePayload = {
  supplierId: string | null
  sellerNip: string | null
  sellerName: string | null
  invoiceNumber: string | null
  rows: {
    ean: string | null
    name: string
    brand: string | null
    unit: string
    netContent: number
    purchasePrice: number | null
    vatPercent: number | null
    salePrice: number | null
    subfamilyCode: string | null
    supplierCode: string | null
    cn: string | null
    /** Sztuk w kartonie (PAK z dostawy z bazy) do Opak.Bazy i Zamówienia minimalnego; bez niego 1. */
    pack?: number | null
  }[]
}

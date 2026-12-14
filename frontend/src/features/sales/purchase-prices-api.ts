import { keepPreviousData, useInfiniteQuery, useQuery } from '@tanstack/react-query'

import { reportsKey } from '@/features/sales/api'
import type { DateRange } from '@/features/sales/periods'
import { api, fetchNamedFile } from '@/lib/api'
import type {
  PurchasePriceCadencier,
  PurchasePriceComparison,
  PurchasePriceLinkTarget,
  PurchasePriceSort,
  PurchasePriceSuppliers,
  PurchasePriceView,
} from '@/lib/types'

/** `api()` sam dokłada `/api`. */
const path = (storeId: string) => `/stores/${storeId}/reports/purchase-prices`

/** Wierszy na stronę: kolejne dociągają się przy przewijaniu. */
const PAGE_SIZE = 100

export type PurchasePriceQuery = {
  range: DateRange
  /** Puste = wszystkie sklepy użytkownika. */
  stores: string[]
  query: string
  nomenclatures: string[]
  view: PurchasePriceView
  /** Sklep widoku `ONLY`: towary kupione tylko w nim. */
  onlyStore: string | null
  cadencier: PurchasePriceCadencier
  suppliers: PurchasePriceSuppliers
  sort: PurchasePriceSort
}

function params(query: Pick<PurchasePriceQuery, 'range' | 'stores'>) {
  const result = new URLSearchParams({ from: query.range.from, to: query.range.to })
  query.stores.forEach((store) => result.append('stores', store))
  return result
}

/**
 * Porównanie cen zakupu stronami po {@link PAGE_SIZE} wierszy. Przyjęcia sklepów czekają na serwerze kilka minut, więc
 * kolejne strony, wyszukiwanie i filtry nie liczą wszystkiego od nowa.
 */
export function usePurchasePrices(storeId: string, query: PurchasePriceQuery, enabled: boolean) {
  return useInfiniteQuery({
    queryKey: [...reportsKey(storeId), 'purchase-prices', query],
    queryFn: ({ pageParam }) => {
      const search = params(query)
      if (query.query.trim()) search.set('query', query.query.trim())
      query.nomenclatures.forEach((code) => search.append('nomenclatures', code))
      search.set('view', query.view)
      if (query.view === 'ONLY' && query.onlyStore) search.set('onlyStore', query.onlyStore)
      search.set('cadencier', query.cadencier)
      search.set('suppliers', query.suppliers)
      search.set('sort', query.sort)
      search.set('offset', String(pageParam))
      search.set('limit', String(PAGE_SIZE))
      return api<PurchasePriceComparison>(`${path(storeId)}?${search}`)
    },
    initialPageParam: 0,
    getNextPageParam: (last) => (last.hasMore ? last.offset + last.rows.length : undefined),
    placeholderData: keepPreviousData,
    staleTime: 5 * 60_000,
    enabled,
  })
}

/** Artykuły innych sklepów raportu do połączenia z artykułem sklepu `sourceStore`; pobierane po otwarciu okna. */
export function usePurchasePriceLinkCandidates(
  storeId: string,
  query: Pick<PurchasePriceQuery, 'range' | 'stores'>,
  source: { storeId: string; itm8: string } | null,
) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'purchase-prices', 'link-candidates', query.range, query.stores, source],
    queryFn: () => {
      const search = params(query)
      search.set('sourceStore', source!.storeId)
      search.set('itm8', source!.itm8)
      return api<PurchasePriceLinkTarget[]>(`${path(storeId)}/link-candidates?${search}`)
    },
    enabled: source != null,
  })
}

/** Bon dostawy albo faktura KSeF przyjęcia sklepu z raportu. */
export const purchasePriceFilePath = (
  storeId: string,
  documentStoreId: string,
  documentId: string,
  kind: 'delivery-note' | 'invoice',
) => `${path(storeId)}/stores/${documentStoreId}/documents/${documentId}/${kind}`

/**
 * Otwiera PDF z API w nowej karcie. Kartę otwieramy od razu po kliknięciu (inaczej przeglądarka zablokuje okno
 * otwarte po pobraniu), a PDF wstawiamy, gdy przyjdzie.
 */
export async function openPdfInTab(filePath: string) {
  const tab = window.open('', '_blank')
  try {
    const { blob } = await fetchNamedFile(filePath)
    const url = URL.createObjectURL(new Blob([blob], { type: 'application/pdf' }))
    if (tab) tab.location.href = url
    else window.location.assign(url)
    setTimeout(() => URL.revokeObjectURL(url), 60_000)
  } catch (error) {
    tab?.close()
    throw error
  }
}

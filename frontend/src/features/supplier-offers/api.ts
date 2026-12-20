import { keepPreviousData, useInfiniteQuery, useMutation, useQuery } from '@tanstack/react-query'

import { api, downloadFile, downloadPostedFile } from '@/lib/api'
import type { OfferCartItem } from '@/store/offerCartSlice'

/** Ostatnia oferta hurtowni i to, co zmieniła w katalogu; `partial`: plik dużo krótszy niż zwykle. */
export type SupplierOfferSummary = {
  id: string
  senderId: string
  senderName: string | null
  offeredAt: string
  lineCount: number
  newCount: number | null
  deactivatedCount: number | null
  priceChangedCount: number | null
  partial: boolean
}

/** Hurtownia z listy: pełny adres nadawcy albo domena z małpą. */
export type OfferSender = {
  id: string
  address: string
  name: string
  lastOfferAt: string | null
  receivedToday: boolean
}

/** Nadawca spoza listy, który w ostatnich 30 dniach przysłał plik .txt. */
export type UnknownOfferSender = {
  address: string
  name: string | null
  mails: number
  lastSubject: string | null
  lastSentAt: string
}

export type OfferSettings = { baseDiscountPercent: number; dealPercent: number }

export type SupplierOfferList = {
  inboxConfigured: boolean
  offers: SupplierOfferSummary[]
  senders: OfferSender[]
  unknownSenders: UnknownOfferSender[]
  settings: OfferSettings
}

export type OfferPrice = {
  id: number
  senderId: string
  senderName: string
  supplierCode: string | null
  unit: string | null
  netPrice: number | null
  packSize: number | null
  salePriceGross: number | null
  previousNetPrice: number | null
  priceChangedAt: string | null
  /** Cena za sztukę; `pieces`: za tyle sztuk jest `netPrice` (puste: cena za kilogram). */
  piecePrice: number | null
  pieces: number | null
}

/** Zakup za sztukę netto; bez daty = cena z kartoteki. */
export type OfferPurchase = {
  storeNumber: string
  own: boolean
  supplierName: string | null
  date: string | null
  price: number
  quantity: number | null
  base: boolean
}

export type OfferStoreView = {
  storeId: string
  storeNumber: string
  storeName: string
  accessible: boolean
  itm8: string
  name: string | null
  stock: number | null
  weekly: number | null
  inStockDays: number | null
  salePrice: number | null
  marginPercent: number | null
}

export type OfferItem = {
  key: string
  name: string
  ean: string | null
  vatRate: number | null
  deposit: boolean
  subfamilyCode: string | null
  subfamilyByAi: boolean
  /** Od najtańszej. */
  offers: OfferPrice[]
  /** Tyle sztuk ma nasz artykuł (wielopak); ceny, stany i rotacja są już przeliczone na sztuki. */
  pieces: number
  article: {
    itm8: string
    name: string | null
    stock: number | null
    weekly: number | null
    inStockDays: number | null
    salePrice: number | null
    marginPercent: number | null
  } | null
  cadencier: boolean
  basePrice: number | null
  baseDifference: number | null
  reference: OfferPurchase | null
  difference: number | null
  deal: boolean
  suspicious: boolean
  marginPercent: number | null
  potential: { storeNumber: string; weekly: number; inStockDays: number | null } | null
  purchases: OfferPurchase[]
  stores: OfferStoreView[]
  photoChecked: boolean
  photoUrl: string | null
  photoThumbnailUrl: string | null
  /** Zapasowe źródło zdjęcia; puste = portal Grupy Muszkieterów. */
  photoSource: 'OPEN_FOOD_FACTS' | null
}

export type OfferItemPage = {
  items: OfferItem[]
  total: number
  deals: number
  hiddenCadencier: number
  hasMore: boolean
  photosPending: boolean
}

export type OfferSort =
  'ROTATION' | 'NAME' | 'NET_PRICE' | 'LAST_PRICE' | 'DIFFERENCE' | 'STOCK' | 'SALE_PRICE' | 'MARGIN'

export type OfferItemFilter = {
  query: string
  nomenclatures: string[]
  senders: string[]
  cadencier: 'HIDE' | 'ALL' | 'ONLY'
  known: 'ALL' | 'KNOWN' | 'NEW'
  deals: 'ALL' | 'ONLY' | 'WITHOUT'
  sort: OfferSort
  descending: boolean
}

export type OfferCartLine = {
  id: number
  senderId: string
  senderName: string
  available: boolean
  name: string
  ean: string | null
  supplierCode: string | null
  unit: string | null
  packSize: number | null
  vatRate: number | null
  netPrice: number | null
}

export type OfferOrderSummary = {
  id: string
  senderId: string
  senderName: string
  orderedAt: string
  orderedByName: string | null
  lineCount: number
  netTotal: number
  grossTotal: number
}

export type OfferOrderLine = {
  position: number
  name: string
  ean: string | null
  supplierCode: string | null
  unit: string | null
  quantity: number
  packSize: number | null
  netPrice: number
  vatRate: number | null
  itm8: string | null
  stock: number | null
  deliveredOn: string | null
  deliveredQuantity: number | null
  soldQuantity: number | null
  soldGross: number | null
  soldMargin: number | null
  soldPercent: number | null
}

export type OfferOrder = {
  order: OfferOrderSummary
  lines: OfferOrderLine[]
  deliveredLines: number
  soldGross: number
  soldMargin: number
}

const base = (storeId: string) => `/stores/${storeId}/supplier-offers`
const key = (storeId: string) => ['stores', storeId, 'supplier-offers'] as const

export function useSupplierOffers(storeId: string) {
  return useQuery({ queryKey: key(storeId), queryFn: () => api<SupplierOfferList>(base(storeId)) })
}

/** Towary hurtowni po stronie. Dopóki zdjęcia sprawdzają się w tle, pyta ponownie, ale tylko na początku listy. */
export function useOfferItems(storeId: string, filter: OfferItemFilter) {
  return useInfiniteQuery({
    queryKey: [...key(storeId), 'items', filter],
    queryFn: ({ pageParam }) => {
      const params = new URLSearchParams({
        cadencier: filter.cadencier,
        known: filter.known,
        deals: filter.deals,
        sort: filter.sort,
        descending: String(filter.descending),
        page: String(pageParam),
      })
      if (filter.query) params.set('query', filter.query)
      for (const code of filter.nomenclatures) params.append('nomenclatures', code)
      for (const sender of filter.senders) params.append('senders', sender)
      return api<OfferItemPage>(`${base(storeId)}/items?${params}`)
    },
    initialPageParam: 0,
    getNextPageParam: (last, pages) => (last.hasMore ? pages.length : undefined),
    placeholderData: keepPreviousData,
    refetchInterval: ({ state }) => {
      const pages = state.data?.pages ?? []
      return pages.length <= 2 && pages.some((page) => page.photosPending) ? 5000 : false
    },
  })
}

/** Nazwy i dzisiejsze ceny towarów z koszyka; zmiana samej ilości nie pyta serwera. */
export function useOfferCart(storeId: string, items: OfferCartItem[]) {
  const ids = items.map((item) => item.id).sort((a, b) => a - b)
  return useQuery({
    queryKey: [...key(storeId), 'cart', ids],
    queryFn: () => api<OfferCartLine[]>(`${base(storeId)}/cart`, { method: 'POST', json: { items } }),
    enabled: items.length > 0,
    placeholderData: keepPreviousData,
  })
}

export function useOfferCartFile(storeId: string) {
  return useMutation({
    mutationFn: (items: OfferCartItem[]) => downloadPostedFile(`${base(storeId)}/cart/xlsx`, { items }),
    meta: { invalidates: false },
  })
}

export function useConfirmOfferOrder(storeId: string) {
  return useMutation({
    mutationFn: (items: OfferCartItem[]) =>
      api<OfferOrderSummary[]>(`${base(storeId)}/orders`, { method: 'POST', json: { items } }),
  })
}

export function useOfferOrders(storeId: string) {
  return useQuery({
    queryKey: [...key(storeId), 'orders'],
    queryFn: () => api<OfferOrderSummary[]>(`${base(storeId)}/orders`),
  })
}

export function useOfferOrder(storeId: string, orderId: string) {
  return useQuery({
    queryKey: [...key(storeId), 'orders', orderId],
    queryFn: () => api<OfferOrder>(`${base(storeId)}/orders/${orderId}`),
  })
}

export function useOfferOrderFile(storeId: string) {
  return useMutation({
    mutationFn: (orderId: string) => downloadFile(`${base(storeId)}/orders/${orderId}/xlsx`),
    meta: { invalidates: false },
  })
}

export function useDeleteOfferOrders(storeId: string) {
  return useMutation({
    mutationFn: (ids: string[]) =>
      Promise.all(ids.map((id) => api(`${base(storeId)}/orders/${id}`, { method: 'DELETE' }))),
  })
}

export function useRestoreOfferOrder(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api(`${base(storeId)}/orders/${id}/restore`, { method: 'POST' }),
  })
}

export function useSaveOfferSettings(storeId: string) {
  return useMutation({
    mutationFn: (values: OfferSettings) =>
      api<OfferSettings>(`${base(storeId)}/settings`, { method: 'PUT', json: values }),
  })
}

/** Wymuszone odświeżenie: nowe maile i ponowne przejrzenie tych, których nic nie przyjęło. */
export function useFetchOfferMail(storeId: string) {
  return useMutation({
    mutationFn: () =>
      api<{ fetched: number; handled: number; retried: number }>(`${base(storeId)}/fetch`, { method: 'POST' }),
  })
}

export function useAddOfferSender(storeId: string) {
  return useMutation({
    mutationFn: (values: { address: string; name: string }) =>
      api<OfferSender>(`${base(storeId)}/senders`, { method: 'POST', json: values }),
  })
}

export function useDeleteOfferSender(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api(`${base(storeId)}/senders/${id}`, { method: 'DELETE' }),
  })
}

export function useRestoreOfferSender(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api<OfferSender>(`${base(storeId)}/senders/${id}/restore`, { method: 'POST' }),
  })
}

import { useMutation, useQuery } from '@tanstack/react-query'

import { api } from '@/lib/api'

export type SupplierOfferSummary = {
  id: string
  fileName: string
  senderName: string | null
  senderEmail: string | null
  offeredAt: string
  lineCount: number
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

export type SupplierOfferList = {
  inboxConfigured: boolean
  offers: SupplierOfferSummary[]
  senders: OfferSender[]
  unknownSenders: UnknownOfferSender[]
}

export type OfferCatalogArticle = {
  itm8: string
  name: string
  purchasePrice: number | null
  salePrice: number | null
  stock: number | null
  inLastReport: boolean
}

export type SupplierOfferLine = {
  position: number
  name: string
  ean: string | null
  supplierCode: string | null
  vatRate: number | null
  unit: string | null
  netPrice: number | null
  packSize: number | null
  salePriceGross: number | null
  deposit: boolean
  article: OfferCatalogArticle | null
  photoChecked: boolean
  photoUrl: string | null
  photoThumbnailUrl: string | null
}

export type SupplierOffer = {
  offer: SupplierOfferSummary
  lines: SupplierOfferLine[]
  photosPending: boolean
}

const base = (storeId: string) => `/stores/${storeId}/supplier-offers`

export function useSupplierOffers(storeId: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'supplier-offers'],
    queryFn: () => api<SupplierOfferList>(base(storeId)),
  })
}

/** Oferta z pozycjami; dopóki zdjęcia sprawdzają się w tle, pyta ponownie co 4 s. */
export function useSupplierOffer(storeId: string, offerId: string | null) {
  return useQuery({
    queryKey: ['stores', storeId, 'supplier-offers', offerId],
    queryFn: () => api<SupplierOffer>(`${base(storeId)}/${offerId}`),
    enabled: !!offerId,
    refetchInterval: (query) => (query.state.data?.photosPending ? 4000 : false),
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

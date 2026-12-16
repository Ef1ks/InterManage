import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api } from '@/lib/api'
import type { Leaflet, LeafletLabelCheck, LeafletMatch, LeafletSummary } from '@/lib/types'

const path = (storeId: string) => `/stores/${storeId}/leaflets`
const listKey = (storeId: string) => ['stores', storeId, 'leaflets'] as const

/** 60 ostatnich gazetek (bez zastąpionych), od najnowszego numeru: starą gazetkę wgrywa się też do raportów. */
export function useLeaflets(storeId: string) {
  return useQuery({
    queryKey: listKey(storeId),
    queryFn: () => api<LeafletSummary[]>(path(storeId)),
  })
}

/**
 * Gazetka z pozycjami i artykułami z kartoteki (przypięte ręcznie, potem po EAN-ie z gazetki) oraz zapamiętanymi
 * wynikami porównania nazw. Otwarcie nie pyta AI: robi to tylko `useCheckLeafletNames`.
 */
export function useLeaflet(storeId: string, id: string | null) {
  return useQuery({
    queryKey: [...listKey(storeId), id],
    queryFn: () => api<Leaflet>(`${path(storeId)}/${id}`),
    enabled: id !== null,
    staleTime: 60_000,
    retry: false,
  })
}

/**
 * Porównanie nazw z gazetki z kartoteką przez AI, tylko na kliknięcie. Serwer pyta o pozycje do opracowania bez
 * zapamiętanego wyniku i oddaje całą gazetkę; `nameCheckError` = części nie sprawdzono, kolejne kliknięcie dokończy resztę.
 */
export function useCheckLeafletNames(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (id: string) => api<Leaflet>(`${path(storeId)}/${id}/name-check`, { method: 'POST' }),
    meta: { invalidates: false },
    onSuccess: (leaflet) => queryClient.setQueryData<Leaflet>([...listKey(storeId), leaflet.id], leaflet),
  })
}

const freshKey = (storeId: string) => [...listKey(storeId), 'fresh'] as const

/**
 * Nowe gazetki z portalu (plik „UTRZYMYWANIE CEN” wczytany przez agenta sklepu), których nikt z edytujących jeszcze nie
 * otworzył: licznik w menu. Odświeża je wiadomość na żywo `leaflet` (use-live-events), więc bez odpytywania.
 */
export function useFreshLeaflets(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: freshKey(storeId),
    queryFn: () => api<LeafletSummary[]>(`${path(storeId)}/fresh`),
    enabled: enabled && storeId !== '',
    staleTime: 5 * 60_000,
  })
}

/** Otwarcie nowej gazetki z portalu przez edytującego: przestaje być nowa w sklepie (licznik i lista bez niej). */
export function useMarkLeafletSeen(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (id: string) => api<void>(`${path(storeId)}/${id}/seen`, { method: 'POST' }),
    // Bez unieważniania wszystkiego: otwarta gazetka (ponad tysiąc pozycji) nie pobiera się od nowa.
    meta: { invalidates: false },
    onSuccess: (_, id) => {
      queryClient.setQueryData<LeafletSummary[]>(freshKey(storeId), (fresh) => fresh?.filter((item) => item.id !== id))
      queryClient.setQueryData<LeafletSummary[]>(listKey(storeId), (list) =>
        list?.map((item) => (item.id === id ? { ...item, fresh: false } : item)),
      )
    },
  })
}

export const MIN_LABEL_QUERY = 3

/** Jaką etykietę ma artykuł i od kiedy do kiedy obowiązuje, po EAN-ie, nazwie, marce albo ITM8. */
export function useLeafletLabelCheck(storeId: string, query: string) {
  return useQuery({
    queryKey: [...listKey(storeId), 'label-check', query],
    queryFn: () => api<LeafletLabelCheck>(`${path(storeId)}/label-check?query=${encodeURIComponent(query)}`),
    enabled: query.length >= MIN_LABEL_QUERY,
    staleTime: 60_000,
    retry: false,
  })
}

/** Wgranie pliku gazetki; ta sama gazetka (rok i tydzień) wgrana ponownie zastępuje poprzednią. */
export function useUploadLeaflet(storeId: string) {
  return useMutation({
    mutationFn: (file: File) => {
      const formData = new FormData()
      formData.append('file', file)
      return api<Leaflet>(path(storeId), { method: 'POST', formData })
    },
  })
}

const eanKey = (ean: string) => ean.replace(/\D/g, '').replace(/^0+/, '')

/**
 * Przypięcie artykułu do EAN-u z gazetki, jego usunięcie (wraca przypięcie sprzed podmiany) i przywrócenie. Wynik
 * podmienia artykuł we wszystkich pozycjach otwartej gazetki z tym EAN-em, bez ponownego wczytywania gazetki.
 */
export function useLeafletLink(storeId: string, leafletId: string | null) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (
      action:
        | { type: 'link'; ean: string; itm8: string }
        | { type: 'unlink'; linkId: string }
        | { type: 'restore'; linkId: string },
    ) => {
      const base = `${path(storeId)}/links`
      if (action.type === 'link')
        return api<LeafletMatch>(base, { method: 'PUT', json: { ean: action.ean, itm8: action.itm8 } })
      if (action.type === 'unlink') return api<LeafletMatch>(`${base}/${action.linkId}`, { method: 'DELETE' })
      return api<LeafletMatch>(`${base}/${action.linkId}/restore`, { method: 'POST' })
    },
    onSuccess: (match) =>
      queryClient.setQueryData<Leaflet>([...listKey(storeId), leafletId], (leaflet) =>
        leaflet
          ? {
              ...leaflet,
              lines: leaflet.lines.map((line) =>
                eanKey(line.ean) === match.ean
                  ? {
                      ...line,
                      product: match.product,
                      regularPrice: match.regularPrice,
                      linkId: match.linkId,
                      nameMatches: match.nameMatches,
                      nameCheckReason: match.nameCheckReason,
                    }
                  : line,
              ),
            }
          : leaflet,
      ),
    meta: { invalidates: false },
  })
}

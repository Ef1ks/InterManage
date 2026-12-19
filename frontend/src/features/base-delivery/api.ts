import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api } from '@/lib/api'
import type {
  BaseDelivery,
  BaseDeliveryRun,
  BaseDeliverySummary,
  BasePortalDocument,
  BaseReceiving,
  MeaOverview,
  TemporaryNote,
} from '@/lib/types'

const path = (storeId: string) => `/stores/${storeId}/base-deliveries`
const listKey = (storeId: string) => ['stores', storeId, 'base-deliveries'] as const
const meaKey = (storeId: string) => ['stores', storeId, 'mea-codes'] as const

/** 30 ostatnich wgranych dokumentów dostaw z bazy (bez zastąpionych), od najnowszej dostawy. */
export function useBaseDeliveries(storeId: string, enabled = true) {
  return useQuery({
    queryKey: listKey(storeId),
    queryFn: () => api<BaseDeliverySummary[]>(path(storeId)),
    enabled,
  })
}

export const unopenedKey = (storeId: string) => [...listKey(storeId), 'unopened'] as const

/** Bony pobrane w tle z portalu, których nikt jeszcze nie wczytał (odświeża je wiadomość na żywo). */
export function useUnopenedBaseDeliveries(storeId: string | undefined, enabled = true) {
  return useQuery({
    queryKey: unopenedKey(storeId ?? ''),
    queryFn: () => api<BaseDeliverySummary[]>(`${path(storeId!)}/unopened`),
    enabled: enabled && !!storeId,
    staleTime: 60_000,
  })
}

/** Bon wczytany do tabeli: pobrany w tle przestaje czekać. Bez unieważniania wszystkiego (to sam znacznik). */
export function useMarkBaseDeliveryOpened(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (id: string) => api<void>(`${path(storeId)}/${id}/opened`, { method: 'POST' }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: listKey(storeId), exact: true })
      void queryClient.invalidateQueries({ queryKey: unopenedKey(storeId) })
    },
    meta: { invalidates: false },
  })
}

/** Bon z liniami i artykułami z kartoteki (szukanymi po ITM8, potem po EAN-ie). */
export function useBaseDelivery(storeId: string, id: string | null) {
  return useQuery({
    queryKey: [...listKey(storeId), id],
    queryFn: () => api<BaseDelivery>(`${path(storeId)}/${id}`),
    enabled: id !== null,
    staleTime: 60_000,
    retry: false,
  })
}

/** Wgranie pliku .xls z bazy; ten sam bon wgrany ponownie zastępuje poprzedni. */
export function useUploadBaseDelivery(storeId: string) {
  return useMutation({
    mutationFn: (file: File) => {
      const formData = new FormData()
      formData.append('file', file)
      return api<BaseDelivery>(path(storeId), { method: 'POST', formData })
    },
  })
}

/** Bony z portalu Grupy Muszkieterów z ostatnich `days` dni (0 = dziś), od najnowszego. */
export function usePortalDeliveries(storeId: string, days: number, enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'base-deliveries-portal', days],
    queryFn: () => api<BasePortalDocument[]>(`${path(storeId)}/portal?days=${days}`),
    enabled,
    retry: false,
    staleTime: 60_000,
  })
}

/** Pobranie bonu z portalu i zapis jak wgranego pliku (ten sam bon ponownie zastępuje poprzedni). */
export function useDownloadPortalDelivery(storeId: string) {
  return useMutation({
    mutationFn: (number: string) =>
      api<BaseDelivery>(`${path(storeId)}/portal/${encodeURIComponent(number)}`, { method: 'POST' }),
  })
}

/** Odczyt „Tymczasowego bonu dostawy” z Mercalys do porównania z tabelą (niczego nie zapisuje). */
export function useReadTemporaryNote(storeId: string) {
  return useMutation({
    mutationFn: (file: File) => {
      const formData = new FormData()
      formData.append('file', file)
      return api<TemporaryNote>(`${path(storeId)}/temporary-notes`, { method: 'POST', formData })
    },
    meta: { invalidates: false },
  })
}

/** Wprowadzenie bonu do Mercalys: numery zamówień i tymczasowe bony dostawy z makra. */
export function useBaseReceiving(storeId: string, id: string | null) {
  return useQuery({
    queryKey: [...listKey(storeId), id, 'receiving'],
    queryFn: () => api<BaseReceiving>(`${path(storeId)}/${id}/receiving`),
    enabled: id !== null,
  })
}

/** Numer zamówienia wpisany ręcznie (dostawę wprowadził człowiek). */
export function useEnterBaseOrder(storeId: string, id: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (order: { supplierCode: string; orderNumber: string }) =>
      api<BaseReceiving>(`${path(storeId)}/${id}/receiving/order`, { method: 'PUT', json: order }),
    onSuccess: (data) => queryClient.setQueryData([...listKey(storeId), id, 'receiving'], data),
    meta: { invalidates: false },
  })
}

/** Przebieg „Wprowadź całą dostawę”; odświeżany co 3 s, dopóki makro pracuje. Brak przebiegu = {@code null}. */
export function useBaseDeliveryRun(storeId: string, id: string | null) {
  return useQuery({
    queryKey: [...listKey(storeId), id, 'run'],
    queryFn: async () => (await api<BaseDeliveryRun | undefined>(`${path(storeId)}/${id}/run`)) ?? null,
    enabled: id !== null,
    refetchInterval: (query) => (query.state.data?.status === 'RUNNING' ? 3_000 : false),
  })
}

export function useStartBaseDeliveryRun(storeId: string, id: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: () => api<BaseDeliveryRun>(`${path(storeId)}/${id}/run`, { method: 'POST' }),
    onSuccess: (data) => queryClient.setQueryData([...listKey(storeId), id, 'run'], data),
  })
}

/** Oznaczenie dostawy jako zakończonej (wprowadzonej poza makrem) i jego cofnięcie. */
export function useCompleteBaseDelivery(storeId: string) {
  return useMutation({
    mutationFn: ({ id, completed }: { id: string; completed: boolean }) =>
      api<BaseDeliverySummary>(`${path(storeId)}/${id}/completed`, { method: completed ? 'PUT' : 'DELETE' }),
  })
}

export const shortDatesPdfPath = (storeId: string, id: string) => `${path(storeId)}/${id}/short-dates/pdf`

export function useMeaOverview(storeId: string) {
  return useQuery({
    queryKey: meaKey(storeId),
    queryFn: () => api<MeaOverview>(`/stores/${storeId}/mea-codes`),
  })
}

/** Potwierdzenie wpisania kodów, jego cofnięcie (znacznik) i przywrócenie; każde zwraca cały przegląd. */
export function useMeaChange(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (
      action: { type: 'confirm'; codes: string[] } | { type: 'delete'; id: string } | { type: 'restore'; id: string },
    ) => {
      const base = `/stores/${storeId}/mea-codes/confirmations`
      if (action.type === 'confirm') return api<MeaOverview>(base, { method: 'POST', json: { codes: action.codes } })
      if (action.type === 'delete') return api<MeaOverview>(`${base}/${action.id}`, { method: 'DELETE' })
      return api<MeaOverview>(`${base}/${action.id}/restore`, { method: 'POST' })
    },
    onSuccess: (overview) => queryClient.setQueryData(meaKey(storeId), overview),
    meta: { invalidates: false },
  })
}

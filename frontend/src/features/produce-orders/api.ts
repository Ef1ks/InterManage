import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query'

import { TOOL_ROUTES } from '@/features/tools/categories'
import { api } from '@/lib/api'
import { queryClient } from '@/lib/query-client'
import type {
  ProduceCalendar,
  ProduceCalendarRun,
  ProduceCategory,
  ProduceDeliveryDay,
  ProduceLeafletQuantities,
  ProduceLeaflets,
  ProduceOrderProposal,
  ProduceRecountCounted,
  ProduceRecountList,
  ProduceRecountReason,
} from '@/lib/types'

const base = TOOL_ROUTES.ORDERS.path

export const produceOrderPaths = {
  proposal: base,
  calendar: `${base}/kalendarz`,
  recount: `${base}/przeliczenie`,
  leaflets: `${base}/gazetki`,
}

const path = (storeId: string) => `/stores/${storeId}/produce-orders`
const key = (storeId: string) => ['stores', storeId, 'produce-orders']

export type ProduceOrderDates = { orderDate: string; deliveryDate: string; nextDeliveryDate: string }

export function useProduceProposal(storeId: string, dates: ProduceOrderDates, enabled: boolean) {
  return useQuery({
    queryKey: [...key(storeId), 'proposal', dates],
    queryFn: () => api<ProduceOrderProposal>(`${path(storeId)}/proposal?${new URLSearchParams(dates)}`),
    placeholderData: keepPreviousData,
    enabled,
  })
}

export function useChangeProduceOrderSettings(storeId: string) {
  return useMutation({
    mutationFn: (useStock: boolean) => api<void>(`${path(storeId)}/settings`, { method: 'PUT', json: { useStock } }),
    // Zmiana trwa do końca przeliczania, inaczej przełącznik wracałby na ten czas do starej wartości. Odświeżanie po
    // zmianie już ruszyło (lib/query-client), więc czekamy na nie, zamiast pytać drugi raz.
    onSuccess: () =>
      queryClient.invalidateQueries({ queryKey: [...key(storeId), 'proposal'] }, { cancelRefetch: false }),
  })
}

/** Podczas budowania odświeża się co 2 s, żeby było widać postęp. */
export function useProduceCalendar(storeId: string) {
  return useQuery({
    queryKey: [...key(storeId), 'calendar'],
    queryFn: () => api<ProduceCalendar>(`${path(storeId)}/calendar`),
    refetchInterval: (query) => (query.state.data?.run?.status === 'RUNNING' ? 2_000 : false),
  })
}

export function useBuildProduceCalendar(storeId: string) {
  return useMutation({
    mutationFn: () => api<ProduceCalendarRun>(`${path(storeId)}/calendar/build`, { method: 'POST' }),
  })
}

export type ProduceKindChange = {
  name: string
  category: ProduceCategory
  core: boolean
  monthDemand: number[]
  monthOrigins: string
  shelfLifeDays: number
  note: string
}

export function useUpdateProduceKind(storeId: string, kindId: string) {
  return useMutation({
    mutationFn: (change: ProduceKindChange) =>
      api<void>(`${path(storeId)}/calendar/kinds/${kindId}`, { method: 'PUT', json: change }),
  })
}

export function useDeleteProduceKind(storeId: string, kindId: string) {
  return useMutation({
    mutationFn: () => api<void>(`${path(storeId)}/calendar/kinds/${kindId}`, { method: 'DELETE' }),
  })
}

/** „Przywróć” z powiadomienia. Zwykłe wywołanie, nie hook: okno rodzaju jest już wtedy zamknięte. */
export async function restoreProduceKind(storeId: string, kindId: string) {
  await api<void>(`${path(storeId)}/calendar/kinds/${kindId}/restore`, { method: 'POST' })
  await queryClient.invalidateQueries({ queryKey: key(storeId) })
}

/** Przenosi nazwę artykułu do innego rodzaju; {@code null} = to nie warzywo ani owoc. */
export function useMoveProduceName(storeId: string) {
  return useMutation({
    mutationFn: (change: { nameKey: string; kindId: string | null }) =>
      api<void>(`${path(storeId)}/calendar/names`, { method: 'PUT', json: change }),
  })
}

export function useProduceLeaflets(storeId: string) {
  return useQuery({
    queryKey: [...key(storeId), 'leaflets'],
    queryFn: () => api<ProduceLeaflets>(`${path(storeId)}/leaflets`),
    // Pobieranie trwa kilka minut, a potem w tle czyta się każdy nowy plik.
    refetchInterval: (query) => (query.state.data && isLoadingForms(query.state.data) ? 10_000 : false),
  })
}

const READING_MS = 10 * 60_000

/** Agent pobiera formularze albo dopiero co je pobrał i jeszcze się czytają. */
export function isLoadingForms({ check, forms }: ProduceLeaflets) {
  return (
    check.running ||
    (forms.some((form) => !form.read) &&
      check.finishedAt != null &&
      Date.now() - new Date(check.finishedAt).getTime() < READING_MS)
  )
}

export function useLeafletQuantities(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: [...key(storeId), 'leaflets', 'quantities'],
    queryFn: () => api<ProduceLeafletQuantities>(`${path(storeId)}/leaflets/quantities`),
    enabled,
  })
}

export function useRefreshLeaflets(storeId: string) {
  return useMutation({
    mutationFn: () => api<void>(`${path(storeId)}/leaflets/refresh`, { method: 'POST' }),
  })
}

export function useDeliveryDays(storeId: string) {
  return useQuery({
    queryKey: [...key(storeId), 'delivery-days'],
    queryFn: () => api<{ exceptions: ProduceDeliveryDay[] }>(`${path(storeId)}/delivery-days`),
  })
}

export function useAddDeliveryDay(storeId: string) {
  return useMutation({
    mutationFn: (day: string) =>
      api<ProduceDeliveryDay>(`${path(storeId)}/delivery-days`, { method: 'POST', json: { day } }),
  })
}

export function useDeleteDeliveryDay(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api<void>(`${path(storeId)}/delivery-days/${id}`, { method: 'DELETE' }),
  })
}

/** „Przywróć” z powiadomienia, także po zamknięciu okna. */
export async function restoreDeliveryDay(storeId: string, id: string) {
  await api<void>(`${path(storeId)}/delivery-days/${id}/restore`, { method: 'POST' })
  await queryClient.invalidateQueries({ queryKey: key(storeId) })
}

/** `null` = artykuł z gazetki nie wpływa na propozycję. */
export function useChangeLeafletKind(storeId: string) {
  return useMutation({
    mutationFn: ({ lineId, kindId }: { lineId: string; kindId: string | null }) =>
      api<void>(`${path(storeId)}/leaflets/lines/${lineId}/kind`, { method: 'PUT', json: { kindId } }),
  })
}

export function useProduceRecount(storeId: string) {
  return useQuery({
    queryKey: [...key(storeId), 'recount'],
    queryFn: () => api<ProduceRecountList>(`${path(storeId)}/recount`),
  })
}

export type ProduceRecountInput = { itm8: string; quantity: number; reason: ProduceRecountReason | null }

/** Zapis przeliczenia wysyła od razu plik inwentaryzacji do programu sklepu. */
export function useCountProduce(storeId: string) {
  return useMutation({
    mutationFn: (input: ProduceRecountInput) =>
      api<ProduceRecountCounted>(`${path(storeId)}/recount`, { method: 'POST', json: input }),
  })
}

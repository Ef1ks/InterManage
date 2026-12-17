import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query'

import { TOOL_ROUTES } from '@/features/tools/categories'
import { api } from '@/lib/api'
import { queryClient } from '@/lib/query-client'
import type {
  ProduceCalendar,
  ProduceCalendarRun,
  ProduceCategory,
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

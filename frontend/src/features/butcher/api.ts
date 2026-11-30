import { useMutation, useQuery } from '@tanstack/react-query'

import { TOOL_ROUTES } from '@/features/tools/categories'
import { api } from '@/lib/api'
import type { ButcherCard, ButcherCardSummary, MeatSupplierNumber, RawBatch } from '@/lib/types'

const base = TOOL_ROUTES.BUTCHER_PRODUCTION.path

export const butcherPaths = {
  cards: base,
  batches: `${base}/partie`,
  create: `${base}/karta/nowa`,
  card: (id: string) => `${base}/karta/${id}`,
}

const butcherKey = (storeId: string) => ['stores', storeId, 'butcher'] as const
const path = (storeId: string) => `/stores/${storeId}/butcher`

export const formPdfPath = (storeId: string) => `${path(storeId)}/form/pdf`
export const registerPdfPath = (storeId: string, cardId: string) => `${path(storeId)}/cards/${cardId}/pdf`
export const transfersPdfPath = (storeId: string, cardId: string) => `${path(storeId)}/cards/${cardId}/transfers/pdf`

export type ButcherCardForm = {
  productionDate: string
  lines: { recipeId: string; quantity: number; chamberTemperature: number | null; coreTemperature: number | null }[]
}

export function useButcherCards(storeId: string, from: string, to: string) {
  return useQuery({
    queryKey: [...butcherKey(storeId), 'cards', from, to],
    queryFn: () => api<ButcherCardSummary[]>(`${path(storeId)}/cards?from=${from}&to=${to}`),
  })
}

export function useButcherCard(storeId: string, id: string | undefined) {
  return useQuery({
    queryKey: [...butcherKey(storeId), 'card', id],
    queryFn: () => api<ButcherCard>(`${path(storeId)}/cards/${id}`),
    enabled: id != null,
  })
}

export function useRawBatches(storeId: string) {
  return useQuery({
    queryKey: [...butcherKey(storeId), 'batches'],
    queryFn: () => api<RawBatch[]>(`${path(storeId)}/batches`),
  })
}

export function useButcherCardMutations(storeId: string) {
  const p = path(storeId)
  return {
    save: useMutation({
      mutationFn: ({ id, form }: { id?: string; form: ButcherCardForm }) =>
        api<ButcherCard>(id ? `${p}/cards/${id}` : `${p}/cards`, { method: id ? 'PUT' : 'POST', json: form }),
    }),
    remove: useMutation({
      mutationFn: (id: string) => api(`${p}/cards/${id}`, { method: 'DELETE' }),
    }),
    restore: useMutation({
      mutationFn: (id: string) => api<ButcherCard>(`${p}/cards/${id}/restore`, { method: 'POST' }),
    }),
  }
}

/** Własne numery dostawców surowca w numerze partii (zapisane w Zakupie mięsa). */
export function useSupplierNumbers(storeId: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'meat', 'supplier-numbers'],
    queryFn: () => api<MeatSupplierNumber[]>(`/stores/${storeId}/meat-deliveries/supplier-numbers`),
  })
}

export function useSetSupplierNumber(storeId: string) {
  return useMutation({
    mutationFn: ({ supplierId, number }: { supplierId: string; number: number }) =>
      api<MeatSupplierNumber[]>(`/stores/${storeId}/meat-deliveries/supplier-numbers/${supplierId}`, {
        method: 'PUT',
        json: { number },
      }),
  })
}

/** Kod wyrobu na formularzu (W i 4 cyfry), ten sam co na serwerze. */
export const recipeCode = (cardCode: number) => `W${String(cardCode).padStart(4, '0')}`

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api, printFile } from '@/lib/api'

/*
 * Mapa sklepu 2D i daty ważności partii. Moduł włącza w sklepie tylko właściciel; wyłączony daje 403, a `me` nie ma
 * wtedy uprawnienia SHELF_MAP (patrz `inStore`), więc menu i strony same znikają.
 */

export type MapElementKind = 'AISLE' | 'ZONE' | 'RACK' | 'PALLET' | 'SPLIT_PALLET'
export type Risk = 'HIGH_RISK' | 'MEDIUM_RISK' | 'LIKELY_SOLD'
export type BatchStatus = 'ACTIVE' | 'DISCOUNTED' | 'DEPLETED' | 'EXPIRED' | 'WRITTEN_OFF'
export type BatchSource = 'BASE_DELIVERY' | 'COLLECTOR' | 'WEB'
export type BatchAction = 'DEPLETED' | 'DISCOUNTED' | 'WRITTEN_OFF' | 'ADJUST' | 'CONFIRM'

export type ShelfSummary = {
  id: string
  /** Kod do naklejenia na półkę (P + 6 cyfr). */
  code: string | null
  position: number
  productCount: number
  alertCount: number
  worstRisk: Risk | null
}

/** Element mapy w centymetrach: lewy górny róg przed obrotem, długość (x) i szerokość (y), obrót wokół środka. */
export type MapElement = {
  id: string
  kind: MapElementKind
  name: string
  x: number
  y: number
  length: number
  width: number
  rotation: number
  shelfCount: number
  color: string | null
  aisleId: string | null
  segmentId: string | null
  routeOrder: number
}

/** Element z serwera: kod regału (R + 6 cyfr, nowy element dostaje go przy zapisie) i półki. */
export type MapElementView = MapElement & { code: string | null; shelves: ShelfSummary[] }

export type AisleSegment = { id: string; aisleId: string; name: string; position: number }

export type ShelfMap = { elements: MapElementView[]; segments: AisleSegment[]; removedAt: string | null }

export type ShelfItem = {
  id: string
  shelfId: string
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  subfamilyCode: string | null
  subfamilyName: string | null
  stock: number | null
  openBatches: number
  nearestExpiry: string | null
  /** Najgorszy alert partii w oknie alertu (krótki termin); bez alertu null. */
  risk: Risk | null
}

export type ShelfProducts = {
  shelfId: string
  elementId: string
  elementName: string
  position: number
  items: ShelfItem[]
}

export type ProductsChange = { ids: string[]; skipped: number }

/** Artykuł stojący już na półce: wpis (do przeniesienia) i miejsce. */
export type Placement = { productId: string; itm8: string; location: ShelfLocation }

export type ShelfLocation = {
  shelfId: string
  elementId: string
  aisleId: string | null
  segmentId: string | null
  label: string
}

export type Batch = {
  id: string
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  subfamilyCode: string | null
  stock: number | null
  expiryDate: string
  daysLeft: number
  initialQty: number
  currentQty: number
  legacyQty: number | null
  status: BatchStatus
  source: BatchSource
  confirmed: boolean
  salesFrom: string
  sold: number
  score: number | null
  risk: Risk | null
  inAlert: boolean
  expired: boolean
  alertDays: number
  location: ShelfLocation | null
  createdAt: string
}

export type BatchList = { today: string; lastSaleDate: string | null; items: Batch[] }

export type BatchCheck = {
  itm8: string
  name: string | null
  oldestExpiry: string | null
  askLegacy: boolean
  alertDays: number
  open: Batch[]
}

export type CreatedBatch = { batch: Batch; shorterThanShelf: boolean; oldestExpiry: string | null }

export type BatchMovement = {
  id: string
  deltaQty: number
  reason: string
  statusBefore: BatchStatus | null
  statusAfter: BatchStatus
  note: string | null
  userName: string | null
  collectorName: string | null
  revertedId: string | null
  createdAt: string
}

export type AlertRule = {
  id: string
  code: string | null
  itm8: string | null
  name: string | null
  alertDays: number
  askLegacy: boolean
}

export type AlertRules = { defaultDays: number; rules: AlertRule[] }

export type ShelfRound = {
  id: string
  collectorId: string
  collectorName: string | null
  name: string
  parts: string[]
  createdAt: string
  createdBy: string | null
  downloadedAt: string | null
  finishedAt: string | null
  cancelledAt: string | null
}

export type RoundLine = { batch: Batch; location: string; order: number }

export type CollectorOption = { id: string; name: string }

export const shelfKey = (storeId: string) => ['stores', storeId, 'shelf-map'] as const
const base = (storeId: string) => `/stores/${storeId}/shelf-map`

// --- Przełącznik ---

export function useShelfFeature(storeId: string, enabled = true) {
  return useQuery({
    queryKey: [...shelfKey(storeId), 'feature'],
    queryFn: () => api<{ enabled: boolean; enabledAt: string | null }>(`${base(storeId)}/feature`),
    enabled,
  })
}

export function useSetShelfFeature(storeId: string) {
  return useMutation({
    mutationFn: (enabled: boolean) =>
      api<{ enabled: boolean; enabledAt: string | null }>(`${base(storeId)}/feature`, {
        method: 'PUT',
        json: { enabled },
      }),
  })
}

// --- Mapa ---

export function useShelfMap(storeId: string) {
  return useQuery({
    queryKey: [...shelfKey(storeId), 'map'],
    queryFn: () => api<ShelfMap>(base(storeId)),
  })
}

export function useSaveShelfMap(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    meta: { invalidates: false },
    mutationFn: (input: { elements: MapElement[]; segments: AisleSegment[] }) =>
      api<ShelfMap>(base(storeId), { method: 'PUT', json: input }),
    onSuccess: (map) => {
      queryClient.setQueryData([...shelfKey(storeId), 'map'], map)
      void queryClient.invalidateQueries({ queryKey: shelfKey(storeId) })
    },
  })
}

export function useRestoreShelfMap(storeId: string) {
  return useMutation({
    mutationFn: (at: string) => api<ShelfMap>(`${base(storeId)}/restore`, { method: 'POST', json: { at } }),
  })
}

// --- Produkty na półkach ---

export function useShelfProducts(storeId: string, shelfId: string | null) {
  return useQuery({
    queryKey: [...shelfKey(storeId), 'shelf', shelfId],
    queryFn: () => api<ShelfProducts>(`${base(storeId)}/shelves/${shelfId}/products`),
    enabled: shelfId !== null,
  })
}

export function useShelfProductActions(storeId: string) {
  const remove = useMutation({
    mutationFn: (ids: string[]) =>
      api<ProductsChange>(`${base(storeId)}/shelf-products/remove`, { method: 'POST', json: { ids } }),
  })
  const restore = useMutation({
    mutationFn: (ids: string[]) =>
      api<ProductsChange>(`${base(storeId)}/shelf-products/restore`, { method: 'POST', json: { ids } }),
  })
  const move = useMutation({
    mutationFn: (input: { ids: string[]; shelfId: string }) =>
      api<ProductsChange>(`${base(storeId)}/shelf-products/move`, { method: 'POST', json: input }),
  })
  const add = useMutation({
    mutationFn: (input: { shelfId: string; itm8: string }) =>
      api<ProductsChange>(`${base(storeId)}/shelves/${input.shelfId}/products`, {
        method: 'POST',
        json: { itm8: input.itm8 },
      }),
  })
  const addMany = useMutation({
    mutationFn: (input: { shelfId: string; itm8s: string[] }) =>
      api<ProductsChange>(`${base(storeId)}/shelves/${input.shelfId}/products/batch`, {
        method: 'POST',
        json: { itm8s: input.itm8s },
      }),
  })
  const fromNomenclatures = useMutation({
    mutationFn: (input: { shelfId: string; codes: string[] }) =>
      api<ProductsChange>(`${base(storeId)}/shelves/${input.shelfId}/products/from-nomenclatures`, {
        method: 'POST',
        json: { codes: input.codes },
      }),
  })
  return { remove, restore, move, add, addMany, fromNomenclatures }
}

/**
 * Zamiana miejscami dwóch regałów / palet (towar jedzie z nimi) i zawartości dwóch półek. Cofnięcie = ta sama
 * zamiana jeszcze raz.
 */
export function useSwapActions(storeId: string) {
  const queryClient = useQueryClient()
  const elements = useMutation({
    meta: { invalidates: false },
    mutationFn: (input: { first: string; second: string }) =>
      api<ShelfMap>(`${base(storeId)}/elements/swap`, { method: 'POST', json: input }),
    onSuccess: (map) => {
      queryClient.setQueryData([...shelfKey(storeId), 'map'], map)
      void queryClient.invalidateQueries({ queryKey: shelfKey(storeId) })
    },
  })
  const shelves = useMutation({
    mutationFn: (input: { first: string; second: string }) =>
      api<{ toSecond: number; toFirst: number }>(`${base(storeId)}/shelves/swap`, { method: 'POST', json: input }),
  })
  return { elements, shelves }
}

/** Gdzie w sklepie stoją już wskazane artykuły (wyszukiwarka półki). */
export function usePlacements(storeId: string, itm8s: string[]) {
  const unique = [...new Set(itm8s)].slice(0, 2000)
  return useQuery({
    queryKey: [...shelfKey(storeId), 'placements', unique],
    // Razem z listą sprawdzonych, żeby nowo doczytane artykuły nie mignęły na górze, zanim wiadomo, gdzie stoją.
    queryFn: async () => ({
      checked: unique,
      items: await api<Placement[]>(`${base(storeId)}/placements`, { method: 'POST', json: { itm8s: unique } }),
    }),
    enabled: unique.length > 0,
    placeholderData: (previous) => previous,
  })
}

/** Wydruk regału: schemat półek (od góry) i co stoi na każdej, z krótkimi terminami. */
export function printRack(storeId: string, elementId: string) {
  return printFile(`${base(storeId)}/elements/${elementId}/pdf`)
}

/**
 * Etykiety z kodami do naklejenia: wskazane regały, palety albo alejki, bez nich wszystkie. Bez {@code shelves} tylko
 * regały (z opisem numeracji półek) i palety jednotowarowe, z nim też każda półka i część palety.
 */
export function printShelfLabels(storeId: string, elementIds: string[] = [], shelves = false) {
  const params = new URLSearchParams()
  elementIds.forEach((id) => params.append('elementIds', id))
  if (shelves) params.set('shelves', 'true')
  const query = params.toString()
  return printFile(`${base(storeId)}/labels/pdf${query ? `?${query}` : ''}`)
}

export function useClearShelf(storeId: string) {
  return useMutation({
    mutationFn: (shelfId: string) =>
      api<ProductsChange>(`${base(storeId)}/shelves/${shelfId}/clear`, { method: 'POST' }),
  })
}

export function useProductLocations(storeId: string, itm8: string | null) {
  return useQuery({
    queryKey: [...shelfKey(storeId), 'locations', itm8],
    queryFn: () => api<ShelfLocation[]>(`${base(storeId)}/locations?${new URLSearchParams({ itm8: itm8 ?? '' })}`),
    enabled: itm8 !== null,
  })
}

// --- Partie ---

export function useBatches(storeId: string, closed = false) {
  return useQuery({
    queryKey: [...shelfKey(storeId), 'batches', closed],
    queryFn: () => api<BatchList>(`${base(storeId)}/batches${closed ? '?closed=true' : ''}`),
  })
}

export function useBatchCheck(storeId: string, itm8: string | null) {
  return useQuery({
    queryKey: [...shelfKey(storeId), 'check', itm8],
    queryFn: () => api<BatchCheck>(`${base(storeId)}/batches/check?${new URLSearchParams({ itm8: itm8 ?? '' })}`),
    enabled: itm8 !== null,
  })
}

export function useBatchActions(storeId: string) {
  const create = useMutation({
    mutationFn: (input: { itm8: string; expiryDate: string; quantity: number; legacyQty: number | null }) =>
      api<CreatedBatch>(`${base(storeId)}/batches`, { method: 'POST', json: input }),
  })
  const act = useMutation({
    mutationFn: (input: { id: string; action: BatchAction; quantity?: number; expiryDate?: string }) =>
      api<Batch>(`${base(storeId)}/batches/${input.id}/actions`, {
        method: 'POST',
        json: { action: input.action, quantity: input.quantity, expiryDate: input.expiryDate },
      }),
  })
  const revert = useMutation({
    mutationFn: (id: string) => api<Batch>(`${base(storeId)}/batches/${id}/revert`, { method: 'POST' }),
  })
  return { create, act, revert }
}

export function useBatchMovements(storeId: string, id: string | null) {
  return useQuery({
    queryKey: [...shelfKey(storeId), 'movements', id],
    queryFn: () => api<BatchMovement[]>(`${base(storeId)}/batches/${id}/movements`),
    enabled: id !== null,
  })
}

// --- Dni alertu ---

export function useAlertRules(storeId: string, enabled = true) {
  return useQuery({
    queryKey: [...shelfKey(storeId), 'rules'],
    queryFn: () => api<AlertRules>(`${base(storeId)}/alert-rules`),
    enabled,
  })
}

export function useAlertRuleActions(storeId: string) {
  const setDefault = useMutation({
    mutationFn: (days: number) =>
      api<AlertRules>(`${base(storeId)}/alert-rules/default`, { method: 'PUT', json: { days } }),
  })
  const add = useMutation({
    mutationFn: (input: { code?: string; itm8?: string; alertDays: number; askLegacy: boolean }) =>
      api<AlertRules>(`${base(storeId)}/alert-rules`, { method: 'POST', json: input }),
  })
  const remove = useMutation({
    mutationFn: (id: string) => api<AlertRules>(`${base(storeId)}/alert-rules/${id}`, { method: 'DELETE' }),
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<AlertRules>(`${base(storeId)}/alert-rules/${id}/restore`, { method: 'POST' }),
  })
  return { setDefault, add, remove, restore }
}

// --- Obchody ---

export function useRoundCollectors(storeId: string) {
  return useQuery({
    queryKey: [...shelfKey(storeId), 'collectors'],
    queryFn: () => api<CollectorOption[]>(`${base(storeId)}/collectors`),
  })
}

export function useRounds(storeId: string) {
  return useQuery({
    queryKey: [...shelfKey(storeId), 'rounds'],
    queryFn: () => api<ShelfRound[]>(`${base(storeId)}/rounds`),
    refetchInterval: 60_000,
  })
}

export function useRoundLines(storeId: string, id: string | null) {
  return useQuery({
    queryKey: [...shelfKey(storeId), 'round-lines', id],
    queryFn: () => api<RoundLine[]>(`${base(storeId)}/rounds/${id}/lines`),
    enabled: id !== null,
  })
}

export function useRoundActions(storeId: string) {
  const create = useMutation({
    mutationFn: (input: { collectorId: string; parts: { aisleId: string; segmentId: string | null }[] }) =>
      api<ShelfRound>(`${base(storeId)}/rounds`, { method: 'POST', json: input }),
  })
  const cancel = useMutation({
    mutationFn: (id: string) => api<ShelfRound>(`${base(storeId)}/rounds/${id}`, { method: 'DELETE' }),
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<ShelfRound>(`${base(storeId)}/rounds/${id}/restore`, { method: 'POST' }),
  })
  return { create, cancel, restore }
}

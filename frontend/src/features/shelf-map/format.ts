import { toast } from 'sonner'

import { ApiError } from '@/lib/api'

import type { BatchSource, BatchStatus, MapElementKind, Risk } from './api'

export const KIND_LABELS: Record<MapElementKind, string> = {
  AISLE: 'Alejka',
  ZONE: 'Strefa',
  RACK: 'Regał',
  PALLET: 'Paleta',
  SPLIT_PALLET: 'Paleta dzielona',
}

/** Kto stoi na półkach (regał, palety). */
export function holdsProducts(kind: MapElementKind) {
  return kind === 'RACK' || kind === 'PALLET' || kind === 'SPLIT_PALLET'
}

export function shelfLabel(kind: MapElementKind, position: number) {
  if (kind === 'PALLET') return 'paleta'
  return kind === 'SPLIT_PALLET' ? `część ${position}` : `półka ${position}`
}

export const RISK_LABELS: Record<Risk, string> = {
  HIGH_RISK: 'Leży na półce',
  MEDIUM_RISK: 'Do sprawdzenia',
  LIKELY_SOLD: 'Prawdopodobnie zeszło',
}

/** Mocne kolory stanu (czytelne na sali i na wydruku ekranu). */
export const RISK_STYLES: Record<Risk, string> = {
  HIGH_RISK: 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-50',
  MEDIUM_RISK: 'bg-amber-200 text-amber-950 dark:bg-amber-800/70 dark:text-amber-50',
  LIKELY_SOLD: 'bg-zinc-200 text-zinc-800 dark:bg-zinc-700 dark:text-zinc-100',
}

/** Wypełnienie elementu na mapie według najgorszego alertu jego półek. */
export const RISK_FILL: Record<Risk, string> = {
  HIGH_RISK: 'fill-red-300 dark:fill-red-800',
  MEDIUM_RISK: 'fill-amber-300 dark:fill-amber-700',
  LIKELY_SOLD: 'fill-zinc-300 dark:fill-zinc-600',
}

export const STATUS_LABELS: Record<BatchStatus, string> = {
  ACTIVE: 'Na półce',
  DISCOUNTED: 'Przeceniona',
  DEPLETED: 'Zeszła',
  EXPIRED: 'Po dacie',
  WRITTEN_OFF: 'Strata',
}

export const SOURCE_LABELS: Record<BatchSource, string> = {
  BASE_DELIVERY: 'Dostawa z bazy',
  COLLECTOR: 'Kolektor',
  WEB: 'Przeglądarka',
}

export const MOVEMENT_LABELS: Record<string, string> = {
  DELIVERY: 'Wyłożenie / dostawa',
  MANUAL_AUDIT: 'Korekta ilości',
  DISCOUNT_APPLIED: 'Przeceniono',
  WASTE: 'Strata',
  CLOSED_EMPTY: 'Brak na półce',
  CONFIRMED: 'Potwierdzono',
  REVERTED: 'Cofnięto',
}

const dayFormat = new Intl.DateTimeFormat('pl-PL', { day: '2-digit', month: '2-digit', year: 'numeric' })
const dateTimeFormat = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'short', timeStyle: 'short' })
export const qtyFormat = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 3 })
export const scoreFormat = new Intl.NumberFormat('pl-PL', { minimumFractionDigits: 2, maximumFractionDigits: 2 })

export function formatDay(iso: string) {
  return dayFormat.format(new Date(`${iso}T12:00:00`))
}

export function formatDateTime(iso: string) {
  return dateTimeFormat.format(new Date(iso))
}

/** „dziś”, „jutro”, „za 5 dni”, „2 dni po dacie”. */
export function daysLeftLabel(days: number) {
  if (days === 0) return 'dziś'
  if (days === 1) return 'jutro'
  if (days === -1) return 'wczoraj'
  if (days < 0) return `${-days} ${-days === 1 ? 'dzień' : 'dni'} po dacie`
  return `za ${days} dni`
}

export function showError(error: unknown) {
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')
}

import { formatMoney, formatQuantity } from '@/features/documents/format'

export const signedQuantity = (value: number) => (value > 0 ? '+' : '') + formatQuantity(value)
export const signedMoney = (value: number) => (value > 0 ? '+' : '') + formatMoney(value)

/** Brak na czerwono, nadwyżka na niebiesko, zero bez koloru; znak przy liczbie mówi to samo bez koloru. */
export const differenceTone = (value: number) =>
  value < 0 ? 'text-red-700 dark:text-red-300' : value > 0 ? 'text-blue-700 dark:text-blue-300' : ''

import type { PermissionModule } from '@/lib/types'

/** Moduły, których Zarządzanie otwiera jakieś ustawienie sklepu (każde widać tylko z jego modułem). */
export const STORE_SETTINGS_MODULES: PermissionModule[] = [
  'REPORT_PERIOD_SUMMARY',
  'REPORT_RECEIPTS',
  'REPORT_BASE_PURCHASES',
  'DATA_ENTRY',
  'DOCUMENTS',
  'DELI_ORDERS',
  'MEAT_PURCHASES',
  'SHELF_MAP',
]

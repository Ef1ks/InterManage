import { useQuery } from '@tanstack/react-query'
import {
  ArrowRightLeftIcon,
  BeefIcon,
  BookUserIcon,
  BoxesIcon,
  UtensilsIcon,
  CalendarDaysIcon,
  ChartColumnIcon,
  ClipboardCheckIcon,
  ClipboardListIcon,
  FileSpreadsheetIcon,
  FileTextIcon,
  HamIcon,
  IdCardIcon,
  MailOpenIcon,
  MapIcon,
  ReceiptTextIcon,
  ScrollTextIcon,
  SheetIcon,
  PackageCheckIcon,
  ShoppingCartIcon,
  SparklesIcon,
  TimerIcon,
  UserCogIcon,
  TrophyIcon,
  UsersIcon,
  WalletIcon,
  type LucideIcon,
} from 'lucide-react'

import { api } from '@/lib/api'
import type { PermissionCategory, PermissionCategoryInfo } from '@/lib/types'

/**
 * Ścieżki i ikony narzędzi po stronie frontu (pozostałe moduły mają adres w menu). Nazwy i opisy przychodzą z backendu
 * (PermissionCategory.java) - nowe narzędzie wymaga wpisu w obu miejscach.
 */
export const TOOL_ROUTES = {
  SALES: { path: '/raporty', icon: ChartColumnIcon },
  INVENTORY: { path: '/magazyn', icon: BoxesIcon },
  ORDERS: { path: '/zamowienia', icon: ShoppingCartIcon },
  STAFF: { path: '/pracownicy', icon: UsersIcon },
  IMPORTS: { path: '/import', icon: FileSpreadsheetIcon },
  DELI_ORDERS: { path: '/zamowienie-garmazu', icon: ClipboardListIcon },
  DOCUMENTS: { path: '/dokumenty', icon: FileTextIcon },
  DELI_PRICES: { path: '/kalkulator-garmazu', icon: UtensilsIcon },
  KSEF_INVOICES: { path: '/faktury-ksef', icon: ReceiptTextIcon },
  DATA_ENTRY: { path: '/wprowadzanie-danych', icon: SheetIcon },
  SUPPLIERS: { path: '/dostawcy', icon: BookUserIcon },
  MEAT_PURCHASES: { path: '/zakup-miesa', icon: BeefIcon },
  DELI_PRODUCTION: { path: '/karty-produkcji', icon: ClipboardCheckIcon },
  STAFF_RECORDS: { path: '/kadry', icon: IdCardIcon },
  STAFF_SCHEDULE: { path: '/grafik', icon: CalendarDaysIcon },
  STAFF_TIME: { path: '/czas-pracy', icon: TimerIcon },
  CASH_REPORT: { path: '/raport-kasowy', icon: WalletIcon },
  STORE_LOG: { path: '/dziennik-sklepu', icon: ScrollTextIcon },
  ACCOUNTS: { path: '/uzytkownicy', icon: UserCogIcon },
  DELIVERY_INTAKE: { path: '/nowe-dostawy', icon: PackageCheckIcon },
  STORE_RESULTS: { path: '/wyniki-sklepow', icon: TrophyIcon },
  SHELF_MAP: { path: '/mapa-sklepu', icon: MapIcon },
  BUTCHER_PRODUCTION: { path: '/karty-haccp', icon: HamIcon },
  SUPPLIER_OFFERS: { path: '/oferty-hurtowni', icon: MailOpenIcon },
  ASSISTANT: { path: '/asystent', icon: SparklesIcon },
  TRANSFERS: { path: '/zakupy/mm', icon: ArrowRightLeftIcon },
} satisfies Partial<Record<PermissionCategory, { path: string; icon: LucideIcon }>>

export type ToolCategory = keyof typeof TOOL_ROUTES

export type ToolInfo = { code: ToolCategory; label: string; description: string }

/** Raporty to dostęp do dowolnego z nich, więc nie ma ich w tabeli uprawnień. */
const REPORTS: ToolInfo = {
  code: 'SALES',
  label: 'Raporty',
  description: 'Sprzedaż, marża i straty, weryfikacja zakupów, promocje, braki i zerówki.',
}

/** Opis modułu kończy się tym, co daje Zarządzanie: to jest dla tabeli uprawnień, nie dla menu i kafelków. */
const withoutManagement = (description: string) => description.split(' Zarządzanie:')[0]

const toTools = (modules: PermissionCategoryInfo[]): ToolInfo[] => [
  REPORTS,
  ...modules.flatMap(({ code, label, description }) =>
    code in TOOL_ROUTES ? [{ code: code as ToolCategory, label, description: withoutManagement(description) }] : [],
  ),
]

const modulesQuery = {
  queryKey: ['permission-categories'],
  queryFn: () => api<PermissionCategoryInfo[]>('/permission-categories'),
  staleTime: Infinity,
}

/** Moduły do nadania w tabeli uprawnień, w kolejności kategorii. */
export function usePermissionCategories() {
  return useQuery(modulesQuery)
}

/** Narzędzia z własną stroną: nazwa i opis do menu, kafelków pulpitu i nagłówków. */
export function useTools() {
  return useQuery({ ...modulesQuery, select: toTools })
}

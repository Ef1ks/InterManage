import { createContext, useContext } from 'react'

import { pricePaths } from '@/features/deli-prices/format'
import { recipePaths } from '@/features/deli-recipes/api'
import type { PermissionCategory } from '@/lib/types'

/**
 * Receptury kuchni (kalkulator cen garmażu) i receptury wędzarni (receptury rzeźni z ich kalkulacjami) mają te same
 * opcje: odświeżenie cen, Excel, wrzucenie cen do tabeli, plik cen zakupu i podgląd sklepów zaprzyjaźnionych. Komponenty
 * kalkulatora biorą z tego kontekstu, na których kalkulacjach działają, ścieżki i uprawnienie.
 */
export type CalculationScope = {
  scope: 'KITCHEN' | 'SMOKEHOUSE'
  category: PermissionCategory
  title: string
  list: string
  partner: (storeId: string) => string
  /** Nazwa pliku Excela z cenami. */
  fileName: string
  /** Własna zakładka i zakładki po niej (przed sklepami zaprzyjaźnionymi). */
  ownTab: string
  extraTabs: { to: string; label: string }[]
}

export const KITCHEN_SCOPE: CalculationScope = {
  scope: 'KITCHEN',
  category: 'DELI_PRICES',
  title: 'Receptury kuchni',
  list: pricePaths.list,
  partner: pricePaths.partner,
  fileName: 'ceny-kuchni.xlsx',
  ownTab: 'Nasze kalkulacje',
  extraTabs: [],
}

export const SMOKEHOUSE_SCOPE: CalculationScope = {
  scope: 'SMOKEHOUSE',
  category: 'BUTCHER_PRODUCTION',
  title: 'Receptury wędzarni',
  list: recipePaths.list,
  partner: (id) => `${recipePaths.list}/sklep/${id}`,
  fileName: 'ceny-wedzarni.xlsx',
  ownTab: 'Gotowe wyroby',
  extraTabs: [{ to: recipePaths.ingredients, label: 'Składniki' }],
}

export const CalculationScopeContext = createContext<CalculationScope>(KITCHEN_SCOPE)

export const useCalculationScope = () => useContext(CalculationScopeContext)

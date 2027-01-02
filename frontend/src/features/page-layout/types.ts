/** Własna nazwa, opis i ikona oraz ukrycie; puste pole = domyślne z aplikacji. */
export type LayoutOverride = { label?: string; description?: string; icon?: string; hidden?: boolean }

export type LayoutSection = { title?: string; items: string[] }

/** Brak `sections` = domyślne moduły kategorii. `custom` = kategoria dodana przez właściciela. */
export type LayoutGroup = LayoutOverride & { key: string; custom?: boolean; sections?: LayoutSection[] }

/** Wygląd aplikacji w sklepie: tylko to, co odbiega od domyślnego układu z `components/layout/navigation`. */
export type LayoutContent = { groups: LayoutGroup[]; items: Record<string, LayoutOverride> }

export type PageLayouts = { stores: Record<string, string>; layouts: Record<string, LayoutContent> }

/** Zapis z historii; cofnąć da się go tylko w sklepach, w których dalej obowiązuje (`activeStores`). */
export type LayoutVersion = {
  id: string
  savedAt: string
  savedBy: string | null
  allStores: boolean
  undone: boolean
  stores: string[]
  activeStores: string[]
  content: LayoutContent
}

export const EMPTY_LAYOUT: LayoutContent = { groups: [], items: {} }

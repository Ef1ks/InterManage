import type { LinkItem } from '@/features/article-links/ArticleLinkDialog'
import { normalizeSearch } from '@/lib/search'

/** Rejony mięsa i drobiu: marką artykułu jest tam gatunek (WIEPRZOWE, WOLOWINA, KURCZAK). */
const MEAT_REGIONS = ['24', '46']

export const isMeat = (nomenclature: string | null | undefined) =>
  MEAT_REGIONS.some((region) => nomenclature?.startsWith(region))

/**
 * Klucze, po których marki dwóch sklepów są tą samą marką: pełna nazwa, a przy mięsie początek pierwszego słowa, bo
 * sklepy piszą gatunek różnie (WOLOWINA i WOŁOWE, WIEPRZOWE i WIEPRZOWINA). Bez nomenklatury ({@code null},
 * {@code undefined}) nie wiadomo, czy to mięso, więc są oba klucze; {@code ''} = nie mięso.
 */
export function brandKeys(brand: string | null | undefined, nomenclature: string | null | undefined): string[] {
  const name = normalizeSearch(brand ?? '').trim()
  // „0” to w kartotece brak marki.
  if (!name || name === '0') return []
  const species = `mieso:${name.slice(0, 4)}`
  if (nomenclature == null) return [species, name]
  return isMeat(nomenclature) ? [species] : [name]
}

export type BrandOption = { value: string; label: string; count: number; meat: boolean; same: boolean }

/** Marki artykułów do wyboru: najpierw marka łączonego artykułu ({@code same}), potem alfabetycznie. */
export function brandOptions(items: LinkItem[], sourceBrands: string[]): BrandOption[] {
  const options = new Map<string, { labels: Set<string>; count: number; meat: boolean }>()
  for (const item of items) {
    const meat = isMeat(item.nomenclature)
    const key = brandKeys(item.brand, item.nomenclature ?? '')[0]
    if (!key) continue
    const option = options.get(key) ?? { labels: new Set(), count: 0, meat }
    option.labels.add(item.brand!.trim())
    option.count += 1
    options.set(key, option)
  }
  return [...options]
    .map(([value, { labels, count, meat }]) => ({
      value,
      label: [...labels].join(', '),
      count,
      meat,
      same: sourceBrands.includes(value),
    }))
    .sort((a, b) => Number(b.same) - Number(a.same) || a.label.localeCompare(b.label, 'pl'))
}

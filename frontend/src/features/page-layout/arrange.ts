import type { LayoutContent, LayoutSection } from '@/features/page-layout/types'

export type DefaultGroup = { key: string; label: string; description: string; sections: LayoutSection[] }

export type ArrangedGroup = {
  key: string
  label: string
  description: string
  /** Klucz własnej ikony; brak = domyślna. */
  icon?: string
  hidden: boolean
  custom: boolean
  sections: LayoutSection[]
}

/**
 * Układ sklepu nałożony na domyślny. Nieznane klucze (moduł usunięty z aplikacji) są pomijane, a moduł, którego układ
 * jeszcze nie zna (nowy w aplikacji), trafia do swojej domyślnej kategorii i sekcji. Kategoria nieznana układowi stoi
 * na końcu.
 */
export function arrange(content: LayoutContent, defaults: DefaultGroup[]): ArrangedGroup[] {
  const known = new Set(defaults.flatMap((group) => group.sections.flatMap((section) => section.items)))
  const explicit = content.groups.some((group) => group.sections)
  const placed = new Set(content.groups.flatMap((group) => group.sections?.flatMap((section) => section.items) ?? []))
  const byKey = new Map(defaults.map((group) => [group.key, group]))
  const saved = content.groups.filter((group) => byKey.has(group.key) || group.custom)
  const savedKeys = new Set(saved.map((group) => group.key))
  const all = [...saved, ...defaults.filter((group) => !savedKeys.has(group.key)).map(({ key }) => ({ key }))]

  return all.map((own: LayoutContent['groups'][number]) => {
    const base = byKey.get(own.key)
    const missing = (base?.sections ?? [])
      .map((section) => ({ ...section, items: section.items.filter((item) => !explicit || !placed.has(item)) }))
      .filter((section) => section.items.length > 0)
    const sections = own.sections
      ? withMissing(
          own.sections.map((section) => ({ ...section, items: section.items.filter((item) => known.has(item)) })),
          missing,
        )
      : missing
    return {
      key: own.key,
      label: own.label ?? base?.label ?? 'Bez nazwy',
      description: own.description ?? base?.description ?? '',
      icon: own.icon,
      hidden: own.hidden === true && own.key !== ALWAYS_VISIBLE_GROUP,
      custom: !base,
      sections,
    }
  })
}

function withMissing(sections: LayoutSection[], missing: LayoutSection[]) {
  const result = [...sections]
  for (const section of missing) {
    const index = result.findIndex(({ title }) => title === section.title)
    const target = index === -1 ? result.length - 1 : index
    if (target === -1) result.push(section)
    else result[target] = { ...result[target], items: [...result[target].items, ...section.items] }
  }
  return result
}

/** Stąd właściciel wraca do zmiany wyglądu, więc tego nie da się ukryć. */
export const ALWAYS_VISIBLE_GROUP = 'settings'
export const ALWAYS_VISIBLE_ITEM = 'page-layout'

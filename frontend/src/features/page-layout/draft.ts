import { arrangeGroups } from '@/components/layout/navigation'
import type { LayoutContent, LayoutGroup, LayoutOverride, LayoutSection } from '@/features/page-layout/types'

/** Zmiany szkicu wyglądu: każda zwraca nowy układ, nic nie zapisuje. */

const OVERRIDE_KEYS = ['label', 'description', 'icon', 'hidden'] as const

/** Bez pustych pól: brak pola = wartość domyślna. */
function cleaned(own: LayoutOverride): LayoutOverride {
  const result: LayoutOverride = {}
  for (const key of OVERRIDE_KEYS) {
    if (own[key]) Object.assign(result, { [key]: own[key] })
  }
  return result
}

/** Wszystkie kategorie w kolejności; `explicit`: z wypisanymi modułami (po pierwszym przestawieniu czegokolwiek). */
function allGroups(content: LayoutContent, explicit = content.groups.some((group) => group.sections)): LayoutGroup[] {
  const saved = new Map(content.groups.map((group) => [group.key, group]))
  return arrangeGroups(content).map((group) => ({
    key: group.key,
    ...cleaned(saved.get(group.key) ?? {}),
    ...(group.custom && { custom: true }),
    ...(explicit && { sections: group.sections }),
  }))
}

/** Postać do porównania i zapisu: ten sam układ zapisany różnie daje to samo. */
export function normalized(content: LayoutContent): LayoutContent {
  const items = Object.entries(content.items)
    .map(([key, own]) => [key, cleaned(own)] as const)
    .filter(([, own]) => Object.keys(own).length > 0)
    .sort(([a], [b]) => a.localeCompare(b))
  return {
    groups: allGroups(content).map((group) => ({
      ...group,
      ...(group.sections && {
        sections: group.sections.map(({ title, items }) => ({ ...(title && { title }), items })),
      }),
    })),
    items: Object.fromEntries(items),
  }
}

export const sameLayout = (a: LayoutContent, b: LayoutContent) =>
  a === b || JSON.stringify(normalized(a)) === JSON.stringify(normalized(b))

export function orderGroups(content: LayoutContent, keys: string[]): LayoutContent {
  const groups = allGroups(content)
  return { ...content, groups: keys.flatMap((key) => groups.find((group) => group.key === key) ?? []) }
}

export function editGroup(content: LayoutContent, key: string, own: LayoutOverride): LayoutContent {
  return {
    ...content,
    groups: allGroups(content).map(({ custom, sections, ...group }) => ({
      ...(group.key === key ? { key, ...cleaned({ ...group, ...own }) } : group),
      ...(custom && { custom }),
      ...(sections && { sections }),
    })),
  }
}

export function editItem(content: LayoutContent, key: string, own: LayoutOverride): LayoutContent {
  return { ...content, items: { ...content.items, [key]: cleaned({ ...content.items[key], ...own }) } }
}

export function editSections(
  content: LayoutContent,
  groupKey: string,
  change: (sections: LayoutSection[]) => LayoutSection[],
): LayoutContent {
  return {
    ...content,
    groups: allGroups(content, true).map((group) =>
      group.key === groupKey ? { ...group, sections: change(group.sections ?? []) } : group,
    ),
  }
}

export type Place = { group: string; section: number; index: number }

/** Zdjęcie z jednej kategorii i wstawienie do drugiej w jednym kroku: moduł bez miejsca wróciłby do domyślnej. */
export function moveItem(content: LayoutContent, item: string, from: string, to: Place): LayoutContent {
  return {
    ...content,
    groups: allGroups(content, true).map((group) => {
      if (group.key !== from && group.key !== to.group) return group
      const sections = (group.sections ?? []).map((section) => ({
        ...section,
        items: section.items.filter((key) => key !== item),
      }))
      if (group.key !== to.group) return { ...group, sections }
      if (sections.length === 0) return { ...group, sections: [{ items: [item] }] }
      return {
        ...group,
        sections: sections.map((section, index) =>
          index === to.section ? { ...section, items: section.items.toSpliced(to.index, 0, item) } : section,
        ),
      }
    }),
  }
}

export function addGroup(content: LayoutContent, label: string): { content: LayoutContent; key: string } {
  const key = `wlasna-${crypto.randomUUID().slice(0, 8)}`
  return {
    key,
    content: { ...content, groups: [...allGroups(content, true), { key, label, custom: true, sections: [] }] },
  }
}

/** Moduły usuniętej kategorii wracają na swoje domyślne miejsca (robi to `arrange`). */
export function removeGroup(content: LayoutContent, key: string): LayoutContent {
  return { ...content, groups: allGroups(content, true).filter((group) => group.key !== key) }
}

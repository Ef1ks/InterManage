import type { SegmentOption } from '@/components/form'
import type { PermissionCategoryInfo, PermissionLevel, PermissionModule, Permissions } from '@/lib/types'

export type Access = 'NONE' | PermissionLevel
export type AccessMap = Partial<Record<PermissionModule, Access>>

const OPTIONS: SegmentOption<Access>[] = [
  { value: 'NONE', label: 'Brak' },
  { value: 'VIEW', label: 'Użytkowanie' },
  { value: 'EDIT', label: 'Zarządzanie' },
]

/** Poziomy do wyboru: moduł bez ustawień nie ma Zarządzania. */
export const accessOptions = (manageable: boolean, allowed: (access: Access) => boolean = () => true) =>
  OPTIONS.filter((option) => manageable || option.value !== 'EDIT').map((option) => ({
    ...option,
    disabled: !allowed(option.value),
  }))

export const accessOf = (map: AccessMap, module: PermissionModule): Access => map[module] ?? 'NONE'

/** Poziom kategorii ustawiony na module: najwyżej tyle, ile moduł ma i ile wolno nadać (`limit`). */
export function capAccess(module: PermissionCategoryInfo, access: Access, limit: Access): Access {
  if (access === 'NONE' || limit === 'NONE') return 'NONE'
  return access === 'EDIT' && limit === 'EDIT' && module.manageable ? 'EDIT' : 'VIEW'
}

/** Wspólny poziom kategorii albo null, gdy moduły mają różne. */
export function commonAccess(modules: PermissionCategoryInfo[], map: AccessMap): Access | null {
  const levels: Access[] = ['NONE', 'VIEW', 'EDIT']
  const fits = levels.filter((level) =>
    modules.every((module) => accessOf(map, module.code) === capAccess(module, level, 'EDIT')),
  )
  // Kategoria bez Zarządzania pasuje i do VIEW, i do EDIT: wtedy to Użytkowanie.
  return fits[0] ?? null
}

export const toPermissions = (map: AccessMap): Permissions =>
  Object.fromEntries(Object.entries(map).filter(([, access]) => access !== 'NONE')) as Permissions

export type ModuleGroup = { key: string; label: string; modules: PermissionCategoryInfo[] }

/** Moduły po kategoriach w kolejności z serwera. */
export function moduleGroups(modules: PermissionCategoryInfo[]): ModuleGroup[] {
  const groups = new Map<string, ModuleGroup>()
  for (const module of modules) {
    const group = groups.get(module.group) ?? { key: module.group, label: module.groupLabel, modules: [] }
    group.modules.push(module)
    groups.set(module.group, group)
  }
  return [...groups.values()]
}

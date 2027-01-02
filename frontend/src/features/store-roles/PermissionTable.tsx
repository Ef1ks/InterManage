import { useId, useMemo, useState } from 'react'
import { ChevronDownIcon } from 'lucide-react'

import { SegmentedField, TextField } from '@/components/form'
import {
  type Access,
  type AccessMap,
  accessOf,
  accessOptions,
  capAccess,
  commonAccess,
  moduleGroups,
  type ModuleGroup,
} from '@/features/store-roles/access'
import type { PermissionCategoryInfo, PermissionModule } from '@/lib/types'
import { cn } from '@/lib/utils'

type Props = {
  modules: PermissionCategoryInfo[]
  value: AccessMap
  onChange: (value: AccessMap) => void
  /** Najwyższy poziom, jaki ta osoba może nadać w module. */
  limit: (module: PermissionModule) => Access
}

/**
 * Uprawnienia rangi: kategorie z modułami. Przełącznik kategorii ustawia wszystkie jej moduły naraz, a po rozwinięciu
 * każdy osobno. Przy szukaniu otwarte są kategorie z pasującymi modułami.
 */
export function PermissionTable({ modules, value, onChange, limit }: Props) {
  const groups = useMemo(() => moduleGroups(modules), [modules])
  const [open, setOpen] = useState<ReadonlySet<string>>(new Set())
  const [query, setQuery] = useState('')
  const needle = query.trim().toLocaleLowerCase('pl')
  const visible = needle
    ? groups.flatMap((group) => {
        const found = group.label.toLocaleLowerCase('pl').includes(needle)
          ? group.modules
          : group.modules.filter((module) => module.label.toLocaleLowerCase('pl').includes(needle))
        return found.length > 0 ? [{ group, shown: found }] : []
      })
    : groups.map((group) => ({ group, shown: group.modules }))

  const toggle = (key: string) =>
    setOpen((current) => {
      const next = new Set(current)
      if (!next.delete(key)) next.add(key)
      return next
    })

  return (
    <div className="grid gap-3">
      <TextField
        label="Szukaj modułu"
        type="search"
        value={query}
        onChange={(event) => setQuery(event.target.value)}
        // Enter w szukaniu nie zapisuje rangi.
        onKeyDown={(event) => event.key === 'Enter' && event.preventDefault()}
      />
      {visible.length === 0 ? (
        <p className="rounded-xl border px-4 py-6 text-center text-sm text-muted-foreground">
          Nie ma modułu o takiej nazwie.
        </p>
      ) : (
        <div className="divide-y rounded-xl border">
          {visible.map(({ group, shown }) => (
            <GroupSection
              key={group.key}
              group={group}
              shown={shown}
              expanded={needle !== '' || open.has(group.key)}
              onToggle={() => toggle(group.key)}
              value={value}
              onChange={onChange}
              limit={limit}
            />
          ))}
        </div>
      )}
    </div>
  )
}

function GroupSection({
  group,
  shown,
  expanded,
  onToggle,
  value,
  onChange,
  limit,
}: Omit<Props, 'modules'> & {
  group: ModuleGroup
  shown: PermissionCategoryInfo[]
  expanded: boolean
  onToggle: () => void
}) {
  const panelId = useId()
  const granted = group.modules.filter((module) => accessOf(value, module.code) !== 'NONE').length
  const managed = group.modules.filter((module) => accessOf(value, module.code) === 'EDIT').length
  const pending = group.modules.some((module) => module.pending)
  const setAll = (access: Access) =>
    onChange({
      ...value,
      ...Object.fromEntries(
        group.modules.map((module) => [module.code, capAccess(module, access, limit(module.code))]),
      ),
    })

  return (
    <section>
      <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-2 px-3 py-2.5">
        <button
          type="button"
          aria-expanded={expanded}
          aria-controls={panelId}
          onClick={onToggle}
          className="-m-1 flex min-w-48 flex-1 items-center gap-2 rounded-lg p-1 text-left outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
        >
          <ChevronDownIcon
            aria-hidden
            className={cn(
              'size-4 shrink-0 text-muted-foreground transition-transform duration-150 ease-snappy',
              !expanded && '-rotate-90',
            )}
          />
          <span className="min-w-0">
            <span className="flex flex-wrap items-center gap-2 text-sm font-semibold">
              {group.label}
              {pending && <NewBadge />}
            </span>
            <span className="block text-xs text-muted-foreground tabular-nums">
              {granted === 0 ? 'Brak dostępu' : `${granted} z ${group.modules.length}`}
              {managed > 0 && `, zarządzanie: ${managed}`}
            </span>
          </span>
        </button>
        <SegmentedField
          label={`Cała kategoria: ${group.label}`}
          options={accessOptions(
            group.modules.some((module) => module.manageable),
            (access) =>
              access === 'NONE' ||
              group.modules.some(
                (module) => limit(module.code) === 'EDIT' || (access === 'VIEW' && limit(module.code) === 'VIEW'),
              ),
          )}
          // Różne poziomy modułów: żaden nie jest zaznaczony.
          value={commonAccess(group.modules, value) ?? ('' as Access)}
          onChange={setAll}
        />
      </div>
      {expanded && (
        <ul id={panelId} className="divide-y border-t bg-muted/40">
          {shown.map((module) => (
            <li
              key={module.code}
              className="flex flex-wrap items-center justify-between gap-x-3 gap-y-2 py-2.5 pr-3 pl-9"
            >
              <div className="min-w-48 flex-1">
                <div className="flex flex-wrap items-center gap-2 text-sm font-medium">
                  {module.label}
                  {module.pending && <NewBadge />}
                </div>
                <div className="text-xs text-muted-foreground">{module.description}</div>
              </div>
              <SegmentedField
                label={`Dostęp: ${module.label}`}
                options={accessOptions(
                  module.manageable,
                  (access) => access === 'NONE' || limit(module.code) === 'EDIT' || access === limit(module.code),
                )}
                value={accessOf(value, module.code)}
                onChange={(access) => onChange({ ...value, [module.code]: access })}
              />
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}

function NewBadge() {
  return (
    <span className="rounded-md bg-amber-300 px-1.5 py-0.5 text-xs font-semibold text-amber-950 dark:bg-amber-500 dark:text-amber-950">
      Nowy
    </span>
  )
}

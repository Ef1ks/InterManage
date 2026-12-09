import { Popover } from '@base-ui/react/popover'
import { ChevronDownIcon, ListFilterIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'

import { ACTION_TONES } from './ActionMenu'
import { activeFlagCount, FLAG_MODES, ROW_FLAGS, type RowFlag, type RowFlags } from './row-flags'

/**
 * Przycisk „Filtry” paska: przy każdym filtrze „Bez filtra” (domyślnie), „Pokaż” (tylko pasujące) albo „Ukryj”.
 * Liczba przy filtrze to pasujące artykuły w całej tabeli.
 */
export function RowFlagsFilter({
  flags,
  counts,
  onChange,
}: {
  flags: RowFlags
  counts: Record<RowFlag, number>
  onChange: (flags: RowFlags) => void
}) {
  const active = activeFlagCount(flags)
  return (
    <Popover.Root>
      <Popover.Trigger
        render={
          <Button
            variant="outline"
            className={cn(active > 0 && ACTION_TONES.warn)}
            title="Filtry wierszy: za mała marża, cadencier, promocja, stan poniżej zera"
          />
        }
      >
        <ListFilterIcon />
        <span className="min-w-0 truncate">
          Filtry
          {active > 0 && ` (${active})`}
          {counts.margin > 0 && !flags.margin && ` · za mała marża ${counts.margin}`}
        </span>
        <ChevronDownIcon className="ml-auto" />
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Positioner side="bottom" align="start" sideOffset={4} collisionPadding={12} className="z-50">
          <Popover.Popup className="w-[25rem] max-w-[calc(100vw-2rem)] rounded-xl glass-float p-2 text-sm text-popover-foreground outline-none">
            <div className="grid gap-1.5">
              {ROW_FLAGS.map(({ key, label, hint }) => (
                <div key={key} className="flex items-center gap-2" title={hint}>
                  <span className="min-w-0 flex-1 truncate">
                    {label}
                    <span className="ml-1.5 text-muted-foreground tabular-nums">{counts[key]}</span>
                  </span>
                  <div role="radiogroup" aria-label={label} className="flex shrink-0 rounded-lg bg-muted p-0.5">
                    {FLAG_MODES.map(({ mode, label: modeLabel }) => {
                      const checked = (flags[key] ?? null) === mode
                      return (
                        <button
                          key={modeLabel}
                          type="button"
                          role="radio"
                          aria-checked={checked}
                          onClick={() => onChange({ ...flags, [key]: mode ?? undefined })}
                          className={cn(
                            'rounded-md px-2 py-1 text-xs text-muted-foreground hover:text-foreground',
                            checked && 'bg-card font-medium text-foreground shadow-sm',
                            checked &&
                              mode === 'show' &&
                              'bg-amber-200 text-amber-950 dark:bg-amber-800 dark:text-amber-50',
                            checked &&
                              mode === 'hide' &&
                              'bg-zinc-300 text-zinc-950 dark:bg-zinc-600 dark:text-zinc-50',
                          )}
                        >
                          {modeLabel}
                        </button>
                      )
                    })}
                  </div>
                </div>
              ))}
            </div>
            {active > 0 && (
              <button
                type="button"
                onClick={() => onChange({})}
                className="mt-2 w-full rounded-lg px-2 py-1.5 text-left text-muted-foreground hover:bg-muted hover:text-foreground"
              >
                Wyłącz wszystkie filtry
              </button>
            )}
          </Popover.Popup>
        </Popover.Positioner>
      </Popover.Portal>
    </Popover.Root>
  )
}

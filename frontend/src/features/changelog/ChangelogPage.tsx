import { useMemo, useState } from 'react'

import { PageHeader } from '@/components/PageHeader'
import { Card } from '@/components/ui/card'
import { CHANGELOG, type ChangeArea, type ChangeKind } from '@/features/changelog/entries'
import { cn } from '@/lib/utils'

const KINDS: Record<ChangeKind, { label: string; className: string }> = {
  added: { label: 'Dodano', className: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100' },
  changed: { label: 'Zmieniono', className: 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100' },
  fixed: { label: 'Naprawiono', className: 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100' },
  removed: { label: 'Usunięto', className: 'bg-zinc-200 text-zinc-900 dark:bg-zinc-800 dark:text-zinc-100' },
}

const day = new Intl.DateTimeFormat('pl-PL', { day: 'numeric', month: 'long', year: 'numeric' })

/** Lista zmian całego retilo, od najnowszego wydania, z filtrem: aplikacja, telefon, programy w sklepie. */
export function ChangelogPage() {
  const [area, setArea] = useState<ChangeArea | null>(null)
  const areas = useMemo(
    () => [...new Set(CHANGELOG.flatMap((release) => release.changes.map((change) => change.area)))],
    [],
  )
  const releases = CHANGELOG.map((release) => ({
    ...release,
    changes: release.changes.filter((change) => area === null || change.area === area),
  })).filter((release) => release.changes.length > 0)

  return (
    <>
      <PageHeader
        title="Lista zmian"
        description="Co nowego w retilo: aplikacja, aplikacja na telefonie i programy na komputerach w sklepie."
      />

      {areas.length > 1 && (
        <div role="group" aria-label="Pokaż zmiany" className="mb-5 flex flex-wrap gap-2">
          <AreaChip active={area === null} onClick={() => setArea(null)}>
            Wszystko
          </AreaChip>
          {areas.map((name) => (
            <AreaChip key={name} active={area === name} onClick={() => setArea(name)}>
              {name}
            </AreaChip>
          ))}
        </div>
      )}

      <div className="grid max-w-3xl gap-4">
        {releases.map((release) => (
          <Card key={release.date} className="gap-4 p-5">
            <header className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
              <h2 className="text-lg font-semibold">
                <time dateTime={release.date}>{day.format(new Date(`${release.date}T12:00:00`))}</time>
              </h2>
              {release.title && <p className="text-sm text-muted-foreground">{release.title}</p>}
            </header>
            <ul className="grid gap-3">
              {release.changes.map((change, index) => (
                <li key={index} className="grid gap-1.5 text-sm leading-relaxed sm:grid-cols-[6.5rem_1fr] sm:gap-3">
                  <span
                    className={cn(
                      'h-fit w-fit rounded-md px-2 py-0.5 text-xs font-semibold',
                      KINDS[change.kind].className,
                    )}
                  >
                    {KINDS[change.kind].label}
                  </span>
                  <div className="min-w-0">
                    <p className="text-xs text-muted-foreground">
                      {[change.area, change.topic].filter(Boolean).join(' · ')}
                    </p>
                    <p className="text-pretty">{change.text}</p>
                  </div>
                </li>
              ))}
            </ul>
          </Card>
        ))}
      </div>
    </>
  )
}

function AreaChip({ active, onClick, children }: { active: boolean; onClick: () => void; children: string }) {
  return (
    <button
      type="button"
      aria-pressed={active}
      onClick={onClick}
      className={cn(
        'rounded-full border px-3 py-1 text-sm font-medium transition-colors',
        active ? 'border-primary bg-primary text-primary-foreground' : 'bg-card hover:bg-muted',
      )}
    >
      {children}
    </button>
  )
}

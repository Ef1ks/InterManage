import type { ReactNode } from 'react'

import { usePageName } from '@/components/page-names'
import { cn } from '@/lib/utils'

export function PageHeader({
  title,
  description,
  actions,
  actionsAtBottom,
  fixedName = false,
}: {
  title: string
  description?: ReactNode
  actions?: ReactNode
  /** Działania na wysokości opisu, nie tytułu. */
  actionsAtBottom?: boolean
  /** Nazwę tej strony podaje ona sama (np. kategoria nad otwartym raportem). */
  fixedName?: boolean
}) {
  const found = usePageName(title)
  const own = fixedName ? undefined : found
  // Strona podaje pod tytułem, czyje to dane: nazwa sklepu zostaje przed własnym opisem.
  const ownDescription =
    own?.description && own.store && typeof description === 'string' && description.includes(own.store)
      ? `${own.store} · ${own.description}`
      : own?.description
  return (
    <div className="mb-6 flex flex-wrap items-start justify-between gap-4">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight">{own?.label ?? title}</h1>
        {(ownDescription ?? description) && (
          <p className="mt-1 text-sm text-muted-foreground">{ownDescription ?? description}</p>
        )}
      </div>
      {actions && <div className={cn('flex gap-2', actionsAtBottom && 'self-end')}>{actions}</div>}
    </div>
  )
}

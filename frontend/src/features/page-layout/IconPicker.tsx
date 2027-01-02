import type { LucideIcon } from 'lucide-react'

import { LAYOUT_ICONS } from '@/features/page-layout/icons'
import { cn } from '@/lib/utils'

/** Wybór ikony z gotowej listy; pierwsza to domyślna. Radio, więc strzałki na klawiaturze zmieniają wybór. */
export function IconPicker({
  value,
  defaultIcon,
  onChange,
}: {
  value: string | undefined
  defaultIcon: LucideIcon
  onChange: (value: string | undefined) => void
}) {
  const options = [
    { key: undefined, label: 'Domyślna', icon: defaultIcon },
    ...Object.entries(LAYOUT_ICONS).map(([key, option]) => ({ key, ...option })),
  ]
  return (
    <fieldset>
      <legend className="mb-2 text-sm font-medium">Ikona</legend>
      <div className="grid max-h-40 grid-cols-[repeat(auto-fill,minmax(2.5rem,1fr))] gap-1 overflow-y-auto rounded-xl border p-1.5">
        {options.map(({ key, label, icon: Icon }) => (
          <label
            key={key ?? 'default'}
            title={label}
            className={cn(
              'flex h-10 cursor-pointer items-center justify-center rounded-lg text-muted-foreground transition-colors duration-150 hover:bg-muted hover:text-foreground',
              'has-checked:bg-primary has-checked:text-primary-foreground has-focus-visible:ring-3 has-focus-visible:ring-ring/50',
            )}
          >
            <input
              type="radio"
              name="layout-icon"
              className="sr-only"
              checked={value === key}
              onChange={() => onChange(key)}
            />
            <Icon aria-hidden className="size-5" />
            <span className="sr-only">{label}</span>
          </label>
        ))}
      </div>
    </fieldset>
  )
}

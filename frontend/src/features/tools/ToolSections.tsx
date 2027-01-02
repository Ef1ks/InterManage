import { ChevronRightIcon } from 'lucide-react'
import { Link } from 'react-router'

import type { NavItem } from '@/components/layout/navigation'
import { cn } from '@/lib/utils'

/** Kafelki modułów w sekcjach. {@code compact}: siatka bez pustych miejsc w ostatnim wierszu (dużo sekcji, Raporty). */
export function ToolSections({
  items,
  footer,
  compact,
}: {
  items: NavItem[]
  footer?: (item: NavItem) => string | undefined
  compact?: boolean
}) {
  return (
    <div className="space-y-8">
      {sections(items).map(({ title, items }) => {
        const layout = compact ? gridLayout(items.length) : { grid: 'xl:grid-cols-4', first: '' }
        return (
          <section key={title ?? 'all'}>
            {title && <h2 className="mb-3 text-base font-semibold">{title}</h2>}
            <div className={cn('grid gap-3 sm:grid-cols-2', layout.grid)}>
              {items.map((item, index) => (
                <ToolTile
                  key={item.key}
                  item={item}
                  footer={footer?.(item)}
                  className={index === 0 ? layout.first : undefined}
                />
              ))}
            </div>
          </section>
        )
      })}
    </div>
  )
}

/**
 * Siatka bez pustych miejsc w ostatnim wierszu: 4 kolumny, a gdy liczba kafelków się w nie nie dzieli,
 * 3 kolumny (6 kafelków = 2 pełne wiersze). Przy 5 pierwszy kafelek jest podwójny (2 + 1, potem 3).
 */
function gridLayout(count: number) {
  if (count % 4 === 0 || count < 3) return { grid: 'xl:grid-cols-4', first: '' }
  if (count % 3 === 0) return { grid: 'xl:grid-cols-3', first: '' }
  if (count === 5) return { grid: 'xl:grid-cols-3', first: 'sm:col-span-2' }
  return { grid: 'xl:grid-cols-4', first: '' }
}

/**
 * Narzędzia po sekcjach w kolejności pierwszego wystąpienia; grupa bez sekcji to jedna siatka bez nagłówka. Sekcja jest
 * zawsze jedna, nawet gdy jej narzędzia nie stoją w menu obok siebie: tytuł to klucz w React, a powtórzony klucz
 * zostawiał stare sekcje na stronie następnej grupy.
 */
function sections(items: NavItem[]) {
  const result: { title?: string; items: NavItem[] }[] = []
  for (const item of items) {
    const section = result.find(({ title }) => title === item.section)
    if (section) section.items.push(item)
    else result.push({ title: item.section, items: [item] })
  }
  return result
}

function ToolTile({ item, footer, className }: { item: NavItem; footer?: string; className?: string }) {
  return (
    <Link
      to={item.path}
      // data-slot="card": przy zdjęciu w tle kafelek jest szkłem jak karty (index.css), bez zdjęcia pełny.
      data-slot="card"
      className={cn(
        'group flex flex-col gap-3 rounded-xl border bg-(--card-surface) p-4 transition-[border-color,box-shadow] duration-150 outline-none',
        'hover:border-foreground/20 hover:shadow-[0_2px_8px_-2px_rgb(0_0_0/0.08)] focus-visible:ring-3 focus-visible:ring-ring/50',
        className,
      )}
    >
      <div className="flex items-start justify-between gap-3">
        <span className="flex size-10 items-center justify-center rounded-lg bg-muted text-foreground">
          <item.icon aria-hidden className="size-5" />
        </span>
        <span className="flex items-center gap-2">
          {item.badge}
          <ChevronRightIcon
            aria-hidden
            className="size-4 text-muted-foreground transition-transform duration-150 group-hover:translate-x-0.5"
          />
        </span>
      </div>
      <div className="min-w-0">
        <h3 className="font-semibold">{item.label}</h3>
        <p className="mt-0.5 text-sm text-muted-foreground">{item.description}</p>
      </div>
      {footer && <p className="mt-auto text-sm text-muted-foreground tabular-nums">{footer}</p>}
    </Link>
  )
}

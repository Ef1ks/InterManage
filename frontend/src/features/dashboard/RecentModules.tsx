import { Link } from 'react-router'

import { useNavGroups } from '@/components/layout/navigation'
import { useRecentModules } from '@/features/dashboard/recent-modules'
import type { Me } from '@/lib/types'

const SHOWN = 4

/** Cztery ostatnio otwierane moduły, do których ta osoba ma dostęp w bieżącym sklepie. */
export function RecentModules({ me }: { me: Me }) {
  const items = useNavGroups(me).flatMap((group) => group.items)
  const recent = useRecentModules(me.id)
    .flatMap((key) => items.find((item) => item.key === key) ?? [])
    .slice(0, SHOWN)
  if (recent.length === 0) return null

  return (
    <section className="mb-6" aria-labelledby="recent-modules">
      <h2 id="recent-modules" className="mb-3 text-base font-semibold">
        Najczęściej używane
      </h2>
      <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        {recent.map((item) => (
          <Link
            key={item.key}
            to={item.path}
            data-slot="card"
            className="flex min-w-0 items-center gap-3 rounded-xl border bg-(--card-surface) p-3 transition-[border-color,box-shadow] duration-150 outline-none hover:border-foreground/20 hover:shadow-[0_2px_8px_-2px_rgb(0_0_0/0.08)] focus-visible:ring-3 focus-visible:ring-ring/50"
          >
            <span className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-muted">
              <item.icon aria-hidden className="size-5" />
            </span>
            <span className="line-clamp-2 min-w-0 flex-1 text-sm font-semibold">{item.label}</span>
            {item.badge}
          </Link>
        ))}
      </div>
    </section>
  )
}

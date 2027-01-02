import { usePendingModules } from '@/features/store-roles/pending-modules'

/** Ile nowych modułów czeka na uprawnienia (w menu przy Ustawieniach, tylko właściciel). */
export function PendingModulesBadge() {
  const count = usePendingModules().data?.pending.length ?? 0
  if (count === 0) return null
  return (
    <span
      aria-label={`Moduły czekające na uprawnienia: ${count}`}
      className="rounded-full bg-amber-500 px-1.5 text-[0.7rem] leading-[1.125rem] font-semibold text-amber-950 tabular-nums"
    >
      {count}
    </span>
  )
}

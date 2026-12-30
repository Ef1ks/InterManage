import { UserAvatar } from '@/components/UserAvatar'
import type { TeamPerson, TeamState } from '@/lib/types'
import { cn } from '@/lib/utils'

const STATES: Record<TeamState, { label: string; badge: string; dot: string }> = {
  PRESENT: {
    label: 'W pracy',
    badge: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-500/25 dark:text-emerald-100',
    dot: 'bg-emerald-500',
  },
  EXPECTED: {
    label: 'Zmiana bez odbicia',
    badge: 'bg-amber-200 text-amber-950 dark:bg-amber-500/25 dark:text-amber-100',
    dot: 'bg-amber-500',
  },
  ABSENT: { label: 'Nie ma teraz', badge: 'bg-muted text-muted-foreground', dot: 'bg-zinc-400 dark:bg-zinc-600' },
}

const hm = (time: string) => time.slice(0, 5).replace(/^0/, '')

/** „od 6:02, do 14:00”; godziny przychodzą tylko osobom z dostępem do Czasu pracy. */
export function hoursOf(person: TeamPerson): string | null {
  const parts = [
    person.since && `od ${hm(person.since.slice(11))}`,
    person.end &&
      (person.since || !person.start ? `zmiana do ${hm(person.end)}` : `zmiana ${hm(person.start)}–${hm(person.end)}`),
  ].filter(Boolean)
  return parts.length > 0 ? parts.join(', ') : null
}

export function StateBadge({ state }: { state: TeamState }) {
  return (
    <span className={cn('shrink-0 rounded-md px-2 py-0.5 text-xs font-medium whitespace-nowrap', STATES[state].badge)}>
      {STATES[state].label}
    </span>
  )
}

export function TeamAvatar({ person, className }: { person: TeamPerson; className?: string }) {
  return (
    <span className="relative shrink-0">
      <UserAvatar
        name={person.name}
        url={person.avatarUrl}
        className={cn('size-10 text-sm', person.state === 'ABSENT' && 'opacity-70', className)}
      />
      <span
        aria-hidden
        className={cn(
          'absolute -right-0.5 -bottom-0.5 size-3.5 rounded-full border-2 border-card',
          STATES[person.state].dot,
        )}
      />
    </span>
  )
}

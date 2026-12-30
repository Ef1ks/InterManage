import { useEffect, useRef, useState } from 'react'
import { ChevronDownIcon } from 'lucide-react'
import { Link, useLocation, useSearchParams } from 'react-router'

import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { Button } from '@/components/ui/button'
import { useCurrentUser } from '@/features/auth/api'
import { plural } from '@/features/dashboard/plural'
import { staffPaths } from '@/features/staff/api'
import { useTeamNow } from '@/features/staff-team/api'
import { ContactButtons } from '@/features/staff-team/contact'
import { hoursOf, StateBadge, TeamAvatar } from '@/features/staff-team/state'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'
import type { TeamDepartment, TeamPerson } from '@/lib/types'
import { cn } from '@/lib/utils'

const sectionId = (departmentId: string) => `dzial-${departmentId}`

/** „Aktualnie w pracy”: działy w kolejności drzewa, w każdym lider, zastępca i osoby na zmianie. */
export function TeamNowPage() {
  const store = useCurrentStore()
  const me = useCurrentUser()
  if (!store || !me.seesTeam) {
    return (
      <FullPageMessage
        title="Brak dostępu"
        description="Kto jest teraz w pracy, widzi Zastępca kierownika i każdy wyżej."
        inline
      />
    )
  }
  return (
    <>
      <PageHeader title="Aktualnie w pracy" description={storeLabel(store)} />
      <Team key={store.id} storeId={store.id} />
    </>
  )
}

function Team({ storeId }: { storeId: string }) {
  const { data, isError, refetch } = useTeamNow(storeId)
  const [params] = useSearchParams()
  const { key: visit } = useLocation()
  const target = params.get('dzial')
  const loaded = data !== undefined
  const scrolledFor = useRef<string | null>(null)

  // Raz na wejście: odświeżenie danych co minutę ani powrót do karty nie przewijają strony drugi raz.
  useEffect(() => {
    if (!loaded || !target || scrolledFor.current === visit) return
    scrolledFor.current = visit
    const calm = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    document
      .getElementById(sectionId(target))
      ?.scrollIntoView({ block: 'start', behavior: calm ? 'instant' : 'smooth' })
  }, [loaded, target, visit])

  if (!data) {
    return isError ? (
      <FullPageMessage
        title="Nie udało się wczytać zespołu"
        action={{ label: 'Spróbuj ponownie', onClick: () => void refetch() }}
        inline
      />
    ) : (
      <LoadingPanel className="h-96 rounded-xl" />
    )
  }
  if (data.departments.length === 0) {
    return (
      <FullPageMessage
        title="Nie ma jeszcze działów"
        description="Działy i stanowiska dodaje się w Pracownikach."
        inline
      />
    )
  }

  const everyone = new Map(data.departments.flatMap((department) => department.people).map((p) => [p.employeeId, p]))
  const count = (state: TeamPerson['state']) => [...everyone.values()].filter((person) => person.state === state).length
  const present = count('PRESENT')
  const expected = count('EXPECTED')

  return (
    <>
      <p className="mb-5 flex flex-wrap items-baseline gap-x-3 gap-y-1 tabular-nums">
        <span className="text-3xl font-semibold tracking-tight">
          {present} {plural(present, 'osoba', 'osoby', 'osób')} w pracy
        </span>
        {expected > 0 && (
          <span className="text-sm text-muted-foreground">
            {expected} {plural(expected, 'osoba ma', 'osoby mają', 'osób ma')} teraz zmianę bez odbitej karty
          </span>
        )}
      </p>
      <div className="grid grid-cols-1 gap-4">
        {data.departments.map((department) => (
          <DepartmentSection
            key={department.id}
            storeId={storeId}
            department={department}
            target={department.id === target}
            canSetLeaders={data.canSetLeaders}
          />
        ))}
      </div>
    </>
  )
}

function DepartmentSection({
  storeId,
  department,
  target,
  canSetLeaders,
}: {
  storeId: string
  department: TeamDepartment
  target: boolean
  canSetLeaders: boolean
}) {
  const [showAbsent, setShowAbsent] = useState(false)
  const { leader, deputy } = department
  const heads = [leader, deputy].filter((person) => person !== null)
  const others = department.people.filter((person) => !heads.some((head) => head.employeeId === person.employeeId))
  const onShift = others.filter((person) => person.state !== 'ABSENT')
  const absent = others.filter((person) => person.state === 'ABSENT')
  const present = department.people.filter((person) => person.state === 'PRESENT').length

  return (
    <section
      id={sectionId(department.id)}
      aria-labelledby={`${sectionId(department.id)}-nazwa`}
      className={cn(
        'scroll-mt-[calc(var(--chrome-top)+1rem)] rounded-2xl border bg-card px-4 py-4 sm:px-5',
        target && 'border-blue-600 dark:border-blue-400',
      )}
    >
      <div className="mb-3 flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1">
        <h2 id={`${sectionId(department.id)}-nazwa`} className="text-lg font-semibold tracking-tight">
          {department.name}
        </h2>
        <p className="text-sm text-muted-foreground tabular-nums">
          {present === 0 ? 'nikogo w pracy' : `${present} w pracy`}
        </p>
      </div>
      <ul className="grid grid-cols-1 gap-x-8 gap-y-3 lg:grid-cols-2">
        {leader && <PersonRow person={leader} storeId={storeId} role="Lider" />}
        {deputy && <PersonRow person={deputy} storeId={storeId} role="Zastępca lidera" />}
        {onShift.map((person) => (
          <PersonRow key={person.employeeId} person={person} storeId={storeId} />
        ))}
        {showAbsent && absent.map((person) => <PersonRow key={person.employeeId} person={person} storeId={storeId} />)}
      </ul>
      {heads.length === 0 && department.people.length === 0 && (
        <p className="text-sm text-muted-foreground">Nikt nie pracuje w tym dziale.</p>
      )}
      <div className="mt-3 flex flex-wrap items-center gap-x-4 gap-y-2 empty:hidden">
        {absent.length > 0 && (
          <Button variant="ghost" size="lg" aria-expanded={showAbsent} onClick={() => setShowAbsent((shown) => !shown)}>
            {showAbsent ? 'Ukryj nieobecnych' : `Nie ma teraz (${absent.length})`}
            <ChevronDownIcon className={cn('transition-transform duration-150', showAbsent && 'rotate-180')} />
          </Button>
        )}
        {!leader && canSetLeaders && (
          <Link to={staffPaths.tree} className="text-sm font-medium underline underline-offset-2">
            Ustaw lidera
          </Link>
        )}
      </div>
    </section>
  )
}

function PersonRow({ person, storeId, role }: { person: TeamPerson; storeId: string; role?: string }) {
  const details = [
    role ?? person.position,
    person.otherStore && `ze sklepu ${person.otherStore}`,
    hoursOf(person),
  ].filter(Boolean)
  return (
    <li className="flex min-w-0 items-center gap-3">
      <TeamAvatar person={person} />
      <div className="min-w-0 flex-1">
        <p className="flex flex-wrap items-center gap-x-2 gap-y-0.5">
          <span className="min-w-0 truncate font-medium">{person.name}</span>
          <StateBadge state={person.state} />
        </p>
        <p className="text-sm text-pretty text-muted-foreground tabular-nums">{details.join(' · ')}</p>
      </div>
      <ContactButtons person={person} storeId={storeId} />
    </li>
  )
}

import { useId, useState } from 'react'
import { ChevronDownIcon, ChevronRightIcon } from 'lucide-react'
import { Link } from 'react-router'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { plural } from '@/features/dashboard/plural'
import { staffPaths } from '@/features/staff/api'
import { teamPath, useTeamNow } from '@/features/staff-team/api'
import { ContactButtons } from '@/features/staff-team/contact'
import { hoursOf, StateBadge, TeamAvatar } from '@/features/staff-team/state'
import type { TeamDepartment, TeamNow } from '@/lib/types'
import { cn } from '@/lib/utils'

/**
 * Pulpit: liderzy działów i który z nich jest teraz w pracy. Od razu widać najważniejszych (gwiazdka w drzewie
 * zespołu), resztę po kliknięciu. Klik w lidera otwiera „Aktualnie w pracy” na jego dziale.
 */
export function LeadersCard({ storeId }: { storeId: string }) {
  const { data, isError } = useTeamNow(storeId)
  return (
    <Card>
      <CardHeader className="flex items-center justify-between gap-3">
        <CardTitle>Liderzy działów</CardTitle>
        <Link
          to={teamPath()}
          className="-mr-1 flex shrink-0 items-center gap-0.5 rounded-md px-1 text-sm text-muted-foreground transition-colors hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
        >
          Aktualnie w pracy
          <ChevronRightIcon className="size-4" />
        </Link>
      </CardHeader>
      <CardContent className="@container">
        {data ? (
          <Leaders storeId={storeId} data={data} />
        ) : isError ? (
          <p className="text-sm text-muted-foreground">Nie udało się wczytać liderów.</p>
        ) : (
          <LoadingPanel className="h-56 rounded-lg" />
        )}
      </CardContent>
    </Card>
  )
}

function Leaders({ storeId, data }: { storeId: string; data: TeamNow }) {
  const [all, setAll] = useState(false)
  const listId = useId()
  const led = data.departments.filter((department) => department.leader)
  const main = led.filter((department) => department.onDashboard)
  const rest = led.filter((department) => !department.onDashboard)
  const without = data.departments.length - led.length

  return (
    <div className="grid grid-cols-1 gap-3">
      {led.length === 0 && (
        <p className="text-sm text-pretty text-muted-foreground">
          {data.canSetLeaders
            ? 'Działy nie mają jeszcze liderów. Ustaw ich w drzewie zespołu, a pojawią się tutaj.'
            : 'Działy nie mają jeszcze liderów.'}
        </p>
      )}
      {led.length > 0 && <LeaderList id={listId} storeId={storeId} departments={all ? [...main, ...rest] : main} />}
      <div className="flex flex-wrap items-center gap-x-4 gap-y-2 empty:hidden">
        {rest.length > 0 && (
          <Button
            variant="outline"
            size="lg"
            aria-expanded={all}
            aria-controls={listId}
            onClick={() => setAll((shown) => !shown)}
          >
            {all ? 'Pokaż najważniejszych' : `Pokaż wszystkich (${led.length})`}
            <ChevronDownIcon className={cn('transition-transform duration-150', all && 'rotate-180')} />
          </Button>
        )}
        {data.canSetLeaders && without > 0 && (
          <Link to={staffPaths.tree} className="text-sm font-medium underline underline-offset-2">
            {led.length === 0
              ? 'Ustaw liderów'
              : `${without} ${plural(without, 'dział', 'działy', 'działów')} bez lidera`}
          </Link>
        )}
        {data.pendingOffers > 0 && (
          <Link to={staffPaths.tree} className="text-sm font-medium underline underline-offset-2">
            Schemat zespołu czeka na przyjęcie
          </Link>
        )}
      </div>
    </div>
  )
}

function LeaderList({ id, storeId, departments }: { id: string; storeId: string; departments: TeamDepartment[] }) {
  return (
    <ul id={id} className="-mx-2 grid grid-cols-1 gap-x-6 @3xl:grid-cols-2">
      {departments.map((department) => (
        <LeaderRow key={department.id} storeId={storeId} department={department} />
      ))}
    </ul>
  )
}

function LeaderRow({ storeId, department }: { storeId: string; department: TeamDepartment }) {
  const { leader, deputy } = department
  if (!leader) return null
  const hours = hoursOf(leader)
  // Lidera nie ma, a zastępca jest: to do niego trzeba teraz iść.
  const standIn = leader.state !== 'PRESENT' && deputy?.state === 'PRESENT' ? deputy : null
  return (
    <li className="rounded-xl p-2 transition-colors hover:bg-muted/60">
      <div className="flex items-center gap-3">
        <Link
          to={teamPath(department.id)}
          className="flex min-w-0 flex-1 items-center gap-3 rounded-lg outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
        >
          <TeamAvatar person={leader} />
          <span className="min-w-0 flex-1">
            <span className="flex flex-wrap items-center gap-x-2 gap-y-0.5">
              <span className="min-w-0 truncate font-medium">{leader.name}</span>
              <StateBadge state={leader.state} />
            </span>
            <span className="block text-sm text-pretty text-muted-foreground tabular-nums">
              {department.name}
              {hours && ` · ${hours}`}
            </span>
          </span>
        </Link>
        <ContactButtons person={leader} storeId={storeId} />
      </div>
      {standIn && (
        <div className="mt-1 flex items-center gap-3 pl-13">
          <p className="min-w-0 flex-1 text-sm">
            <span className="text-muted-foreground">W pracy jest zastępca: </span>
            <span className="font-medium">{standIn.name}</span>
          </p>
          <ContactButtons person={standIn} storeId={storeId} />
        </div>
      )}
    </li>
  )
}

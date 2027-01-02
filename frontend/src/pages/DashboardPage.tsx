import { Link } from 'react-router'

import { PageHeader } from '@/components/PageHeader'
import { Card, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { hasPermission, useCurrentUser } from '@/features/auth/api'
import { AttentionCard } from '@/features/dashboard/AttentionCard'
import { PresenceCard } from '@/features/dashboard/PresenceCard'
import { RecentModules } from '@/features/dashboard/RecentModules'
import { TodayCard } from '@/features/dashboard/TodayCard'
import { StoreResultsPanel } from '@/features/dashboard/StoreResultsPanel'
import { OtherStoresCard } from '@/features/store-results/StoreGoalMini'
import { LeadersCard } from '@/features/staff-team/LeadersCard'
import { useCurrentStore } from '@/features/stores/current-store'
import { TasksPanel } from '@/features/tasks/TasksPanel'
import { useLayoutContent } from '@/components/layout/navigation'
import { LAYOUT_ICONS } from '@/features/page-layout/icons'
import { TOOL_ROUTES, useTools } from '@/features/tools/categories'
import { cn } from '@/lib/utils'

export function DashboardPage() {
  const me = useCurrentUser()
  const { data: allTools = [] } = useTools()
  const layout = useLayoutContent(me)
  // Nazwy z menu; kafelek ukryty w menu znika też stąd. Raporty to cała kategoria, nie moduł.
  const ownOf = (code: string) =>
    code === 'SALES' ? layout.groups.find(({ key }) => key === 'sales') : layout.items[code]
  const tools = allTools
    .filter((tool) => hasPermission(me, tool.code) && !ownOf(tool.code)?.hidden)
    .map((tool) => {
      const own = ownOf(tool.code)
      return {
        code: tool.code,
        label: own?.label ?? tool.label,
        description: own?.description ?? tool.description,
        icon: (own?.icon && LAYOUT_ICONS[own.icon]?.icon) || TOOL_ROUTES[tool.code].icon,
      }
    })
  const store = useCurrentStore()
  const showResults = hasPermission(me, 'DASHBOARD')
  const showPresence = hasPermission(me, 'STAFF_TIME')

  return (
    <>
      <PageHeader title={`Witaj, ${me.displayName}`} description={`Rola: ${me.roleName}`} />

      <RecentModules me={me} />

      {/* Obok siebie, a gdy sklep nie ma sprzedaży w trakcie dnia albo konto nie widzi liderów, jeden panel na całość. */}
      {store && (showResults || me.seesTeam) ? (
        <div className="mb-4 flex flex-col gap-4 empty:hidden lg:flex-row lg:items-start lg:*:min-w-0 lg:*:flex-1">
          {showResults ? <TodayCard key={`today-${store.id}`} storeId={store.id} /> : null}
          {me.seesTeam ? <LeadersCard key={`team-${store.id}`} storeId={store.id} /> : null}
        </div>
      ) : null}

      {/* Najważniejsze informacje sklepu, dokładane stopniowo: wyniki (uprawnienie Pełny pulpit) na 2/3 szerokości,
          obok obecność i sprawy do reakcji. Bez wyników kafelki stoją obok siebie. */}
      {store ? (
        <div className={cn('mb-6 grid gap-4', showResults ? 'lg:grid-cols-3' : 'sm:grid-cols-2')}>
          {showResults ? (
            <div className="min-w-0 lg:col-span-2">
              <StoreResultsPanel storeId={store.id} storeNumber={store.number} />
            </div>
          ) : null}
          <div className={showResults ? 'flex min-w-0 flex-col gap-4' : 'contents'}>
            {showPresence ? <PresenceCard storeId={store.id} /> : null}
            <AttentionCard storeId={store.id} />
            {/* Cel marży pozostałych sklepów w skrócie (uprawnienie Wyniki sklepów). */}
            <OtherStoresCard />
          </div>
        </div>
      ) : null}

      {/* Zadania jako lista do odhaczania: zleca na razie właściciel, wykonawca widzi swoje. */}
      {store ? <TasksPanel key={store.id} storeId={store.id} canAssign={me.canAssignTasks} /> : null}

      {tools.length === 0 ? (
        <Card>
          <CardHeader>
            <CardTitle>Brak przypisanych narzędzi</CardTitle>
            <CardDescription>
              Twoja rola nie ma jeszcze dostępu do żadnego modułu. Poproś właściciela o nadanie uprawnień.
            </CardDescription>
          </CardHeader>
        </Card>
      ) : (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {tools.map((category) => {
            const { path } = TOOL_ROUTES[category.code]
            const Icon = category.icon
            return (
              <Link
                key={category.code}
                to={path}
                className="rounded-xl focus-visible:ring-3 focus-visible:ring-ring/50"
              >
                <Card className="h-full transition-colors hover:bg-muted/50">
                  <CardHeader>
                    <Icon className="mb-2 size-5 text-muted-foreground" />
                    <CardTitle>{category.label}</CardTitle>
                    <CardDescription>{category.description}</CardDescription>
                  </CardHeader>
                </Card>
              </Link>
            )
          })}
        </div>
      )}
    </>
  )
}

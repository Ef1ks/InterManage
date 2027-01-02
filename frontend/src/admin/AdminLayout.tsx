import { LogOutIcon, ShieldCheckIcon } from 'lucide-react'
import { Navigate, NavLink, Outlet } from 'react-router'

import { useAlertSummary } from '@/admin/alerts-api'
import { useAdminLogout, useAdminSession } from '@/admin/api'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { SignedInAccountContext, useMe } from '@/features/auth/api'
import { cn } from '@/lib/utils'

const NAV = [
  { to: '/', label: 'Start', end: true },
  { to: '/konta', label: 'Konta' },
  { to: '/sklepy', label: 'Sklepy' },
  { to: '/alerty', label: 'Alerty' },
  { to: '/logi', label: 'Log' },
  { to: '/ruch', label: 'Żądania' },
  { to: '/logowania', label: 'Logowania' },
  { to: '/zadania-w-tle', label: 'Zadania w tle' },
  { to: '/serwer', label: 'Serwer' },
]

/** Szkielet panelu administratora: nagłówek z nawigacją, a pod nim strona. Bez sesji panelu prowadzi do logowania. */
export function AdminLayout() {
  const session = useAdminSession()
  // Ekrany kont i sklepów z aplikacji sklepu czytają zalogowanego właściciela z /auth/me.
  const me = useMe()
  const logout = useAdminLogout()
  const alerts = useAlertSummary(Boolean(session.data))

  if (session.isPending) return <LoadingPanel className="h-dvh" />
  if (!session.data) return <Navigate to="/logowanie" replace />
  // Bez przekierowania przy braku konta: strona logowania odesłałaby z powrotem tutaj (jest sesja panelu).
  if (!me.data) return <LoadingPanel className="h-dvh" />

  return (
    <div className="min-h-dvh bg-background">
      <header className="sticky top-0 z-30 border-b bg-background/90 backdrop-blur">
        <div className="mx-auto flex h-14 max-w-7xl items-center gap-6 px-4 sm:px-6">
          <div className="flex items-center gap-2 font-semibold tracking-tight">
            <ShieldCheckIcon className="size-5 text-muted-foreground" aria-hidden />
            retilo <span className="font-normal text-muted-foreground">· administrator</span>
          </div>
          <nav className="flex min-w-0 items-center gap-1 overflow-x-auto">
            {NAV.map((item) => (
              <NavLink
                key={item.to}
                to={item.to}
                end={item.end}
                className={({ isActive }) =>
                  cn(
                    'rounded-md px-3 py-1.5 text-sm transition-colors hover:bg-muted',
                    isActive ? 'bg-muted font-medium text-foreground' : 'text-muted-foreground',
                  )
                }
              >
                {item.label}
                {item.to === '/alerty' && (alerts.data?.open ?? 0) > 0 && (
                  <span
                    className={cn(
                      'ml-1.5 inline-flex min-w-5 justify-center rounded-full px-1.5 text-xs font-medium tabular-nums',
                      (alerts.data?.openHigh ?? 0) > 0
                        ? 'bg-red-600 text-white'
                        : 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
                    )}
                  >
                    {alerts.data?.open}
                    <span className="sr-only"> otwartych alertów</span>
                  </span>
                )}
              </NavLink>
            ))}
          </nav>
          <div className="ml-auto flex items-center gap-3">
            <span className="hidden text-sm text-muted-foreground sm:inline">{me.data.displayName}</span>
            <Button variant="outline" size="sm" loading={logout.isPending} onClick={() => logout.mutate()}>
              <LogOutIcon aria-hidden />
              Wyloguj
            </Button>
          </div>
        </div>
      </header>
      <main className="mx-auto max-w-7xl px-4 py-6 sm:px-6">
        <SignedInAccountContext value={me.data}>
          <Outlet />
        </SignedInAccountContext>
      </main>
    </div>
  )
}

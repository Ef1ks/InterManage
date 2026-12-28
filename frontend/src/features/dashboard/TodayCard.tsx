import { ChevronRightIcon } from 'lucide-react'
import type { ReactNode } from 'react'
import { Link } from 'react-router'

import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { hasPermission, useCurrentUser } from '@/features/auth/api'
import { useTodayPanel } from '@/features/market/api'
import { salesPaths } from '@/features/sales/paths'
import { nomenclatureName } from '@/features/sales/report-parts'
import { parseIsoDate } from '@/lib/dates'
import type { TodayPanel } from '@/lib/types'
import { cn } from '@/lib/utils'

const whole = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 0, useGrouping: 'always' })
const money = new Intl.NumberFormat('pl-PL', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
const percent = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 1 })
const time = new Intl.DateTimeFormat('pl-PL', { hour: 'numeric', minute: '2-digit' })
const dayLabel = new Intl.DateTimeFormat('pl-PL', { weekday: 'long', day: 'numeric', month: 'long' })
const shortDay = new Intl.DateTimeFormat('pl-PL', { weekday: 'short', day: 'numeric', month: 'numeric' })

/**
 * Sprzedaż trwającego dnia: obrót, klienci i koszyk z kas wobec tych samych godzin tydzień temu, obok największe działy
 * z Mercalys. Sklep, który nie pobiera sprzedaży w trakcie dnia, nie ma tego panelu.
 */
export function TodayCard({ storeId }: { storeId: string }) {
  const { data } = useTodayPanel(storeId)
  const canOpen = hasPermission(useCurrentUser(), 'SALES')
  if (!data?.expected) return null
  return (
    <Card className="mb-4">
      <CardHeader>
        <CardTitle>Dzisiaj</CardTitle>
        <CardDescription>{dayLabel.format(parseIsoDate(data.day))}</CardDescription>
      </CardHeader>
      <CardContent className="grid gap-x-10 gap-y-6 lg:grid-cols-2">
        <Tills data={data} link={canOpen} />
        <Departments data={data} link={canOpen} />
      </CardContent>
    </Card>
  )
}

function SectionHead({ title, at, to }: { title: string; at?: string | null; to: string | null }) {
  return (
    <div className="mb-3 flex items-baseline justify-between gap-3 text-sm">
      <p>
        <span className="font-medium">{title}</span>
        {at && <span className="text-muted-foreground tabular-nums"> · stan na {at}</span>}
      </p>
      {to && (
        <Link
          to={to}
          className="-mr-1 flex shrink-0 items-center gap-0.5 rounded-md px-1 text-muted-foreground transition-colors hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
        >
          Raport
          <ChevronRightIcon className="size-4" />
        </Link>
      )}
    </div>
  )
}

function Tills({ data, link }: { data: TodayPanel; link: boolean }) {
  const { tills } = data
  const then = tills?.previousComparable
  const now = tills?.comparable
  const change = now && then && then.gross ? (now.gross / then.gross - 1) * 100 : null
  return (
    <section className="min-w-0">
      <SectionHead
        title="Obrót brutto z kas"
        at={tills && time.format(new Date(tills.importedAt))}
        to={link ? salesPaths.hourlySales : null}
      />
      {!tills ? (
        <Waiting>Obrót pojawi się po pierwszym dzisiejszym pobraniu z programu kasowego.</Waiting>
      ) : (
        <>
          <p className="flex flex-wrap items-baseline gap-x-3 gap-y-1 tabular-nums">
            <span className="text-5xl leading-none font-semibold tracking-tight">
              {whole.format(tills.total.gross)} zł
            </span>
            {change != null && (
              <span
                className={cn(
                  'rounded-md px-2 py-0.5 text-sm font-semibold',
                  change >= 0
                    ? 'bg-emerald-200 text-emerald-950 dark:bg-emerald-500/25 dark:text-emerald-100'
                    : 'bg-red-200 text-red-950 dark:bg-red-500/25 dark:text-red-100',
                )}
              >
                {change >= 0 ? '+' : '−'}
                {percent.format(Math.abs(change))}%
              </span>
            )}
          </p>
          <p className="mt-2 text-sm text-pretty text-muted-foreground tabular-nums">
            {now && then
              ? `Do ${tills.until}:00 było ${whole.format(now.gross)} zł, a tydzień temu (${shortDay.format(parseIsoDate(data.previousDay))}) ${whole.format(then.gross)} zł.`
              : 'Bez porównania z zeszłym tygodniem.'}
          </p>
          <dl className="mt-4 flex gap-8 text-sm tabular-nums">
            <Figure label="Klienci" value={whole.format(tills.total.customers)} />
            <Figure
              label="Średni koszyk"
              value={tills.total.basket == null ? '–' : `${money.format(tills.total.basket)} zł`}
            />
          </dl>
        </>
      )}
    </section>
  )
}

function Figure({ label, value }: { label: string; value: string }) {
  return (
    <div>
      <dt className="text-muted-foreground">{label}</dt>
      <dd className="text-xl font-semibold">{value}</dd>
    </div>
  )
}

function Departments({ data, link }: { data: TodayPanel; link: boolean }) {
  const largest = Math.max(1, ...data.departments.map((row) => row.gross))
  return (
    <section className="min-w-0">
      <SectionHead
        title="Największe działy"
        at={data.departmentsAt?.slice(11, 16).replace(/^0/, '')}
        to={link ? salesPaths.todaySales : null}
      />
      {data.departments.length === 0 ? (
        <Waiting>Działy pojawią się po pierwszym dzisiejszym pobraniu z Mercalys.</Waiting>
      ) : (
        <ul className="space-y-2.5 text-sm tabular-nums">
          {data.departments.map((row) => (
            <li key={row.code}>
              <div className="flex justify-between gap-3">
                <span className="min-w-0 truncate">{row.name ? nomenclatureName(row.name) : 'Bez nomenklatury'}</span>
                <span className="shrink-0 font-medium">{whole.format(row.gross)} zł</span>
              </div>
              <div className="mt-1 flex items-center gap-3">
                <div aria-hidden className="h-1.5 flex-1 overflow-hidden rounded-full bg-muted">
                  <div
                    className="h-full rounded-full bg-blue-600 dark:bg-blue-500"
                    style={{ width: `${(row.gross / largest) * 100}%` }}
                  />
                </div>
                <span className="w-40 shrink-0 text-right text-xs text-muted-foreground">
                  {row.share == null ? '' : `${percent.format(row.share)}%`}
                  {row.previousShare == null ? '' : `, tydzień temu ${percent.format(row.previousShare)}%`}
                </span>
              </div>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}

function Waiting({ children }: { children: ReactNode }) {
  return <p className="text-sm text-pretty text-muted-foreground">{children}</p>
}

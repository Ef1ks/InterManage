import { useMemo, useState } from 'react'
import { CheckCheckIcon, CheckIcon, ChevronDownIcon, RefreshCwIcon, RotateCcwIcon } from 'lucide-react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import {
  type AdminAlert,
  type AlertSeverity,
  useAlertRules,
  useAlertSummary,
  useCheckAlerts,
  useOpenAlerts,
  useReopenAlert,
  useResolveAlert,
  useResolveAllAlerts,
  useResolvedAlerts,
} from '@/admin/alerts-api'
import { formatDateTime, formatRelative } from '@/admin/format'
import { useUrlFilter } from '@/admin/use-url-filter'
import { SegmentedField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { ApiError } from '@/lib/api'
import { useLoadMore } from '@/lib/use-load-more'
import { cn } from '@/lib/utils'

const SEVERITY: Record<AlertSeverity, { label: string; className: string; bar: string }> = {
  HIGH: {
    label: 'Poważny',
    className: 'bg-red-200 text-red-950 dark:bg-red-950/70 dark:text-red-100',
    bar: 'bg-red-600',
  },
  MEDIUM: {
    label: 'Średni',
    className: 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
    bar: 'bg-amber-500',
  },
  LOW: { label: 'Drobny', className: 'bg-muted text-muted-foreground', bar: 'bg-muted-foreground/40' },
}

type View = 'open' | 'resolved'

/**
 * Alerty z wykrywania nieprawidłowości: reguły sprawdzane co minutę na logach żądań, logowań, zadaniach w tle i stanie
 * serwera. Otwarty alert zostaje, dopóki nie oznaczysz go jako sprawdzony; poważne przychodzą też mailem.
 */
export function AdminAlertsPage() {
  const filter = useUrlFilter()
  const view: View = filter.get('widok') === 'sprawdzone' ? 'resolved' : 'open'
  const summary = useAlertSummary()
  const check = useCheckAlerts()
  const resolveAll = useResolveAllAlerts()
  const open = useOpenAlerts()

  return (
    <>
      <PageHeader
        title="Alerty"
        description={
          summary.data && !summary.data.enabled
            ? 'Automatyczne sprawdzanie jest tu wyłączone (np. na becie). „Sprawdź teraz” sprawdza reguły raz.'
            : `Reguły sprawdzane co minutę${summary.data?.lastCheckAt ? `, ostatnio ${formatRelative(summary.data.lastCheckAt)}` : ''}. Poważne alerty przychodzą też mailem.`
        }
        actions={
          <div className="flex gap-2">
            <Button
              variant="outline"
              loading={check.isPending}
              onClick={() =>
                check.mutate(undefined, {
                  onSuccess: (result) =>
                    toast.success(
                      result.open === 0 ? 'Sprawdzone, nic niepokojącego' : `Otwarte alerty: ${result.open}`,
                    ),
                })
              }
            >
              <RefreshCwIcon aria-hidden />
              Sprawdź teraz
            </Button>
            {view === 'open' && (open.data?.length ?? 0) > 1 && (
              <Button
                variant="outline"
                loading={resolveAll.isPending}
                onClick={() =>
                  resolveAll.mutate(undefined, {
                    onSuccess: (result) => toast.success(`Oznaczono jako sprawdzone: ${result.resolved}`),
                  })
                }
              >
                <CheckCheckIcon aria-hidden />
                Wszystkie sprawdzone
              </Button>
            )}
          </div>
        }
      />
      <div className="mb-4">
        <SegmentedField
          label="Widok"
          options={[
            { value: 'open', label: `Otwarte${open.data ? ` (${open.data.length})` : ''}` },
            { value: 'resolved', label: 'Sprawdzone' },
          ]}
          value={view}
          onChange={(value) => filter.set('widok', value === 'resolved' ? 'sprawdzone' : null)}
        />
      </div>
      {view === 'open' ? <OpenAlerts /> : <ResolvedAlerts />}
      <RulesList />
    </>
  )
}

function OpenAlerts() {
  const { data, isPending, isError, refetch } = useOpenAlerts()
  if (isError)
    return (
      <FullPageMessage
        title="Nie udało się wczytać alertów"
        action={{ label: 'Spróbuj ponownie', onClick: () => refetch() }}
        inline
      />
    )
  if (isPending) return <LoadingPanel className="h-64 rounded-xl" />
  if (data.length === 0)
    return (
      <Card className="items-center gap-1 px-6 py-12 text-center">
        <p className="font-medium">Nic niepokojącego</p>
        <p className="text-sm text-muted-foreground">Gdy któraś reguła coś wykryje, alert pojawi się tutaj.</p>
      </Card>
    )
  return (
    <Card className="gap-0 divide-y py-0">
      {data.map((alert) => (
        <AlertRow key={alert.id} alert={alert} />
      ))}
    </Card>
  )
}

function ResolvedAlerts() {
  const { data, isPending, isError, refetch, fetchNextPage, hasNextPage, isFetchingNextPage } = useResolvedAlerts(true)
  const items = useMemo(() => data?.pages.flatMap((page) => page.items) ?? [], [data])
  const loadMoreRef = useLoadMore<HTMLDivElement>(
    () => fetchNextPage(),
    Boolean(hasNextPage) && !isFetchingNextPage,
    items.length,
  )
  if (isError)
    return (
      <FullPageMessage
        title="Nie udało się wczytać alertów"
        action={{ label: 'Spróbuj ponownie', onClick: () => refetch() }}
        inline
      />
    )
  if (isPending) return <LoadingPanel className="h-64 rounded-xl" />
  if (items.length === 0)
    return (
      <Card className="items-center px-6 py-12 text-center text-sm text-muted-foreground">
        Jeszcze żaden alert nie był oznaczony jako sprawdzony.
      </Card>
    )
  return (
    <>
      <Card className="gap-0 divide-y py-0">
        {items.map((alert) => (
          <AlertRow key={alert.id} alert={alert} />
        ))}
      </Card>
      <div ref={loadMoreRef} />
      {isFetchingNextPage && <LoadingPanel className="mt-3 h-24 rounded-xl" />}
    </>
  )
}

function AlertRow({ alert }: { alert: AdminAlert }) {
  const resolve = useResolveAlert()
  const reopen = useReopenAlert()
  const severity = SEVERITY[alert.severity]
  const resolved = alert.resolvedAt != null
  const fail = (error: unknown) =>
    toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

  return (
    <div className="relative flex gap-4 py-3 pr-4 pl-5">
      <span
        aria-hidden
        className={cn('absolute inset-y-3 left-0 w-1 rounded-r', severity.bar, resolved && 'opacity-40')}
      />
      <div className="min-w-0 flex-1 space-y-1">
        <div className="flex flex-wrap items-center gap-2">
          <span className={cn('rounded px-2 py-0.5 text-xs font-medium', severity.className)}>{severity.label}</span>
          <span className="text-xs text-muted-foreground">{alert.ruleLabel}</span>
        </div>
        <p className={cn('font-medium', resolved && 'text-muted-foreground')}>{alert.title}</p>
        {alert.detail && <p className="text-sm break-words text-muted-foreground">{alert.detail}</p>}
        <p className="text-xs text-muted-foreground">
          <span title={formatDateTime(alert.firstSeenAt)}>Od {formatRelative(alert.firstSeenAt)}</span>
          {alert.occurrences > 1 && (
            <span title={`Ostatnio ${formatDateTime(alert.lastSeenAt)}`}>
              {' '}
              · wykryty {alert.occurrences} razy, ostatnio {formatRelative(alert.lastSeenAt)}
            </span>
          )}
          {alert.notifiedAt && ' · wysłano mailem'}
          {resolved && ` · sprawdził(a) ${alert.resolvedByName ?? '—'} ${formatRelative(alert.resolvedAt)}`}
        </p>
      </div>
      <div className="flex shrink-0 flex-col items-end gap-2 sm:flex-row sm:items-start">
        {alert.link && (
          <Button variant="ghost" size="sm" render={<Link to={alert.link} />}>
            Pokaż wpisy
          </Button>
        )}
        {resolved ? (
          <Button
            variant="outline"
            size="sm"
            loading={reopen.isPending}
            onClick={() => reopen.mutate(alert.id, { onError: fail })}
          >
            <RotateCcwIcon aria-hidden />
            Przywróć
          </Button>
        ) : (
          <Button
            variant="outline"
            size="sm"
            loading={resolve.isPending}
            onClick={() =>
              resolve.mutate(alert.id, {
                onError: fail,
                onSuccess: () =>
                  toast.success('Oznaczono jako sprawdzony', {
                    action: { label: 'Przywróć', onClick: () => reopen.mutate(alert.id, { onError: fail }) },
                  }),
              })
            }
          >
            <CheckIcon aria-hidden />
            Sprawdzone
          </Button>
        )}
      </div>
    </div>
  )
}

/** Lista reguł z progami, żeby było wiadomo, czego panel pilnuje. */
function RulesList() {
  const [open, setOpen] = useState(false)
  const { data } = useAlertRules()
  return (
    <section className="mt-8">
      <button
        type="button"
        onClick={() => setOpen((value) => !value)}
        aria-expanded={open}
        className="flex items-center gap-1.5 text-sm font-medium text-muted-foreground hover:text-foreground"
      >
        <ChevronDownIcon aria-hidden className={cn('size-4 transition-transform duration-150', open && 'rotate-180')} />
        Co sprawdzam ({data?.length ?? 0} reguł)
      </button>
      {open && data && (
        <Card className="mt-2 gap-0 divide-y py-0">
          {data.map((rule) => (
            <div key={rule.rule} className="flex gap-3 px-4 py-2.5 text-sm">
              <span
                className={cn(
                  'h-fit w-16 shrink-0 rounded px-1.5 py-0.5 text-center text-xs font-medium',
                  SEVERITY[rule.severity].className,
                )}
              >
                {SEVERITY[rule.severity].label}
              </span>
              <div>
                <div className="font-medium">{rule.label}</div>
                <div className="text-muted-foreground">{rule.description}</div>
              </div>
            </div>
          ))}
        </Card>
      )}
    </section>
  )
}

import type { ReactNode } from 'react'

import { formatBytes, formatDateTime, formatPercent, formatSeconds } from '@/admin/format'
import { type ServerStatus, useServerStatus } from '@/admin/monitor-api'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { Card } from '@/components/ui/card'
import { cn } from '@/lib/utils'

const CONNECTION_STATE: Record<string, string> = {
  active: 'Aktywne',
  idle: 'Bezczynne',
  'idle in transaction': 'Bezczynne w transakcji',
  'idle in transaction (aborted)': 'Przerwana transakcja',
  'bez stanu': 'Procesy bazy',
}

/** Stan backendu (wersja, pamięć, procesor, dysk), puli połączeń i bazy danych. Odświeża się co 10 s. */
export function AdminServerPage() {
  const { data, isPending, isError, refetch } = useServerStatus()

  return (
    <>
      <PageHeader title="Serwer i baza" description="Stan backendu, maszyny i bazy danych, odświeżany co 10 sekund." />
      {isError ? (
        <FullPageMessage
          title="Nie udało się wczytać stanu serwera"
          action={{ label: 'Spróbuj ponownie', onClick: () => refetch() }}
          inline
        />
      ) : isPending ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : (
        <ServerDetails status={data} />
      )}
    </>
  )
}

function ServerDetails({ status }: { status: ServerStatus }) {
  const { app, jvm, disk, pool, database, logs } = status
  const systemUsed =
    jvm.systemMemoryTotal != null && jvm.systemMemoryFree != null ? jvm.systemMemoryTotal - jvm.systemMemoryFree : null
  return (
    <div className="space-y-4">
      <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-4">
        <Panel title="Aplikacja">
          <Row label="Wersja" value={<span className="font-mono">{app.version.slice(0, 12)}</span>} />
          <Row label="Działa od" value={formatSeconds(app.uptimeSeconds)} title={formatDateTime(app.startedAt)} />
          <Row label="Java" value={app.javaVersion} />
          {app.hostname && <Row label="Kontener" value={<span className="font-mono">{app.hostname}</span>} />}
        </Panel>
        <Panel title="Pamięć">
          <Meter used={jvm.heapUsed} total={jvm.heapMax} label="Sterta Javy" />
          {systemUsed != null && jvm.systemMemoryTotal != null && (
            <Meter used={systemUsed} total={jvm.systemMemoryTotal} label="Kontener" />
          )}
          <Row label="Poza stertą" value={formatBytes(jvm.nonHeapUsed)} />
        </Panel>
        <Panel title="Procesor">
          <Row label="Backend" value={formatPercent(jvm.processCpu)} />
          <Row label="Cała maszyna" value={formatPercent(jvm.systemCpu)} />
          <Row
            label="Obciążenie (1 min)"
            value={
              jvm.systemLoad == null
                ? '—'
                : `${jvm.systemLoad.toLocaleString('pl-PL', { maximumFractionDigits: 2 })} / ${jvm.processors} rdzeni`
            }
          />
          <Row label="Wątki" value={`${jvm.threads} (najwięcej ${jvm.peakThreads})`} />
          <Row
            label="Odśmiecanie"
            value={`${jvm.gcCount.toLocaleString('pl-PL')} razy, ${formatSeconds(jvm.gcTimeMs / 1000)}`}
          />
        </Panel>
        <Panel title="Dysk i logi">
          <Meter
            used={disk.total - disk.free}
            total={disk.total}
            label="Zajęte miejsce"
            title={`Dysk z katalogiem ${disk.path}`}
          />
          <Row
            label="Wpisy logów, które przepadły"
            value={logs.dropped.toLocaleString('pl-PL')}
            alert={logs.dropped > 0}
          />
        </Panel>
      </div>

      <div className="grid gap-4 lg:grid-cols-3">
        <Panel title="Baza danych">
          <Row label="Rozmiar" value={formatBytes(database.sizeBytes)} />
          <Row label="Wersja" value={database.version.split(' on ')[0]} />
          <Row
            label="Pula połączeń"
            value={pool.total == null ? '—' : `${pool.active} zajęte, ${pool.idle} wolne z ${pool.max}`}
          />
          <Row label="Czekają na połączenie" value={String(pool.waiting ?? '—')} alert={(pool.waiting ?? 0) > 0} />
          <div className="pt-2">
            <div className="mb-1 text-xs text-muted-foreground">Połączenia z bazą</div>
            {database.connections.map((connection) => (
              <Row
                key={connection.state}
                label={CONNECTION_STATE[connection.state] ?? connection.state}
                value={String(connection.count)}
              />
            ))}
          </div>
        </Panel>
        <Panel title="Największe tabele" className="lg:col-span-2">
          <table className="w-full text-sm">
            <thead>
              <tr className="text-left text-xs text-muted-foreground">
                <th className="pb-1 font-normal">Tabela</th>
                <th className="pb-1 text-right font-normal">Wierszy (ok.)</th>
                <th className="pb-1 text-right font-normal">Rozmiar</th>
              </tr>
            </thead>
            <tbody>
              {database.tables.map((table) => (
                <tr key={table.name} className="border-t border-border/50">
                  <td className="py-1 font-mono text-xs">{table.name}</td>
                  <td className="py-1 text-right tabular-nums">{table.rows.toLocaleString('pl-PL')}</td>
                  <td className="py-1 text-right tabular-nums">{formatBytes(table.totalBytes)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </Panel>
      </div>

      <Panel title="Zapytania trwające dłużej niż 5 sekund">
        {database.longQueries.length === 0 ? (
          <p className="text-sm text-muted-foreground">Żadne zapytanie nie trwa teraz długo.</p>
        ) : (
          <div className="divide-y">
            {database.longQueries.map((query) => (
              <div key={query.pid} className="py-2 text-sm">
                <div className="flex gap-3 text-xs text-muted-foreground">
                  <span className="font-medium text-foreground">{formatSeconds(query.seconds)}</span>
                  <span>proces {query.pid}</span>
                  <span>{query.state}</span>
                  {query.application && <span>{query.application}</span>}
                </div>
                <pre className="mt-1 font-mono text-xs whitespace-pre-wrap">{query.query}</pre>
              </div>
            ))}
          </div>
        )}
      </Panel>
    </div>
  )
}

function Panel({ title, children, className }: { title: string; children: ReactNode; className?: string }) {
  return (
    <Card className={cn('gap-2 p-5', className)}>
      <h2 className="text-sm font-medium">{title}</h2>
      <div className="space-y-1.5">{children}</div>
    </Card>
  )
}

function Row({ label, value, title, alert }: { label: string; value: ReactNode; title?: string; alert?: boolean }) {
  return (
    <div className="flex items-baseline justify-between gap-3 text-sm" title={title}>
      <span className="text-muted-foreground">{label}</span>
      <span className={cn('text-right tabular-nums', alert && 'font-medium text-red-700 dark:text-red-400')}>
        {value}
      </span>
    </div>
  )
}

function Meter({ used, total, label, title }: { used: number; total: number; label: string; title?: string }) {
  const share = total > 0 ? Math.min(1, used / total) : 0
  return (
    <div className="space-y-1" title={title}>
      <div className="flex items-baseline justify-between gap-3 text-sm">
        <span className="text-muted-foreground">{label}</span>
        <span className="shrink-0 tabular-nums">
          {formatBytes(used)} / {formatBytes(total)}
        </span>
      </div>
      <div
        className="h-1.5 overflow-hidden rounded-full bg-muted"
        role="meter"
        aria-label={label}
        aria-valuenow={Math.round(share * 100)}
        aria-valuemin={0}
        aria-valuemax={100}
      >
        <div
          className={cn(
            'h-full rounded-full',
            share > 0.9 ? 'bg-red-600' : share > 0.75 ? 'bg-amber-500' : 'bg-foreground/60',
          )}
          style={{ width: `${share * 100}%` }}
        />
      </div>
    </div>
  )
}

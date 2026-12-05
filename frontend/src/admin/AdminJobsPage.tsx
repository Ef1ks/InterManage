import { useMemo } from 'react'

import { formatDateTime, formatMs, formatRelative } from '@/admin/format'
import { type BackgroundJob, useBackgroundJobs } from '@/admin/monitor-api'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { Card } from '@/components/ui/card'
import { cn } from '@/lib/utils'

const STATUS: Record<BackgroundJob['lastStatus'], { label: string; className: string }> = {
  NONE: { label: 'Jeszcze nie ruszyło', className: 'bg-muted text-muted-foreground' },
  STARTED: { label: 'Trwa', className: 'bg-sky-200 text-sky-950 dark:bg-sky-950/70 dark:text-sky-100' },
  SUCCESS: {
    label: 'OK',
    className: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-950/70 dark:text-emerald-100',
  },
  ERROR: { label: 'Błąd', className: 'bg-red-200 text-red-950 dark:bg-red-950/70 dark:text-red-100' },
}

/** Zadania w tle (KSeF, MEA, kopie, maile, agent…): harmonogram, ostatnie i następne wykonanie, błędy od startu. */
export function AdminJobsPage() {
  const { data, isPending, isError, refetch } = useBackgroundJobs()
  const modules = useMemo(() => {
    const groups = new Map<string, BackgroundJob[]>()
    for (const job of data ?? []) {
      const list = groups.get(job.module)
      if (list) list.push(job)
      else groups.set(job.module, [job])
    }
    return [...groups.entries()]
  }, [data])
  const failing = (data ?? []).filter((job) => job.lastStatus === 'ERROR').length

  return (
    <>
      <PageHeader
        title="Zadania w tle"
        description={
          failing > 0
            ? `Ostatnie wykonanie skończyło się błędem w ${failing} ${failing === 1 ? 'zadaniu' : 'zadaniach'}. Liczniki liczą się od startu backendu.`
            : 'Harmonogram, ostatnie i następne wykonanie każdego zadania. Liczniki liczą się od startu backendu.'
        }
      />
      {isError ? (
        <FullPageMessage
          title="Nie udało się wczytać zadań"
          action={{ label: 'Spróbuj ponownie', onClick: () => refetch() }}
          inline
        />
      ) : isPending ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : modules.length === 0 ? (
        <Card className="items-center px-6 py-12 text-center text-sm text-muted-foreground">
          Backend nie ma zaplanowanych zadań.
        </Card>
      ) : (
        <div className="space-y-5">
          {modules.map(([module, jobs]) => (
            <section key={module}>
              <h2 className="mb-2 text-sm font-medium text-muted-foreground">{module}</h2>
              <Card className="gap-0 divide-y py-0">
                {jobs.map((job) => (
                  <JobRow key={job.key} job={job} />
                ))}
              </Card>
            </section>
          ))}
        </div>
      )}
    </>
  )
}

function JobRow({ job }: { job: BackgroundJob }) {
  const status = STATUS[job.lastStatus]
  const error = job.lastStatus === 'ERROR' ? (job.lastStatusError ?? job.lastError) : null
  return (
    <div className="px-4 py-3 text-sm">
      <div className="flex flex-wrap items-center gap-x-4 gap-y-1">
        <div className="min-w-0 flex-1">
          <div className="truncate font-mono text-xs" title={job.key}>
            {job.className}.<span className="font-semibold">{job.method}</span>
          </div>
          <div className="text-xs text-muted-foreground">{job.schedule}</div>
        </div>
        <span className={cn('rounded px-2 py-0.5 text-xs font-medium', status.className)}>{status.label}</span>
        <dl className="grid grid-cols-2 gap-x-6 text-xs sm:grid-cols-4">
          <Stat
            label="Ostatnio"
            value={formatRelative(job.lastRunAt)}
            title={job.lastRunAt ? formatDateTime(job.lastRunAt) : undefined}
          />
          <Stat
            label="Następnie"
            value={formatRelative(job.nextRunAt)}
            title={job.nextRunAt ? formatDateTime(job.nextRunAt) : undefined}
          />
          <Stat
            label="Czas (maks.)"
            value={
              job.lastDurationMs == null ? '—' : `${formatMs(job.lastDurationMs)} (${formatMs(job.maxDurationMs)})`
            }
          />
          <Stat
            label="Wykonań / błędów"
            value={`${job.runs.toLocaleString('pl-PL')} / ${job.failures.toLocaleString('pl-PL')}`}
            alert={job.failures > 0}
          />
        </dl>
      </div>
      {error && <p className="mt-2 font-mono text-xs break-words text-red-700 dark:text-red-400">{error}</p>}
      {!error && job.lastError && job.lastFailureAt && (
        <p className="mt-2 text-xs text-muted-foreground">
          Ostatni błąd {formatRelative(job.lastFailureAt)}: <span className="font-mono">{job.lastError}</span>
        </p>
      )}
    </div>
  )
}

function Stat({ label, value, title, alert }: { label: string; value: string; title?: string; alert?: boolean }) {
  return (
    <div className="min-w-28" title={title}>
      <dt className="text-muted-foreground">{label}</dt>
      <dd className={cn('tabular-nums', alert && 'font-medium text-red-700 dark:text-red-400')}>{value}</dd>
    </div>
  )
}

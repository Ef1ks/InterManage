import { useState } from 'react'
import { ChevronLeftIcon, ChevronRightIcon, SearchIcon } from 'lucide-react'
import { useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { DateField, Form, FormActions } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Spinner } from '@/components/Spinner'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { useCanAny } from '@/features/auth/api'
import { countFormat, formatDocumentDate } from '@/features/documents/format'
import { differenceTone, signedMoney } from '@/features/store-inventory/difference'
import { ApiError } from '@/lib/api'
import { addDays } from '@/lib/dates'
import type { AnomalyOverview, AnomalyScope } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useAnomalies, useSetPreviousDate, useStartAnomalies } from './api'
import { AnomalyReportView } from './AnomalyReportView'

const reportTime = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'short', timeStyle: 'short' })

const message = (error: unknown) => (error instanceof ApiError ? error.message : 'Brak połączenia z serwerem')

type Props = {
  storeId: string
  sourceId: string
  /** Wydruk działu: raport powstaje sam, gdy tylko znany jest dzień poprzedniej inwentaryzacji. */
  automatic?: boolean
}

/**
 * Zakładka „Anomalie” wgranego wydruku i trwającej inwentaryzacji: marki i artykuły ze wspólną przyczyną różnic, osobno
 * dla każdego działu (`?dzial=20,21`).
 */
export function AnomaliesTab({ storeId, sourceId, automatic = false }: Props) {
  const overview = useAnomalies(storeId, sourceId)
  const [params, setParams] = useSearchParams()

  if (overview.isPending) return <LoadingPanel className="h-72 rounded-xl" />
  if (overview.isError) {
    return (
      <FullPageMessage
        title="Nie udało się wczytać anomalii"
        action={{ label: 'Spróbuj ponownie', onClick: () => overview.refetch() }}
        inline
      />
    )
  }
  const { scopes, previousDate } = overview.data
  if (scopes.length === 0) {
    return <FullPageMessage title="Nie ma jeszcze różnic" description="Anomalie pojawią się po wgraniu list." inline />
  }
  const only = scopes.length === 1 ? scopes[0] : undefined
  const chosen = only ?? scopes.find((scope) => scope.regions === params.get('dzial'))
  const open = (regions: string | null) =>
    setParams((current) => {
      const next = new URLSearchParams(current)
      if (regions) next.set('dzial', regions)
      else next.delete('dzial')
      return next
    })

  return (
    <div className="grid gap-4">
      <PreviousDate
        key={previousDate ?? 'brak'}
        storeId={storeId}
        sourceId={sourceId}
        overview={overview.data}
        automatic={automatic}
      />
      {!overview.data.available && (
        <p className="text-sm text-muted-foreground">
          Analiza AI jest teraz wyłączona. Zapisane raporty można dalej czytać i drukować.
        </p>
      )}
      {chosen ? (
        <div className="grid gap-4">
          {!only && (
            <Button variant="ghost" size="sm" className="-ml-2 justify-self-start" onClick={() => open(null)}>
              <ChevronLeftIcon />
              Wszystkie działy
            </Button>
          )}
          <Department storeId={storeId} sourceId={sourceId} overview={overview.data} scope={chosen} />
        </div>
      ) : (
        [
          { title: 'Do sprawdzenia', items: scopes.filter((scope) => !scope.blocked || scope.report) },
          { title: 'Jeszcze nie do sprawdzenia', items: scopes.filter((scope) => scope.blocked && !scope.report) },
        ]
          .filter((group) => group.items.length > 0)
          .map((group, _index, groups) => (
            <section key={group.title} className="grid gap-2">
              {groups.length > 1 && <h3 className="font-semibold tracking-tight">{group.title}</h3>}
              <Card className="gap-0 divide-y overflow-hidden p-0">
                {group.items.map((scope) => (
                  <ScopeRow
                    key={scope.regions}
                    storeId={storeId}
                    sourceId={sourceId}
                    overview={overview.data}
                    scope={scope}
                    onOpen={() => open(scope.regions)}
                  />
                ))}
              </Card>
            </section>
          ))
      )}
    </div>
  )
}

/** Dzień poprzedniej inwentaryzacji: od niego liczą się przyjęcia, sprzedaż i protokoły. */
function PreviousDate({
  storeId,
  sourceId,
  overview,
  automatic,
}: {
  storeId: string
  sourceId: string
  overview: AnomalyOverview
  automatic: boolean
}) {
  const canEdit = useCanAny(['STOCKTAKE', 'INVENTORY_COUNT'], 'EDIT')
  const save = useSetPreviousDate(storeId, sourceId)
  const saved = overview.previousDate
  const [editing, setEditing] = useState(false)
  const [date, setDate] = useState(saved ?? overview.suggestedDate ?? '')
  const [checked, setChecked] = useState(false)

  if (saved && !editing) {
    return (
      <p className="flex flex-wrap items-center gap-x-2 text-sm text-muted-foreground tabular-nums">
        Poprzednia inwentaryzacja: {formatDocumentDate(saved)}
        {canEdit && (
          <Button variant="link" size="sm" className="h-auto p-0" onClick={() => setEditing(true)}>
            Zmień
          </Button>
        )}
      </p>
    )
  }
  if (!canEdit) {
    return (
      <p className="text-sm text-muted-foreground">
        Brakuje dnia poprzedniej inwentaryzacji. Wpisuje go osoba, która prowadzi inwentaryzację.
      </p>
    )
  }
  return (
    <Card className="max-w-xl gap-4 p-5">
      <div>
        <h3 className="font-semibold tracking-tight">Kiedy była poprzednia inwentaryzacja?</h3>
        <p className="mt-1 text-sm text-muted-foreground">
          Od tego dnia sprawdzimy przyjęcia, sprzedaż i protokoły. Wystarczy podać raz.
        </p>
      </div>
      <Form
        error={save.error ? message(save.error) : null}
        onSubmit={(event) => {
          event.preventDefault()
          setChecked(true)
          if (date) save.mutate(date, { onSuccess: () => setEditing(false) })
        }}
      >
        <DateField
          label="Poprzednia inwentaryzacja"
          value={date}
          max={addDays(overview.day, -1)}
          shortcuts={[]}
          error={checked && !date ? 'Wybierz dzień' : undefined}
          hint={!saved && overview.suggestedDate ? 'Podpowiedź z poprzedniej inwentaryzacji w programie.' : undefined}
          onChange={setDate}
        />
        <FormActions>
          <Button type="submit" size="lg" loading={save.isPending}>
            {automatic && overview.available ? 'Znajdź anomalie' : 'Zapisz'}
          </Button>
          {saved && (
            <Button type="button" size="lg" variant="outline" onClick={() => setEditing(false)}>
              Anuluj
            </Button>
          )}
        </FormActions>
      </Form>
    </Card>
  )
}

function StartButton({
  storeId,
  sourceId,
  overview,
  scope,
  onStarted,
}: {
  storeId: string
  sourceId: string
  overview: AnomalyOverview
  scope: AnomalyScope
  onStarted?: () => void
}) {
  const canEdit = useCanAny(['STOCKTAKE', 'INVENTORY_COUNT'], 'EDIT')
  const start = useStartAnomalies(storeId, sourceId)
  const current = scope.report?.status === 'DONE' && !scope.report.outdated
  if (!canEdit || !overview.available || !overview.previousDate || scope.blocked || current) return null
  if (scope.report?.status === 'RUNNING') return null
  return (
    <Button
      loading={start.isPending}
      onClick={() =>
        start.mutate(scope.regions, {
          onSuccess: onStarted,
          onError: (error) => toast.error(message(error)),
        })
      }
    >
      <SearchIcon />
      {scope.report?.status === 'DONE' ? 'Sprawdź ponownie' : 'Znajdź anomalie'}
    </Button>
  )
}

/** Dlaczego działu nie da się sprawdzić. */
function blockedText(scope: AnomalyScope) {
  if (scope.blocked === 'PRODUCTION') {
    return 'Mięso, drób i garmaż: różnice są tu z nierozliczonej produkcji, więc nie szukamy w nich anomalii.'
  }
  if (scope.blocked === 'NOT_FROZEN') return 'Anomalie sprawdzisz, gdy stany zostaną zatrzymane.'
  if (scope.blocked === 'NOT_COUNTED') {
    return `Policzono ${countFormat.format(scope.counted ?? 0)} z ${countFormat.format(scope.total ?? 0)} artykułów. Anomalie sprawdzisz od 80%.`
  }
  return null
}

function ScopeSummary({ scope }: { scope: AnomalyScope }) {
  return (
    <span className="tabular-nums">
      Artykułów z różnicą: {countFormat.format(scope.articleCount)}, razem{' '}
      <span className={cn('font-medium', differenceTone(scope.value))}>{signedMoney(scope.value)} zł</span>
    </span>
  )
}

function ScopeRow({
  storeId,
  sourceId,
  overview,
  scope,
  onOpen,
}: {
  storeId: string
  sourceId: string
  overview: AnomalyOverview
  scope: AnomalyScope
  onOpen: () => void
}) {
  const { report } = scope
  const blocked = blockedText(scope)
  return (
    <div className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3">
      <div className="min-w-0 flex-1 basis-64">
        <p className={cn('font-medium', blocked && !report && 'text-muted-foreground')}>{scope.name}</p>
        <p className="text-sm text-muted-foreground">{blocked ?? <ScopeSummary scope={scope} />}</p>
      </div>
      {report?.status === 'RUNNING' && (
        <span className="flex items-center gap-2 text-sm text-muted-foreground">
          <Spinner className="size-4" />
          Szukam anomalii
        </span>
      )}
      {report?.status === 'FAILED' && (
        <span className="text-sm font-medium text-destructive">Nie udało się, spróbuj ponownie</span>
      )}
      {report?.status === 'DONE' && report.outdated && (
        <span className="text-sm font-medium text-amber-900 dark:text-amber-200">Są nowsze dane</span>
      )}
      {report && report.status !== 'FAILED' ? (
        <Button variant="outline" onClick={onOpen}>
          Otwórz
          <ChevronRightIcon />
        </Button>
      ) : (
        <StartButton storeId={storeId} sourceId={sourceId} overview={overview} scope={scope} onStarted={onOpen} />
      )}
    </div>
  )
}

function Department({
  storeId,
  sourceId,
  overview,
  scope,
}: {
  storeId: string
  sourceId: string
  overview: AnomalyOverview
  scope: AnomalyScope
}) {
  const { report } = scope
  const blocked = blockedText(scope)
  const start = <StartButton storeId={storeId} sourceId={sourceId} overview={overview} scope={scope} />
  return (
    <section className="grid gap-4">
      <div>
        <h3 className="text-lg font-semibold tracking-tight">{scope.name}</h3>
        <p className="mt-0.5 text-sm text-muted-foreground">
          <ScopeSummary scope={scope} />
          {report?.status === 'DONE' && report.finishedAt && (
            <span className="tabular-nums">
              . Raport z {reportTime.format(new Date(report.finishedAt))}
              {report.createdBy ? `, ${report.createdBy}` : ''}
            </span>
          )}
        </p>
      </div>
      {blocked && <p className="rounded-lg bg-muted px-3 py-2.5 text-sm">{blocked}</p>}
      {report?.outdated && report.status === 'DONE' && !blocked && (
        <div className="flex flex-wrap items-center gap-x-3 gap-y-2 rounded-lg bg-amber-200 px-3 py-2.5 text-sm text-amber-950 dark:bg-amber-900/70 dark:text-amber-100">
          <p className="min-w-0 flex-1 basis-60">
            <strong className="font-semibold">Są nowsze dane.</strong> Różnice albo dzień poprzedniej inwentaryzacji
            zmieniły się od tego raportu.
          </p>
          {start}
        </div>
      )}
      {!report && !blocked && overview.previousDate && (
        <div className="grid justify-items-start gap-3">
          <p className="max-w-prose text-sm text-muted-foreground">
            Znajdziemy marki i artykuły, których różnice mają wspólną przyczynę: dostawę bez towaru, pominiętą półkę,
            zamieniony kod, zły protokół.
          </p>
          {start}
        </div>
      )}
      {report?.status === 'FAILED' && (
        <div className="grid justify-items-start gap-3">
          <p className="text-sm font-medium text-destructive">{report.error ?? 'Nie udało się przygotować raportu.'}</p>
          {start}
        </div>
      )}
      {report && report.status !== 'FAILED' && (
        <AnomalyReportView key={report.id} storeId={storeId} sourceId={sourceId} reportId={report.id} />
      )}
    </section>
  )
}

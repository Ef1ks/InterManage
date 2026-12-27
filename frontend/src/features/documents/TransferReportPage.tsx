import { useState } from 'react'
import { ChevronDownIcon, PrinterIcon } from 'lucide-react'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { countFormat, documentPaths, formatDocumentDate } from '@/features/documents/format'
import {
  MovementActions,
  MovementFacts,
  MovementLines,
  MovementStatusPill,
} from '@/features/documents/TransferMovementView'
import {
  type Direction,
  isUnresolved,
  movementQuery,
  type TransferMovement,
  transferReportPdfPath,
  useTransferReport,
} from '@/features/documents/transfers-api'
import { PERIOD_MODES } from '@/features/sales/periods'
import {
  FilterSwitch,
  ReportEmpty,
  ReportError,
  ReportFilterRow,
  ReportFilters,
  ReportHeader,
  ReportStats,
} from '@/features/sales/report-layout'
import { FilterGroup, StatTile } from '@/features/sales/report-parts'
import { MODE_PARAMS, PeriodPicker, useReportParams, useReportPeriod } from '@/features/sales/report-period'
import { ApiError, printFile } from '@/lib/api'
import { todayIso } from '@/lib/dates'
import { cn } from '@/lib/utils'

const DIRECTIONS = [
  { value: 'all', label: 'Wszystkie' },
  { value: 'ISSUED', label: 'Wydane' },
  { value: 'RECEIVED', label: 'Przyjęte' },
] as const

type DirectionFilter = (typeof DIRECTIONS)[number]['value']

const DIRECTION_PARAMS: Record<Direction, string> = { ISSUED: 'wydane', RECEIVED: 'przyjete' }

/** Raport MM: co wyszło do innych sklepów, co do nas przyszło i czego drugi sklep nie wprowadził. */
export function TransferReportPage({ storeId }: { storeId: string }) {
  const { params, update } = useReportParams()
  const period = useReportPeriod({ params, lastDate: todayIso(), defaultMode: 'month', customDays: 30, maxDays: 366 })
  const { mode, customError, range } = period
  const direction =
    (['ISSUED', 'RECEIVED'] as const).find((key) => DIRECTION_PARAMS[key] === params.get('kierunek')) ?? null
  const differences = params.get('roznice') === 'tak'
  const report = useTransferReport(storeId, range, !customError)
  const [printing, setPrinting] = useState(false)

  const inDirection = (report.data ?? []).filter(
    (movement) =>
      !direction || (direction === 'ISSUED' ? movement.fromStoreId === storeId : movement.toStoreId === storeId),
  )
  const shown = differences ? inDirection.filter(hasDifference) : inDirection
  const waiting = inDirection.filter(({ status }) => status === 'WAITING' || status === 'UNDERWAY').length
  const unresolved = inDirection.filter(isUnresolved).length

  const print = async () => {
    setPrinting(true)
    try {
      await printFile(transferReportPdfPath(storeId, range, direction, differences))
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się wydrukować raportu')
    } finally {
      setPrinting(false)
    }
  }

  return (
    <>
      <ReportHeader
        title="Raport MM"
        back={{ to: documentPaths.overview, label: 'Dokumenty' }}
        actions={
          <Button
            variant="outline"
            loading={printing}
            disabled={customError !== null || shown.length === 0}
            onClick={() => void print()}
          >
            <PrinterIcon data-icon="inline-start" />
            Drukuj
          </Button>
        }
      >
        Co wyszło do innego sklepu i co ten sklep u siebie przyjął. Raport widzą oba sklepy.
      </ReportHeader>
      <ReportFilters>
        <ReportFilterRow>
          <FilterGroup legend="Okres">
            <SegmentedField
              label="Okres"
              size="field"
              options={PERIOD_MODES}
              value={mode}
              onChange={(next) => update({ okres: MODE_PARAMS[next] })}
            />
          </FilterGroup>
          <FilterGroup legend="Data">
            <PeriodPicker period={period} update={update} lastDateLabel="Dziś" />
          </FilterGroup>
          <FilterGroup legend="Kierunek">
            <SegmentedField<DirectionFilter>
              label="Kierunek"
              size="field"
              options={[...DIRECTIONS]}
              value={direction ?? 'all'}
              onChange={(next) => update({ kierunek: next === 'all' ? null : DIRECTION_PARAMS[next] })}
            />
          </FilterGroup>
        </ReportFilterRow>
        <FilterSwitch
          label="Tylko różnice"
          description="Artykuły nieprzyjęte, przyjęte w innej ilości albo bez wydania"
          checked={differences}
          onCheckedChange={(checked) => update({ roznice: checked ? 'tak' : null })}
        />
      </ReportFilters>
      {customError ? (
        <ReportEmpty>{customError}</ReportEmpty>
      ) : report.isError ? (
        <ReportError onRetry={() => report.refetch()} error={report.error} />
      ) : !report.data ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : (
        <div className={cn('transition-opacity duration-150', report.isPlaceholderData && 'opacity-60')}>
          <ReportStats>
            <StatTile label="MM w okresie" value={countFormat.format(inDirection.length)} />
            <StatTile label="Czeka na przyjęcie" value={countFormat.format(waiting)} />
            <StatTile
              label="Do wyjaśnienia"
              value={countFormat.format(unresolved)}
              tone={unresolved > 0 ? 'bad' : 'good'}
            />
          </ReportStats>
          {shown.length === 0 ? (
            <ReportEmpty>{differences ? 'W tym okresie nie ma różnic.' : 'W tym okresie nie ma MM.'}</ReportEmpty>
          ) : (
            <ul className="grid grid-cols-1 gap-3">
              {shown.map((movement) => (
                <li key={movementQuery(movement)}>
                  <Movement storeId={storeId} movement={movement} onlyDifferences={differences} />
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </>
  )
}

const hasDifference = ({ status }: TransferMovement) => status === 'DIFFERENCE' || status === 'UNISSUED'

/** Jedna MM; ta z niewyjaśnioną różnicą jest od razu rozwinięta. */
function Movement({
  storeId,
  movement,
  onlyDifferences,
}: {
  storeId: string
  movement: TransferMovement
  onlyDifferences: boolean
}) {
  const [toggled, setToggled] = useState<boolean | null>(null)
  const open = toggled ?? isUnresolved(movement)
  const issuer = movement.fromStoreId === storeId
  const wrong = movement.lines.filter((line) => line.status !== 'WAITING' && line.difference !== 0).length
  return (
    <Card className="gap-0 overflow-hidden py-0">
      <button
        type="button"
        aria-expanded={open}
        onClick={() => setToggled(!open)}
        className="flex w-full flex-wrap items-center gap-x-4 gap-y-1 px-4 py-3 text-left tabular-nums transition-colors outline-none hover:bg-muted/60 focus-visible:bg-muted"
      >
        <ChevronDownIcon
          aria-hidden
          className={cn(
            'size-4 shrink-0 text-muted-foreground transition-transform duration-150',
            !open && '-rotate-90',
          )}
        />
        <span className="min-w-0 flex-1">
          <span className="block font-semibold wrap-anywhere">
            {issuer ? `Wydana do ${movement.toStore}` : `Od ${movement.fromStore}`}
          </span>
          <span className="block text-sm text-muted-foreground">
            {movement.number} · {formatDocumentDate(movement.date)} · pozycji: {movement.lines.length}
            {wrong > 0 && `, z różnicą: ${wrong}`}
          </span>
        </span>
        <MovementStatusPill movement={movement} />
      </button>
      {open && (
        <div className="border-t">
          <div className="grid gap-3 px-4 py-3">
            <MovementFacts movement={movement} />
            <MovementActions storeId={storeId} movement={movement} />
          </div>
          <MovementLines storeId={storeId} movement={movement} onlyDifferences={onlyDifferences} />
        </div>
      )}
    </Card>
  )
}

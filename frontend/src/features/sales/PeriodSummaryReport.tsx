import { createContext, Fragment, type ReactNode, useCallback, useContext, useMemo, useState } from 'react'
import { ChevronRightIcon, DownloadIcon, PrinterIcon, TriangleAlertIcon } from 'lucide-react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form'
import { ReportFreshness } from '@/components/ReportFreshness'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { formatMoney } from '@/features/documents/format'
import {
  type SalesChartTarget,
  usePeriodSummary,
  usePeriodSummaryChildren,
  usePeriodSummaryPdf,
  useProfitTargetProgress,
  useSalesReportsOverview,
} from '@/features/sales/api'
import { GoalProgress, ProfitTargetSettings } from '@/features/sales/ProfitTargets'
import { barClass, displayCode, LEVEL_STYLES } from '@/features/sales/nomenclature-levels'
import { ReportExportButtons } from '@/features/sales/report-export'
import {
  ReportEmpty,
  ReportError,
  ReportFilterRow,
  ReportFilters,
  ReportHeader,
  ReportStats,
  ReportToolbar,
} from '@/features/sales/report-layout'
import { ChartButton, FilterGroup, formatPercent, nomenclatureName } from '@/features/sales/report-parts'
import {
  lastCompleteDay,
  MODE_PARAMS,
  PeriodPicker,
  useReportParams,
  useReportPeriod,
} from '@/features/sales/report-period'
import { SalesChartDialog } from '@/features/sales/SalesChartDialog'
import type { TaskItemDraft } from '@/features/tasks/api'
import { taskMoney, taskNumber, useTaskPicks, useTaskSource, type TaskPicks } from '@/features/tasks/task-helpers'
import { TaskPickBox, TaskPicksBar } from '@/features/tasks/task-selection'
import { type DateRange, dayCount, daysLabel, formatRange, PERIOD_MODES, yearAgoRange } from '@/features/sales/periods'
import { ApiError } from '@/lib/api'
import type { PeriodSummary, PeriodSummaryFigures, PeriodSummaryLine, ProfitTargetProgress } from '@/lib/types'
import { matchesSearch } from '@/lib/search'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'
import { LoadingPanel } from '@/components/LoadingPanel'

/** Okres w adresie strony po polsku, jak w porównaniu sprzedaży. */

const budgetFormat = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 2 })

/**
 * Podsumowanie sprzedaży i strat za jeden okres (bez porównania), następca arkusza „kombajn”: rejony nomenklatury
 * w grupach z sumami, marża, straty z likwidacji i marża po stratach, obok budżet rejonu z Ustawień sklepu.
 * Procent w budżecie ma zielone tło, poza budżetem czerwone. Wydruk to PDF z serwera.
 */
export function PeriodSummaryReport({ storeId }: { storeId: string }) {
  const overview = useSalesReportsOverview(storeId)
  const { params, update } = useReportParams()

  const lastSaleDate = lastCompleteDay(overview.data?.lastSaleDate)
  const period = useReportPeriod({ params, lastDate: lastSaleDate, defaultMode: 'week', customDays: 7 })
  const { mode, customError, range } = period

  const ready = !!overview.data || overview.isError
  const { shown, loading, summary } = useSummaryData(storeId, range, ready && !customError)
  const pdf = usePeriodSummaryPdf(storeId)
  const onPdfError = (error: unknown) =>
    toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować wydruku')

  return (
    <>
      <ReportHeader
        title="Podsumowanie sprzedaży i strat"
        freshness={overview.data && <ReportFreshness generatedAt={overview.data.lastReportGeneratedAt} />}
        actions={
          <ProfitTargetSettings storeId={storeId} year={Number((customError ? lastSaleDate : range.to).slice(0, 4))} />
        }
      >
        Sprzedaż, marża i straty (likwidacje) rejonów w okresie, z porównaniem do tych samych dni rok temu, budżetem
        rejonów i celem roku.
      </ReportHeader>

      {/* Okres zależy od ostatniego dnia sprzedaży, więc wybór pokazuje się dopiero z nim (inaczej okres by przeskoczył). */}
      {!ready ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : (
        <>
          <ReportFilters
            hint={
              !customError && (
                <span className="tabular-nums">
                  <span className="font-medium text-foreground">{formatRange(range)}</span> ·{' '}
                  {daysLabel(dayCount(range))}
                </span>
              )
            }
          >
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
                <PeriodPicker period={period} update={update} />
              </FilterGroup>
            </ReportFilterRow>
          </ReportFilters>

          {customError ? null : summary.isError && !summary.isFetching ? (
            <ReportError error={summary.error} onRetry={() => summary.refetch()} />
          ) : !shown ? (
            <LoadingPanel className="h-96 rounded-xl" />
          ) : (
            <Summary
              storeId={storeId}
              data={shown}
              loading={loading}
              actions={
                <>
                  <Button
                    variant="outline"
                    size="lg"
                    loading={pdf.download.isPending}
                    disabled={!!customError}
                    onClick={() => pdf.download.mutate(range, { onError: onPdfError })}
                  >
                    <DownloadIcon />
                    Pobierz PDF
                  </Button>
                  <Button
                    variant="outline"
                    size="lg"
                    loading={pdf.print.isPending}
                    disabled={!!customError}
                    onClick={() => pdf.print.mutate(range, { onError: onPdfError })}
                  >
                    <PrinterIcon />
                    Drukuj
                  </Button>
                </>
              }
            />
          )}
        </>
      )}
    </>
  )
}

/** Wszystko, co pokazuje raport: okres, ten sam okres rok temu i cel roku. */
type SummaryData = {
  summary: PeriodSummary
  /** Nieudane zapytanie o rok temu = null. */
  yearAgo: PeriodSummary | null
  /** Bez celu roku = null. */
  progress: ProfitTargetProgress | null
}

/**
 * Okres, rok temu i cel roku pobierają się naraz, a raport pokazuje je dopiero razem, żeby kafelki nie dochodziły
 * po kolei. Przy zmianie okresu zostaje poprzedni komplet (przygaszony, `loading`), dopóki nie przyjdzie cały nowy.
 */
function useSummaryData(storeId: string, range: DateRange, enabled: boolean) {
  const yearAgoOf = useMemo(() => yearAgoRange(range), [range])
  const summary = usePeriodSummary(storeId, range, enabled)
  const yearAgo = usePeriodSummary(storeId, yearAgoOf, enabled)
  const progress = useProfitTargetProgress(storeId, range.to, enabled)

  const summarySettled = !!summary.data && !summary.isPlaceholderData
  // Rok temu i cel są dodatkiem: ich błąd nie blokuje raportu, tylko ich nie pokazuje.
  const yearAgoSettled = (!!yearAgo.data && !yearAgo.isPlaceholderData) || yearAgo.isError
  const progressSettled = !!progress.data || progress.isError
  const settled = enabled && summarySettled && yearAgoSettled && progressSettled

  const yearAgoData = yearAgoSettled && yearAgo.data && !yearAgo.isPlaceholderData ? yearAgo.data : null
  const next: SummaryData | null = settled
    ? {
        summary: summary.data!,
        yearAgo: yearAgoData,
        progress: progress.data?.target ? progress.data : null,
      }
    : null

  const [shown, setShown] = useState<SummaryData | null>(null)
  if (next && (shown?.summary !== next.summary || shown.yearAgo !== next.yearAgo || shown.progress !== next.progress)) {
    setShown(next)
  }
  return { shown: next ?? shown, loading: !settled, summary }
}

function Summary({
  storeId,
  data,
  loading,
  actions,
}: {
  storeId: string
  data: SummaryData
  loading: boolean
  actions: ReactNode
}) {
  const searchField = useSearchParamText('szukaj')
  const search = searchField.debounced
  const canEditBudgets = useCan('REPORT_PERIOD_SUMMARY', 'EDIT')
  const { summary, yearAgo: yearAgoSummary, progress } = data
  const total = summary.total
  // Wyszukiwanie zostawia same pasujące rejony, bez nagłówków i sum grup.
  const lines = useMemo(
    () =>
      search === ''
        ? summary.lines
        : summary.lines.filter(
            (line) =>
              line.kind === 'REGION' && matchesSearch([line.code, line.name && nomenclatureName(line.name)], search),
          ),
    [summary.lines, search],
  )
  const yearAgoRangeOf = useMemo(() => yearAgoRange({ from: summary.from, to: summary.to }), [summary.from, summary.to])
  const yearAgo = yearAgoSummary && yearAgoSummary.total.saleValueGross > 0 ? yearAgoSummary.total : null
  // Przy zmianie okresu przygasają tylko kafelki i tabela; reszta strony stoi.
  const dim = cn('transition-opacity duration-150', loading && 'pointer-events-none opacity-50')
  const goal = (target: number | null | undefined, achieved: number | null | undefined, strong?: boolean) =>
    progress && target != null && achieved != null ? (
      <GoalProgress year={progress.year} to={progress.to} target={target} achieved={achieved} strong={strong} />
    ) : null
  const [expanded, setExpanded] = useState<ReadonlySet<string>>(() => new Set())
  const [chart, setChart] = useState<SalesChartTarget | null>(null)
  const picks = useTaskPicks()
  const taskSource = useTaskSource('PERIOD_SUMMARY', 'Podsumowanie sprzedaży i strat')
  const toggle = useCallback(
    (key: string) =>
      setExpanded((current) => {
        const next = new Set(current)
        if (next.has(key)) {
          // Zwinięcie zwija też poziomy pod spodem.
          for (const item of current)
            if (item === key || (key !== UNASSIGNED_KEY && item.startsWith(key))) next.delete(item)
        } else {
          next.add(key)
        }
        return next
      }),
    [],
  )
  const tree = useMemo<Tree>(
    () => ({
      storeId,
      range: { from: summary.from, to: summary.to },
      storeGross: total.saleValueGross,
      expanded,
      toggle,
      openChart: setChart,
      picks,
    }),
    [storeId, summary.from, summary.to, total.saleValueGross, expanded, toggle, picks, setChart],
  )
  const warnings = [
    (!summary.lastSaleDate || summary.to > summary.lastSaleDate) &&
      `Sprzedaż jest wgrana ${summary.lastSaleDate ? `do ${formatRange({ from: summary.lastSaleDate, to: summary.lastSaleDate })}` : 'w ogóle nie jest wgrana'}, okres jest niepełny.`,
    (!summary.documentsCoveredUntil || summary.to > summary.documentsCoveredUntil) &&
      `Likwidacje są wgrane ${summary.documentsCoveredUntil ? `do ${formatRange({ from: summary.documentsCoveredUntil, to: summary.documentsCoveredUntil })}` : 'w ogóle nie są wgrane'}, straty mogą być niepełne.`,
  ].filter(Boolean) as string[]

  return (
    <>
      {warnings.length > 0 && (
        <div className="mb-4 flex gap-3 rounded-xl border border-amber-300 bg-amber-50 px-4 py-3 text-sm text-amber-900 dark:border-amber-500/40 dark:bg-amber-500/10 dark:text-amber-200">
          <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
          <div>
            {warnings.map((warning) => (
              <p key={warning}>{warning}</p>
            ))}
          </div>
        </div>
      )}

      <ReportStats aria-busy={loading} className={dim}>
        <YearTile
          label="Sprzedaż brutto"
          value={`${formatMoney(total.saleValueGross)} zł`}
          detail={`netto ${formatMoney(total.saleValueNet)} zł`}
          before={yearAgo && `${formatMoney(yearAgo.saleValueGross)} zł`}
          change={yearAgo && moneyChange(total.saleValueGross, yearAgo.saleValueGross)}
        />
        <YearTile
          label="Marża"
          value={formatPercent(total.marginPercent)}
          detail={`${formatMoney(total.marginValue)} zł`}
          before={yearAgo && `${formatPercent(yearAgo.marginPercent)} · ${formatMoney(yearAgo.marginValue)} zł`}
          change={yearAgo && pointChange(total.marginPercent, yearAgo.marginPercent)}
          goal={goal(progress?.target?.marginValue, progress?.marginValue)}
        />
        <YearTile
          label="Straty (likwidacje)"
          value={formatPercent(total.lossPercent)}
          detail={`${formatMoney(total.lossValue)} zł`}
          before={yearAgo && `${formatPercent(yearAgo.lossPercent)} · ${formatMoney(yearAgo.lossValue)} zł`}
          change={yearAgo && pointChange(total.lossPercent, yearAgo.lossPercent, true)}
        />
        <YearTile
          label="Marża po stratach"
          value={formatPercent(total.marginAfterLossesPercent)}
          detail={`${formatMoney(total.marginAfterLossesValue)} zł`}
          before={
            yearAgo &&
            `${formatPercent(yearAgo.marginAfterLossesPercent)} · ${formatMoney(yearAgo.marginAfterLossesValue)} zł`
          }
          change={yearAgo && pointChange(total.marginAfterLossesPercent, yearAgo.marginAfterLossesPercent)}
          goal={goal(progress?.target?.marginAfterLossesValue, progress?.marginAfterLossesValue, true)}
          strong
        />
      </ReportStats>
      {yearAgoRangeOf && (
        <p className="-mt-2 mb-4 text-xs text-muted-foreground tabular-nums">
          Rok temu: {formatRange(yearAgoRangeOf)} (te same dni tygodnia)
          {yearAgoSummary && !yearAgoSummary.lastSaleDate ? ', brak wgranej sprzedaży' : ''}
        </p>
      )}

      {!summary.budgetsSet && (
        <p className="mb-3 text-sm text-muted-foreground">
          Bez budżetu rejonów raport nie pokaże, gdzie marża jest za niska, a straty za wysokie.{' '}
          {canEditBudgets ? (
            <Link to="/ustawienia-sklepu/budzet" className="font-medium text-foreground underline underline-offset-4">
              Ustaw budżet w Ustawieniach sklepu
            </Link>
          ) : (
            'Budżet ustawia osoba z edycją sprzedaży w Ustawieniach sklepu.'
          )}
        </p>
      )}

      <ReportToolbar
        search={
          <SearchInput value={searchField.text} onChange={searchField.setText} placeholder="Szukaj: rejon, kod" />
        }
      >
        <ReportExportButtons
          storeId={storeId}
          print={false}
          disabled={lines.length === 0}
          table={() => ({
            title: 'Podsumowanie sprzedaży i strat',
            notes: [formatRange({ from: summary.from, to: summary.to })],
            columns: [
              {
                header: 'Rejon',
                width: 34,
                value: (row) =>
                  row.kind === 'TOTAL'
                    ? 'Razem sklep'
                    : `${'  '.repeat(row.line.depth)}${row.line.kind === 'SUBTOTAL' ? 'Razem ' : ''}${
                        row.line.code ? `${displayCode(row.line.code)} ` : ''
                      }${row.line.name ? nomenclatureName(row.line.name) : row.line.code === '' ? 'Bez nomenklatury' : ''}`,
              },
              { header: 'Sprzedaż netto', kind: 'money', value: (row) => row.figures?.saleValueNet },
              { header: 'Sprzedaż brutto', kind: 'money', value: (row) => row.figures?.saleValueGross },
              { header: 'Zakup FIFO', kind: 'money', value: (row) => row.figures?.costValue },
              { header: 'Marża zł', kind: 'money', value: (row) => row.figures?.marginValue },
              { header: 'Marża %', kind: 'percent', value: (row) => row.figures?.marginPercent },
              { header: 'Budżet marży %', kind: 'percent', value: (row) => row.line?.marginBudgetPercent },
              { header: 'Straty zł', kind: 'money', value: (row) => row.figures?.lossValue },
              { header: 'Straty %', kind: 'percent', value: (row) => row.figures?.lossPercent },
              { header: 'Max strat %', kind: 'percent', value: (row) => row.line?.maxLossPercent },
              { header: 'Marża po stratach zł', kind: 'money', value: (row) => row.figures?.marginAfterLossesValue },
              {
                header: 'Marża po stratach %',
                kind: 'percent',
                value: (row) => row.figures?.marginAfterLossesPercent,
              },
              { header: 'Udział %', kind: 'percent', value: (row) => row.figures?.sharePercent },
            ],
            rows: [
              ...lines.map((line) => ({ kind: 'LINE' as const, line, figures: line.figures })),
              { kind: 'TOTAL' as const, line: null, figures: total },
            ],
          })}
        />
        {actions}
      </ReportToolbar>

      {lines.length === 0 ? (
        <ReportEmpty>
          {search
            ? 'Żaden rejon nie pasuje do wyszukiwania.'
            : 'Brak sprzedaży i strat w tym okresie. Wybierz inny okres albo wgraj raport sprzedaży w Imporcie danych.'}
        </ReportEmpty>
      ) : (
        // Jeden pasek przewijania (strony): nagłówek kolumn klei się pod nagłówkiem aplikacji, „Razem” do dołu okna.
        // overflow-clip zamiast hidden, bo hidden robi z karty obszar przewijania i sticky przestaje działać. Na wąskim
        // ekranie tabela przewija się w bok we własnym obszarze (wtedy nagłówek klei się w nim).
        <Card aria-busy={loading} className={cn('overflow-clip py-0', dim)}>
          <div className="max-lg:overflow-x-auto">
            <table className="w-full text-sm tabular-nums">
              <TableHeader className="sticky top-0 z-20 bg-card shadow-[0_1px_0_var(--border)] lg:top-(--chrome-top)">
                <TableRow className="hover:bg-transparent">
                  <TableHead className="sticky left-0 z-10 min-w-56 bg-card pl-4">Rejon</TableHead>
                  <NumberHead>Sprzedaż netto</NumberHead>
                  <NumberHead>Sprzedaż brutto</NumberHead>
                  <NumberHead>Zakup FIFO</NumberHead>
                  <NumberHead>Marża</NumberHead>
                  <NumberHead>Straty</NumberHead>
                  <NumberHead>Marża po stratach</NumberHead>
                  <NumberHead className="pr-4">Udział</NumberHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                <TreeContext.Provider value={tree}>
                  {lines.map((line, index) => (
                    <SummaryRow key={index} line={line} />
                  ))}
                </TreeContext.Provider>
              </TableBody>
              <TableFooter className="sticky bottom-0 z-20 bg-foreground text-background shadow-[0_-1px_0_var(--border)]">
                <TableRow className="hover:bg-foreground">
                  <TableCell className="sticky left-0 z-10 bg-foreground py-3 pl-4 font-semibold">
                    Razem sklep
                  </TableCell>
                  <FigureCells figures={total} variant="total" />
                </TableRow>
              </TableFooter>
            </table>
          </div>
        </Card>
      )}

      <p className="mt-3 max-w-4xl text-xs leading-relaxed text-muted-foreground">
        Marża w % od sprzedaży brutto. Straty to likwidacje w cenach zakupu, w % od sprzedaży brutto. Marża po stratach
        = marża − straty, w % od sprzedaży brutto. Budżet marży i max strat ustawia się w Ustawieniach sklepu. Rejon
        rozwija się do rodzin, podrodzin i artykułów: sprzedaż według nomenklatury artykułu z kartoteki, straty według
        nomenklatury linii likwidacji.
      </p>

      <SalesChartDialog
        storeId={storeId}
        kind="sales"
        target={chart}
        filter={NO_FILTER}
        basis="gross"
        lastSaleDate={summary.lastSaleDate ?? summary.to}
        onClose={() => setChart(null)}
      />
      <TaskPicksBar picks={picks} title="Sprawdź sprzedaż i straty" source={taskSource} />
    </>
  )
}

/** Wcięcie poziomu grupy w rem (rozmiary interfejsu rosną z bazowym rem). */
const indent = (depth: number) => `${1 + depth * 1}rem`

function SummaryRow({ line }: { line: PeriodSummaryLine }) {
  if (line.kind === 'GROUP') {
    return (
      <TableRow className="hover:bg-transparent">
        <TableCell
          colSpan={9}
          className={cn(
            'pt-4 pb-1.5 text-xs font-semibold tracking-wide uppercase',
            line.depth === 0 ? 'bg-muted text-foreground' : 'text-muted-foreground',
          )}
          style={{ paddingLeft: indent(line.depth) }}
        >
          {line.name}
        </TableCell>
      </TableRow>
    )
  }
  if (line.kind === 'REGION' && line.code != null) return <RegionRow line={line} code={line.code} />
  return (
    <TableRow className="border-t-2 border-t-foreground/15 bg-muted/50 font-semibold hover:bg-muted/50">
      <TableCell
        className="sticky left-0 z-10 bg-muted py-2.5 pr-4 whitespace-normal"
        style={{ paddingLeft: indent(line.depth) }}
      >
        {line.name}
      </TableCell>
      <FigureCells figures={line.figures!} variant="subtotal" />
    </TableRow>
  )
}

/** Klucz rozwiniętego wiersza: kod nomenklatury (unikalny na wszystkich poziomach), a sprzedaż bez nomenklatury - "brak". */
const UNASSIGNED_KEY = 'brak'
const NO_FILTER: string[] = []

type Tree = {
  storeId: string
  range: DateRange
  /** Sprzedaż brutto sklepu, od której liczy się udział rozwiniętych pozycji. */
  storeGross: number
  expanded: ReadonlySet<string>
  toggle: (key: string) => void
  openChart: (target: SalesChartTarget) => void
  /** Zaznaczanie rejonów, rodzin, podrodzin i artykułów do zadania. */
  picks: TaskPicks
}

/** Pozycja zadania z wiersza podsumowania, z liczbami z chwili zaznaczenia. */
function summaryTaskItem(
  name: string,
  figures: PeriodSummaryFigures,
  article?: { itm8: string; ean: string | null },
): TaskItemDraft {
  const details = [
    `sprzedaż ${taskMoney(figures.saleValueGross)}`,
    figures.marginPercent !== null ? `marża ${taskNumber(figures.marginPercent, 1)}%` : null,
    figures.lossValue ? `straty ${taskMoney(figures.lossValue)}` : null,
    figures.lossPercent !== null && figures.lossValue ? `${taskNumber(figures.lossPercent, 1)}% sprzedaży` : null,
    figures.marginAfterLossesPercent !== null
      ? `po stratach ${taskNumber(figures.marginAfterLossesPercent, 1)}%`
      : null,
  ]
    .filter(Boolean)
    .join(' · ')
  return { itm8: article?.itm8 ?? null, ean: article?.ean ?? null, name, details }
}

const TreeContext = createContext<Tree | null>(null)

function useTree() {
  const tree = useContext(TreeContext)
  if (!tree) throw new Error('Wiersze podsumowania poza tabelą')
  return tree
}

/** Rejon z budżetem; rozwija się do rodzin (a „Bez nomenklatury” do artykułów), jak w porównaniu sprzedaży. */
function RegionRow({ line, code }: { line: PeriodSummaryLine; code: string }) {
  const { expanded, toggle, openChart, picks } = useTree()
  const key = code === '' ? UNASSIGNED_KEY : code
  const open = expanded.has(key)
  const name = code === '' ? 'Bez nomenklatury' : (line.name ?? 'Brak nazwy w nomenklaturze')
  return (
    <>
      <TableRow
        className={cn('cursor-pointer', open ? LEVEL_STYLES.REGION.open : 'bg-card hover:bg-muted')}
        onClick={() => toggle(key)}
      >
        <TableCell
          className={cn(
            'sticky left-0 z-10 bg-inherit py-2.5 pr-4 whitespace-normal',
            open && [barClass, LEVEL_STYLES.REGION.bar],
          )}
          style={{ paddingLeft: indent(line.depth) }}
        >
          <div className="flex items-start gap-1">
            <TaskPickBox
              picks={picks}
              pickKey={`REGION:${key}`}
              item={() => summaryTaskItem(code ? `${code} ${name}` : name, line.figures!)}
              label={name}
            />
            <ExpandButton open={open} onToggle={() => toggle(key)}>
              {code ? (
                <span className="flex min-w-0 items-baseline gap-2">
                  <span className="shrink-0 text-xs text-muted-foreground">{code}</span>
                  <span className={cn(open && 'font-semibold', !line.name && 'text-muted-foreground')}>{name}</span>
                </span>
              ) : (
                <span className="text-muted-foreground">{line.name}</span>
              )}
            </ExpandButton>
            <ChartButton
              onClick={() =>
                openChart(
                  code === ''
                    ? { kind: 'group', code: '', unassigned: true, name, levelLabel: 'Artykuły spoza kartoteki' }
                    : { kind: 'group', code, unassigned: false, name, levelLabel: `Rejon ${code}` },
                )
              }
            />
          </div>
        </TableCell>
        <FigureCells
          figures={line.figures!}
          marginBudget={line.marginBudgetPercent}
          maxLoss={line.maxLossPercent}
          variant="region"
        />
      </TableRow>
      {open && <LevelRows parent={code} unassigned={code === ''} depth={line.depth + 1} ancestors={[key]} />}
    </>
  )
}

/** Wiersze jednego poziomu pod rozwiniętym wierszem; rozwinięty wstawia pod sobą kolejny poziom. */
function LevelRows({
  parent,
  unassigned,
  depth,
  ancestors,
}: {
  parent: string
  unassigned: boolean
  depth: number
  /** Klucze rozwiniętych wierszy nad tym poziomem, od rejonu (linie prowadzące). */
  ancestors: string[]
}) {
  const { storeId, range, storeGross, expanded, toggle, openChart, picks } = useTree()
  const { data, isPending, isError, refetch } = usePeriodSummaryChildren(storeId, range, parent, unassigned)
  const baseDepth = depth - ancestors.length

  if (isPending) {
    return Array.from({ length: 2 }, (_, row) => (
      <TableRow key={row} className="hover:bg-transparent" aria-hidden>
        <TableCell className="py-3.5" style={{ paddingLeft: indent(depth) }}>
          <div className="h-3.5 w-40 loading-shimmer rounded-full" />
        </TableCell>
        {Array.from({ length: NUMBER_COLUMNS }, (_, column) => (
          <TableCell key={column}>
            <div className="ml-auto h-3.5 w-14 loading-shimmer rounded-full" />
          </TableCell>
        ))}
      </TableRow>
    ))
  }
  if (isError && !data) {
    return (
      <TableRow className="hover:bg-transparent">
        <TableCell
          colSpan={1 + NUMBER_COLUMNS}
          className="py-3 text-sm text-muted-foreground"
          style={{ paddingLeft: indent(depth) }}
        >
          Nie udało się wczytać.{' '}
          <button
            type="button"
            className="font-medium text-foreground underline underline-offset-4"
            onClick={() => refetch()}
          >
            Spróbuj ponownie
          </button>
        </TableCell>
      </TableRow>
    )
  }
  if (data.rows.length === 0) {
    return (
      <TableRow className="hover:bg-transparent">
        <TableCell
          colSpan={1 + NUMBER_COLUMNS}
          className="py-3 text-sm text-muted-foreground"
          style={{ paddingLeft: indent(depth) }}
        >
          Brak sprzedaży i strat w tym okresie.
        </TableCell>
      </TableRow>
    )
  }

  const level = data.level
  return data.rows.map((row) => {
    const style = level === 'PRODUCT' ? null : LEVEL_STYLES[level]
    const open = style != null && expanded.has(row.code)
    const name = row.name?.replace(/^\d+_/, '') ?? null
    const figures = {
      ...row.figures,
      sharePercent: storeGross ? (row.figures.saleValueGross * 100) / storeGross : null,
    }
    const label =
      style == null ? (
        <span className="min-w-0">
          <span className={cn('block', !row.name && 'text-muted-foreground')}>{row.name ?? 'Brak w kartotece'}</span>
          <span className="block text-xs text-muted-foreground">
            {[`ITM8 ${row.code}`, row.ean && `EAN ${row.ean}`, row.brand].filter(Boolean).join(' · ')}
          </span>
        </span>
      ) : (
        <span className="flex min-w-0 items-baseline gap-2">
          <span className="shrink-0 text-xs text-muted-foreground">{displayCode(row.code)}</span>
          <span className={cn(level === 'FAMILY' && 'font-medium', !name && 'text-muted-foreground')}>
            {name ?? 'Brak nazwy w nomenklaturze'}
          </span>
        </span>
      )
    return (
      <Fragment key={row.code}>
        <TableRow
          className={cn(style ? ['cursor-pointer', open ? style.open : style.row] : 'bg-card hover:bg-muted')}
          onClick={style ? () => toggle(row.code) : undefined}
        >
          <TableCell
            className={cn(
              'sticky left-0 z-10 bg-inherit py-2.5 pr-4 whitespace-normal',
              style && [barClass, style.bar],
            )}
            style={{ paddingLeft: indent(depth) }}
          >
            {/* Linie prowadzące: każdy poziom wyżej ma swoją pionową kreskę pod strzałką rodzica. */}
            {ancestors.map((ancestor, index) => (
              <span
                key={ancestor}
                aria-hidden
                className="absolute inset-y-0 w-px bg-foreground/15"
                style={{ left: `calc(${indent(baseDepth + index)} + 0.5rem)` }}
              />
            ))}
            <div className="flex items-start gap-1">
              <TaskPickBox
                picks={picks}
                pickKey={`${level}:${row.code}`}
                item={() =>
                  style
                    ? summaryTaskItem(`${displayCode(row.code)} ${name ?? 'Brak nazwy w nomenklaturze'}`, figures)
                    : summaryTaskItem(
                        [row.name ?? 'Brak w kartotece', row.brand].filter(Boolean).join(' · '),
                        figures,
                        { itm8: row.code, ean: row.ean ?? null },
                      )
                }
                label={style ? (name ?? row.code) : (row.name ?? row.code)}
              />
              {style ? (
                <ExpandButton open={open} onToggle={() => toggle(row.code)}>
                  {label}
                </ExpandButton>
              ) : (
                <div className="min-w-0 flex-1 pl-5.5">{label}</div>
              )}
              <ChartButton
                onClick={() =>
                  openChart(
                    style
                      ? {
                          kind: 'group',
                          code: row.code,
                          unassigned: false,
                          name: name ?? 'Brak nazwy w nomenklaturze',
                          levelLabel: `${style.label} ${displayCode(row.code)}`,
                        }
                      : { kind: 'article', itm8: row.code, name: row.name, ean: row.ean, brand: row.brand },
                  )
                }
              />
            </div>
          </TableCell>
          <FigureCells figures={figures} variant="region" />
        </TableRow>
        {open && (
          <LevelRows parent={row.code} unassigned={false} depth={depth + 1} ancestors={[...ancestors, row.code]} />
        )}
      </Fragment>
    )
  })
}

/** Liczba kolumn z liczbami (bez nazwy). */
const NUMBER_COLUMNS = 7

function ExpandButton({ open, onToggle, children }: { open: boolean; onToggle: () => void; children: ReactNode }) {
  return (
    <button
      type="button"
      aria-expanded={open}
      onClick={(event) => {
        event.stopPropagation()
        onToggle()
      }}
      className="flex min-w-0 flex-1 items-start gap-1.5 rounded-md text-left outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
    >
      <ChevronRightIcon
        aria-hidden
        className={cn(
          'mt-0.5 size-4 shrink-0 text-muted-foreground transition-transform duration-150 ease-out motion-reduce:transition-none',
          open && 'rotate-90 text-foreground',
        )}
      />
      {children}
    </button>
  )
}

function FigureCells({
  figures,
  marginBudget = null,
  maxLoss = null,
  variant,
}: {
  figures: PeriodSummaryFigures
  marginBudget?: number | null
  maxLoss?: number | null
  variant: 'region' | 'subtotal' | 'total'
}) {
  const total = variant === 'total'
  const muted = total ? 'text-background/70' : 'text-muted-foreground'
  // Względem budżetu: null = bez budżetu, true = w budżecie, false = poza nim.
  const marginOk = marginBudget == null || figures.marginPercent == null ? null : figures.marginPercent >= marginBudget
  const lossOk = maxLoss == null || figures.lossPercent == null ? null : figures.lossPercent <= maxLoss
  const cell = cn('py-2.5 text-right', total && 'font-semibold')

  return (
    <>
      <TableCell className={cell}>{formatMoney(figures.saleValueNet)}</TableCell>
      <TableCell className={cell}>{formatMoney(figures.saleValueGross)}</TableCell>
      <TableCell className={cn(cell, muted)}>{formatMoney(figures.costValue)}</TableCell>
      <TableCell className={cn(cell, BUDGET_CELL[String(marginOk)])}>
        {formatMoney(figures.marginValue)}
        <BudgetLine value={figures.marginPercent} ok={marginOk} budget={marginBudget} label="cel" muted={muted} />
      </TableCell>
      <TableCell className={cn(cell, BUDGET_CELL[String(lossOk)])}>
        {formatMoney(figures.lossValue)}
        <BudgetLine value={figures.lossPercent} ok={lossOk} budget={maxLoss} label="max" muted={muted} />
      </TableCell>
      <TableCell className={cn(cell, 'font-semibold')}>
        {formatMoney(figures.marginAfterLossesValue)}
        <span className={cn('block text-xs', muted)}>{formatPercent(figures.marginAfterLossesPercent)}</span>
      </TableCell>
      <TableCell className={cn(cell, 'pr-4', muted)}>{total ? '100%' : formatPercent(figures.sharePercent)}</TableCell>
    </>
  )
}

/** Tło komórki względem budżetu: zielone w budżecie, czerwone poza nim, bez tła, gdy budżetu nie ma. */
const BUDGET_CELL: Record<string, string> = {
  true: 'bg-emerald-50 dark:bg-emerald-500/10',
  false: 'bg-rose-50 dark:bg-rose-500/10',
  null: '',
}

/** Procent pod kwotą, z budżetem obok; w budżecie i poza nim pogrubiony w kolorze. */
function BudgetLine({
  value,
  ok,
  budget,
  label,
  muted,
}: {
  value: number | null
  ok: boolean | null
  budget: number | null
  label: string
  muted: string
}) {
  return (
    <span className="block text-xs font-normal">
      <span
        className={
          ok == null
            ? muted
            : ok
              ? 'font-semibold text-emerald-700 dark:text-emerald-400'
              : 'font-semibold text-rose-700 dark:text-rose-400'
        }
      >
        {formatPercent(value)}
      </span>
      {budget != null && (
        <span className={muted}>
          {' '}
          · {label} {budgetFormat.format(budget)}%
        </span>
      )}
    </span>
  )
}

function NumberHead({ children, hint, className }: { children: string; hint?: string; className?: string }) {
  return (
    <TableHead className={cn('h-auto py-2 text-right align-bottom whitespace-nowrap', className)}>
      {children}
      {hint && <span className="block text-xs font-normal text-muted-foreground">{hint}</span>}
    </TableHead>
  )
}

type Change = { label: string; tone: 'up' | 'down' | 'flat' }

const changeFormat = new Intl.NumberFormat('pl-PL', {
  minimumFractionDigits: 1,
  maximumFractionDigits: 1,
  signDisplay: 'exceptZero',
})

/** Zmiana kwoty rok do roku w %. */
function moneyChange(now: number, before: number): Change | null {
  if (!before) return null
  const percent = ((now - before) / Math.abs(before)) * 100
  return { label: `${changeFormat.format(percent)}%`, tone: toneOf(percent) }
}

/** Zmiana wskaźnika w punktach procentowych; przy stratach wzrost jest zły. */
function pointChange(now: number | null, before: number | null, lowerIsBetter = false): Change | null {
  if (now == null || before == null) return null
  const points = now - before
  return { label: `${changeFormat.format(points)} p.p.`, tone: toneOf(lowerIsBetter ? -points : points) }
}

function toneOf(value: number): Change['tone'] {
  return Math.abs(value) < 0.05 ? 'flat' : value > 0 ? 'up' : 'down'
}

/** Kafelek sumy okresu z tym samym okresem rok temu (364 dni, te same dni tygodnia) i zmianą. */
function YearTile({
  label,
  value,
  detail,
  before,
  change,
  goal,
  strong,
}: {
  label: string
  value: string
  detail: string
  before: string | null
  change: Change | null
  /** Postęp rocznego celu zysku (tylko kafelki marży, gdy sklep ma cel). */
  goal?: ReactNode
  strong?: boolean
}) {
  const muted = strong ? 'text-background/70' : 'text-muted-foreground'
  return (
    <Card className={cn('gap-1 p-4', strong && 'bg-foreground text-background ring-0')}>
      <p className={cn('text-sm', muted)}>{label}</p>
      <div className="flex flex-wrap items-baseline gap-x-2">
        <p className="text-2xl font-semibold tracking-tight tabular-nums">{value}</p>
        {change && (
          <span
            className={cn(
              'rounded-md px-1.5 py-0.5 text-xs font-semibold tabular-nums',
              change.tone === 'up' && 'bg-emerald-600 text-white',
              change.tone === 'down' && 'bg-red-600 text-white',
              change.tone === 'flat' && 'bg-muted text-muted-foreground',
            )}
          >
            {change.label}
          </span>
        )}
      </div>
      <p className={cn('text-sm tabular-nums', muted)}>{detail}</p>
      <p className={cn('mt-1 border-t pt-2 text-sm tabular-nums', muted, strong && 'border-background/20')}>
        rok temu {before ?? '–'}
      </p>
      {goal}
    </Card>
  )
}

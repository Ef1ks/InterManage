import { createContext, Fragment, type ReactNode, useContext, useMemo, useState } from 'react'
import { ChevronRightIcon, DownloadIcon, FileSpreadsheetIcon, ListIcon, PrinterIcon } from 'lucide-react'
import { toast } from 'sonner'

import { BackLink } from '@/components/BackLink'
import { useLoadMore } from '@/lib/use-load-more'
import { LST_FOLDER, lstFile, lstFileName } from '@/features/data-entry/lst-file'
import { ensureFolderAccess, saveToFolder } from '@/lib/saved-folders'
import { MultiComboboxField, NomenclatureTreeField, SegmentedField, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { ReportFreshness } from '@/components/ReportFreshness'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { formatMoney, formatQuantity } from '@/features/documents/format'
import {
  type PeriodSalesPrint,
  type PeriodSalesQuery,
  type SalesChartTarget,
  usePeriodSales,
  usePeriodSalesArticles,
  usePeriodSalesPeriods,
  usePeriodSalesPdf,
  useSalesNomenclatures,
  useSalesReportsOverview,
  useTurnoverSuppliers,
} from '@/features/sales/api'
import { barClass, displayCode, LEVEL_STYLES } from '@/features/sales/nomenclature-levels'
import { salesPaths } from '@/features/sales/paths'
import { dayCount, daysLabel, formatRange, PERIOD_MODES, PERIOD_SALES_MAX_DAYS } from '@/features/sales/periods'
import { ChartButton, formatPercent, nomenclatureName, StatTile } from '@/features/sales/report-parts'
import {
  lastCompleteDay,
  MODE_PARAMS,
  PeriodPicker,
  useReportParams,
  useReportPeriod,
} from '@/features/sales/report-period'
import { SalesChartDialog } from '@/features/sales/SalesChartDialog'
import { ApiError, saveBlob } from '@/lib/api'
import type {
  PeriodSalesBreakdown,
  PeriodSalesDepth,
  PeriodSalesFigures,
  PeriodSalesNode,
  PeriodSalesSlice,
  PeriodSalesWeekStart,
} from '@/lib/types'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

const DEPTHS: { value: PeriodSalesDepth; label: string; param: string }[] = [
  { value: 'REGION', label: 'Rejony', param: 'rejony' },
  { value: 'FAMILY', label: 'Rodziny', param: 'rodziny' },
  { value: 'SUBFAMILY', label: 'Podrodziny', param: 'podrodziny' },
  { value: 'ARTICLE', label: 'Artykuły', param: 'artykuly' },
]
const BREAKDOWNS: { value: PeriodSalesBreakdown; label: string; param: string | null }[] = [
  { value: 'NONE', label: 'Bez podziału', param: null },
  { value: 'DAY', label: 'Dni', param: 'dni' },
  { value: 'WEEK', label: 'Tygodnie', param: 'tygodnie' },
  { value: 'MONTH', label: 'Miesiące', param: 'miesiace' },
  { value: 'QUARTER', label: 'Kwartały', param: 'kwartaly' },
]
const WEEK_STARTS: { value: PeriodSalesWeekStart; label: string }[] = [
  { value: 'MONDAY', label: 'Poniedziałek – niedziela' },
  { value: 'THURSDAY', label: 'Czwartek – środa' },
]
/** Najwięcej okresów w podziale, jak `PeriodSalesService.MAX_SLICES`. */
const MAX_SLICES = 125
const DAY_MS = 86_400_000
const ISO_DAYS: Record<PeriodSalesWeekStart, number> = { MONDAY: 1, THURSDAY: 4 }

/** Liczba okresów podziału, jak `PeriodSlices.split` (pierwszy i ostatni przycięte do raportu). */
function sliceCount(
  range: { from: string; to: string },
  breakdown: PeriodSalesBreakdown,
  weekStart: PeriodSalesWeekStart,
) {
  const from = new Date(`${range.from}T00:00:00Z`)
  const to = new Date(`${range.to}T00:00:00Z`)
  if (Number.isNaN(from.getTime()) || Number.isNaN(to.getTime()) || to < from) return 0
  const months = (to.getUTCFullYear() - from.getUTCFullYear()) * 12 + to.getUTCMonth() - from.getUTCMonth()
  switch (breakdown) {
    case 'NONE':
      return 1
    case 'DAY':
      return Math.round((to.getTime() - from.getTime()) / DAY_MS) + 1
    case 'WEEK': {
      // Dni od początku tygodnia, w którym leży pierwszy dzień raportu.
      const offset = (from.getUTCDay() - ISO_DAYS[weekStart] + 7) % 7
      return Math.floor((Math.round((to.getTime() - from.getTime()) / DAY_MS) + offset) / 7) + 1
    }
    case 'MONTH':
      return months + 1
    case 'QUARTER':
      return (
        (to.getUTCFullYear() - from.getUTCFullYear()) * 4 +
        Math.floor(to.getUTCMonth() / 3) -
        Math.floor(from.getUTCMonth() / 3) +
        1
      )
  }
}

function OptionLabel({ children }: { children: ReactNode }) {
  return <span className="text-sm font-medium text-muted-foreground">{children}</span>
}

/** Klucz rozwiniętej pozycji „Bez nomenklatury”, jak `parent=brak` w API. */
const UNASSIGNED_KEY = 'brak'
/** {@code parent} wszystkich artykułów raportu bez nomenklatury, alfabetycznie (poziom „Artykuły”). */
const ALL_ARTICLES = 'wszystkie'
/** Ile wierszy płaskiej listy artykułów rysujemy na raz; kolejne przy przewijaniu. */
const ARTICLE_PAGE = 200
const NUMBER_COLUMNS = 7

const money = (value: number) => `${formatMoney(value)} zł`
const keyOf = (node: PeriodSalesNode) => (node.code === '' ? UNASSIGNED_KEY : node.code)
const indent = (depth: number) => `${1 + depth}rem`

/**
 * Sprzedaż za okres bez porównania: cała sprzedaż albo tylko wybrana nomenklatura, marki, dostawcy i wyszukane
 * artykuły, rozwijana od rejonu do artykułów. Wydruk schodzi do wybranego poziomu i ma tylko wyfiltrowaną sprzedaż.
 * Stan raportu jest w adresie.
 */
export function PeriodSalesReport({ storeId }: { storeId: string }) {
  const overview = useSalesReportsOverview(storeId)
  const nomenclatures = useSalesNomenclatures(storeId)
  const suppliers = useTurnoverSuppliers(storeId)
  const { params, update } = useReportParams()

  const lastSaleDate = lastCompleteDay(overview.data?.lastSaleDate)
  const period = useReportPeriod({
    params,
    lastDate: lastSaleDate,
    defaultMode: 'month',
    customDays: 30,
    maxDays: PERIOD_SALES_MAX_DAYS,
  })
  const { mode, customError, range } = period

  const filter = useMemo(() => [...new Set(params.getAll('nom'))].sort(), [params])
  const brands = useMemo(() => [...new Set(params.getAll('marka'))].sort(), [params])
  const supplierCodes = useMemo(() => [...new Set(params.getAll('dostawca'))].sort(), [params])
  const search = useSearchParamText('szukaj')
  const depth = DEPTHS.find((item) => item.param === params.get('wydruk'))?.value ?? 'FAMILY'
  const breakdown = BREAKDOWNS.find((item) => item.param === params.get('podzial'))?.value ?? 'NONE'
  const weekStart: PeriodSalesWeekStart = params.get('tydzien') === 'czw' ? 'THURSDAY' : 'MONDAY'

  const query: PeriodSalesQuery = {
    range,
    nomenclatures: filter,
    brands,
    suppliers: supplierCodes,
    query: search.debounced,
  }
  const report = usePeriodSales(storeId, query, !customError && !overview.isPending)
  const articleFilters = brands.length > 0 || supplierCodes.length > 0 || search.debounced.trim() !== ''
  const anyFilter = articleFilters || filter.length > 0

  const brandOptions = useMemo(() => {
    const known = report.data?.brands ?? []
    const names = new Set(known.map((brand) => brand.name))
    return [
      ...brands.filter((brand) => !names.has(brand)).map((brand) => ({ value: brand, label: brand })),
      ...known.map((brand) => ({ value: brand.name, label: brand.name, hint: `${brand.articleCount} art.` })),
    ]
  }, [report.data?.brands, brands])

  const pdf = usePeriodSalesPdf(storeId)
  const onPdfError = (error: unknown) =>
    toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować wydruku')
  const empty = !report.data || report.data.articleCount === 0
  const print: PeriodSalesPrint = { query, depth, breakdown, weekStart }
  const slices = sliceCount(range, breakdown, weekStart)
  const tooManySlices = slices > MAX_SLICES
  const showPeriods = breakdown !== 'NONE' && !tooManySlices && !customError

  // Okres podziału kliknięty w podglądzie: tylko tabela nomenklatury go pokazuje, kafelki i wydruk zostają przy
  // całym okresie. Zmiana okresu, filtrów albo podziału go zapomina (klucz).
  const focusKey = JSON.stringify([query, breakdown, weekStart])
  const [focusState, setFocus] = useState<{ key: string; slice: PeriodSalesSlice } | null>(null)
  const focus = showPeriods && focusState?.key === focusKey ? focusState.slice : null
  const focusQuery: PeriodSalesQuery = focus ? { ...query, range: { from: focus.from, to: focus.to } } : query
  const focusReport = usePeriodSales(storeId, focusQuery, focus != null)
  const table = focus ? focusReport : report

  // Plik .lst jak we wprowadzaniu danych: ten sam folder list EAN-ów, a bez niego pobranie.
  const saveLst = async () => {
    try {
      // Zgoda na zapis w folderze tylko zaraz po kliknięciu, zanim cokolwiek pójdzie do serwera.
      const folderReady = await ensureFolderAccess(LST_FOLDER.key)
      const eans = await pdf.eans.mutateAsync(query)
      if (eans.length === 0) {
        toast.error('Artykuły raportu nie mają EAN-ów')
        return
      }
      const fileName = lstFileName('SPRZEDAZ', `${query.range.from}_${query.range.to}`)
      if (folderReady) await saveToFolder(LST_FOLDER.key, fileName, lstFile(eans))
      else saveBlob(lstFile(eans), fileName)
      toast.success('Zapisano listę EAN-ów', {
        description: [
          `Kodów: ${eans.length}`,
          !folderReady &&
            'pobrany: folder list EAN-ów nie jest wybrany w tej przeglądarce (ustawienia zapisu we wprowadzaniu danych)',
        ]
          .filter(Boolean)
          .join(', '),
      })
    } catch (error) {
      toast.error(error instanceof Error ? error.message : 'Nie udało się zapisać listy EAN-ów')
    }
  }

  return (
    <>
      <span data-wide-page hidden />
      <BackLink to={salesPaths.overview}>Wszystkie raporty</BackLink>

      <div className="mb-4 flex flex-wrap items-center gap-x-3 gap-y-1">
        <h2 className="text-xl font-semibold tracking-tight">Sprzedaż za okres</h2>
        {overview.data && <ReportFreshness generatedAt={overview.data.lastReportGeneratedAt} />}
      </div>

      {/* Trzy grupy jedna pod drugą: okres, wyszukiwanie, filtry list. Pola w rzędzie mają ten sam układ
          (etykieta, pole, podpowiedź), więc wybrane pozycje rosną w dół bez rozsuwania sąsiadów. */}
      <Card className="mb-4 gap-0 p-0">
        <div className="flex flex-wrap items-start gap-3 p-4">
          <SegmentedField
            label="Okres"
            size="field"
            options={PERIOD_MODES}
            value={mode}
            onChange={(next) => update({ okres: MODE_PARAMS[next] })}
            className="overflow-x-auto"
          />
          <PeriodPicker period={period} update={update} />
        </div>

        <div className="border-t p-4">
          <TextField
            label="Szukaj artykułów"
            hint="Słowa z nazwy, marki, EAN albo ITM8, wszystkie naraz."
            value={search.text}
            onChange={(event) => search.setText(event.target.value)}
            className="sm:max-w-xl"
          />
        </div>

        <div className="grid items-start gap-x-4 gap-y-5 border-t p-4 md:grid-cols-2 xl:grid-cols-3">
          <NomenclatureTreeField
            label="Nomenklatura"
            hint="Rejony, rodziny albo podrodziny. Puste = cały sklep."
            options={nomenclatures.data}
            loading={nomenclatures.isPending}
            value={filter}
            onChange={(codes) => update({ nom: codes })}
          />
          <MultiComboboxField
            label="Marka"
            hint="Z kartoteki. Ta sama marka bywa zapisana różnie, wybierz wszystkie."
            options={brandOptions}
            value={brands}
            onChange={(next) => update({ marka: next })}
            placeholder={report.data ? 'Szukaj marki…' : 'Wczytuję marki…'}
          />
          <MultiComboboxField
            label="Dostawca"
            hint="Ostatni dostawca artykułu z przyjęć PZ. Puste = wszyscy."
            options={(suppliers.data ?? []).map((supplier) => ({
              value: supplier.code,
              label: `${supplier.code} ${supplier.name}`,
            }))}
            value={supplierCodes}
            onChange={(next) => update({ dostawca: next })}
            placeholder={suppliers.data?.length === 0 ? 'Brak przyjęć PZ' : 'Szukaj po kodzie albo nazwie…'}
            className="md:col-span-2 xl:col-span-1"
          />
        </div>

        {!customError && (
          <p className="border-t px-4 py-3 text-sm tabular-nums">
            <span className="font-medium">{formatRange(range)}</span>
            <span className="text-muted-foreground"> · {daysLabel(dayCount(range))}</span>
            {anyFilter && <span className="text-muted-foreground"> · tylko wyfiltrowana sprzedaż</span>}
          </p>
        )}
      </Card>

      {customError ? null : report.isError && !report.data ? (
        <Card className="items-center px-6 py-10 text-center">
          <p className="font-medium">Nie udało się policzyć sprzedaży</p>
          <Button variant="outline" onClick={() => report.refetch()}>
            Spróbuj ponownie
          </Button>
        </Card>
      ) : !report.data ? (
        <LoadingPanel className="h-72 rounded-xl" />
      ) : (
        <>
          <div className="mb-4 grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
            <StatTile
              label="Sprzedaż brutto"
              value={money(report.data.total.saleValueGross)}
              detail={`netto ${money(report.data.total.saleValueNet)}`}
              tone="strong"
            />
            <StatTile
              label="Marża"
              value={money(report.data.total.marginValue)}
              detail={formatPercent(report.data.total.marginPercent)}
            />
            <StatTile label="Zakup FIFO" value={money(report.data.total.costValue)} />
            <StatTile
              label="Artykułów ze sprzedażą"
              value={formatQuantity(report.data.articleCount)}
              detail={`ilość ${formatQuantity(report.data.total.quantity)}`}
            />
          </div>

          {/* Ustawienia po lewej (etykieta + wybór w jednej kolumnie), akcje po prawej: wybór zawsze stoi przy tym,
              co zmienia, a przyciski nie skaczą, gdy pojawia się wiersz tygodnia. */}
          <Card className="mb-4 gap-0 p-0 lg:flex-row">
            <div className="grid min-w-0 flex-1 gap-x-4 gap-y-3 p-4 sm:grid-cols-[7rem_minmax(0,1fr)] sm:items-center">
              <OptionLabel>Poziom</OptionLabel>
              <SegmentedField
                label="Poziom tabeli, wydruku i Excela"
                options={DEPTHS}
                value={depth}
                onChange={(next) => update({ wydruk: DEPTHS.find((item) => item.value === next)?.param ?? null })}
                className="overflow-x-auto"
              />
              <OptionLabel>Podział</OptionLabel>
              <SegmentedField
                label="Podział na okresy"
                options={BREAKDOWNS}
                value={breakdown}
                onChange={(next) => update({ podzial: BREAKDOWNS.find((item) => item.value === next)?.param ?? null })}
                className="overflow-x-auto"
              />
              {breakdown === 'WEEK' && (
                <>
                  <OptionLabel>Tydzień</OptionLabel>
                  <SegmentedField
                    label="Tydzień w podziale"
                    options={WEEK_STARTS}
                    value={weekStart}
                    onChange={(next) => update({ tydzien: next === 'THURSDAY' ? 'czw' : null })}
                    className="overflow-x-auto"
                  />
                </>
              )}
              <p className="text-xs text-muted-foreground sm:col-start-2">
                {breakdown === 'NONE'
                  ? depth === 'ARTICLE'
                    ? 'Wszystkie artykuły bez podziału na nomenklaturę, alfabetycznie. Wydruk i Excel tak samo.'
                    : 'Tabela otwiera się do wybranego poziomu. Wydruk i Excel mają ten sam okres, filtry i poziom.'
                  : 'Okresy widać niżej na stronie. Wydruk i Excel mają najpierw zestawienie okresów, potem tabelę każdego okresu ze sprzedażą (udział w okresie).'}
                {tooManySlices && (
                  <span className="text-amber-700 dark:text-amber-300">
                    {' '}
                    {formatQuantity(slices)} okresów to za dużo (najwyżej {MAX_SLICES}), wybierz dłuższy podział.
                  </span>
                )}
                {depth === 'ARTICLE' && report.data.articleCount > 2000 && (
                  <span className="text-amber-700 dark:text-amber-300">
                    {' '}
                    {formatQuantity(report.data.articleCount)} artykułów to długi wydruk, zawęź filtry.
                  </span>
                )}
              </p>
            </div>
            <div className="grid grid-cols-2 content-center gap-2 border-t p-4 lg:w-88 lg:border-t-0 lg:border-l">
              <Button
                size="lg"
                loading={pdf.print.isPending}
                disabled={empty || tooManySlices}
                onClick={() => pdf.print.mutate(print, { onError: onPdfError })}
              >
                <PrinterIcon />
                Drukuj
              </Button>
              <Button
                variant="outline"
                size="lg"
                loading={pdf.download.isPending}
                disabled={empty || tooManySlices}
                onClick={() => pdf.download.mutate(print, { onError: onPdfError })}
              >
                <DownloadIcon />
                Pobierz PDF
              </Button>
              <Button
                variant="outline"
                size="lg"
                loading={pdf.excel.isPending}
                disabled={empty || tooManySlices}
                onClick={() => pdf.excel.mutate(print, { onError: onPdfError })}
              >
                <FileSpreadsheetIcon />
                Excel
              </Button>
              <Button
                variant="outline"
                size="lg"
                loading={pdf.eans.isPending}
                disabled={empty}
                title="Lista EAN-ów wszystkich artykułów raportu (te same filtry, bez podziału), jak we wprowadzaniu danych"
                onClick={() => void saveLst()}
              >
                <ListIcon />
                Plik .lst
              </Button>
            </div>
          </Card>

          {showPeriods && (
            <PeriodBreakdown
              storeId={storeId}
              query={query}
              breakdown={breakdown}
              weekStart={weekStart}
              selected={focus?.from ?? null}
              onOpen={(slice) => setFocus(focus?.from === slice.from ? null : { key: focusKey, slice: slice })}
            />
          )}

          {focus && (
            <div className="mb-3 flex flex-wrap items-center gap-x-3 gap-y-2 rounded-xl bg-muted px-4 py-2.5 text-sm">
              <span>
                Tabela pokazuje <span className="font-medium">{focus.label}</span>
                <span className="text-muted-foreground"> · {formatRange({ from: focus.from, to: focus.to })}</span>
              </span>
              <Button variant="outline" size="sm" className="ml-auto" onClick={() => setFocus(null)}>
                Cały okres
              </Button>
            </div>
          )}

          {table.isError && !table.data ? (
            <Card className="items-center px-6 py-10 text-center">
              <p className="font-medium">Nie udało się policzyć sprzedaży</p>
              <Button variant="outline" onClick={() => table.refetch()}>
                Spróbuj ponownie
              </Button>
            </Card>
          ) : !table.data ? (
            <LoadingPanel className="h-72 rounded-xl" />
          ) : (
            <Results
              key={depth}
              depth={depth}
              storeId={storeId}
              query={focusQuery}
              regions={table.data.regions}
              total={table.data.total}
              groupCharts={!articleFilters}
              filter={filter}
              lastSaleDate={lastSaleDate}
              refreshing={table.isFetching}
            />
          )}
        </>
      )}
    </>
  )
}

/**
 * Podgląd podziału na stronie: te same okresy co na wydruku, z sumami i paskiem sprzedaży brutto względem
 * najlepszego okresu. Kliknięcie okresu pokazuje go w tabeli nomenklatury, drugie kliknięcie wraca do całego okresu.
 */
function PeriodBreakdown({
  storeId,
  query,
  breakdown,
  weekStart,
  selected,
  onOpen,
}: {
  storeId: string
  query: PeriodSalesQuery
  breakdown: PeriodSalesBreakdown
  weekStart: PeriodSalesWeekStart
  /** Początek okresu pokazanego w tabeli nomenklatury. */
  selected: string | null
  onOpen: (slice: PeriodSalesSlice) => void
}) {
  const periods = usePeriodSalesPeriods(storeId, query, breakdown, weekStart, true)

  if (periods.isError && !periods.data) {
    return (
      <Card className="mb-4 items-center px-6 py-8 text-center">
        <p className="font-medium">Nie udało się podzielić okresu</p>
        <Button variant="outline" onClick={() => periods.refetch()}>
          Spróbuj ponownie
        </Button>
      </Card>
    )
  }
  if (!periods.data) return <LoadingPanel className="mb-4 h-64 rounded-xl" />

  const slices = periods.data
  const totalGross = slices.reduce((sum, slice) => sum + slice.figures.saleValueGross, 0)
  const best = Math.max(0, ...slices.map((slice) => slice.figures.saleValueGross))

  return (
    <Card className={cn('mb-4 overflow-clip py-0 transition-opacity duration-150', periods.isFetching && 'opacity-60')}>
      <div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1 px-4 pt-4">
        <h3 className="font-semibold tracking-tight">Okresy</h3>
        <p className="text-xs text-muted-foreground">
          Kliknij okres, żeby pokazać go w tabeli niżej, i jeszcze raz, żeby wrócić do całości.
        </p>
      </div>
      <div className="max-h-[32rem] overflow-auto">
        <table className="w-full text-sm tabular-nums">
          <TableHeader className="sticky top-0 z-20 bg-card shadow-[0_1px_0_var(--border)]">
            <TableRow className="hover:bg-transparent">
              <TableHead className="sticky left-0 z-10 min-w-64 bg-card pl-4">Okres</TableHead>
              <NumberHead>Ilość</NumberHead>
              <NumberHead>Zakup FIFO</NumberHead>
              <NumberHead>Sprzedaż netto</NumberHead>
              <NumberHead>Sprzedaż brutto</NumberHead>
              <NumberHead>Marża</NumberHead>
              <NumberHead>Marża %</NumberHead>
              <NumberHead className="pr-4">Udział</NumberHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {slices.map((slice) => {
              const empty = slice.articleCount === 0
              const active = slice.from === selected
              const width = best > 0 ? (slice.figures.saleValueGross * 100) / best : 0
              return (
                <TableRow
                  key={slice.from}
                  className={cn(
                    'cursor-pointer',
                    empty && 'text-muted-foreground',
                    active && 'bg-muted font-medium hover:bg-muted',
                  )}
                  onClick={() => onOpen(slice)}
                >
                  <TableCell className="sticky left-0 z-10 bg-inherit py-2 pr-4 pl-4">
                    <button
                      type="button"
                      aria-pressed={active}
                      onClick={(event) => {
                        event.stopPropagation()
                        onOpen(slice)
                      }}
                      className="grid w-full gap-1.5 rounded-md text-left outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
                    >
                      <span className="flex items-baseline gap-2">
                        <span className="font-medium">{slice.label}</span>
                        <span className="text-xs text-muted-foreground">
                          {empty ? 'bez sprzedaży' : `${formatQuantity(slice.articleCount)} art.`}
                        </span>
                      </span>
                      <span aria-hidden className="h-1 w-full max-w-56 overflow-hidden rounded-full bg-muted">
                        <span
                          className="block h-full origin-left rounded-full bg-foreground/70"
                          style={{ transform: `scaleX(${width / 100})` }}
                        />
                      </span>
                    </button>
                  </TableCell>
                  <FigureCells figures={slice.figures} totalGross={totalGross} />
                </TableRow>
              )
            })}
          </TableBody>
        </table>
      </div>
    </Card>
  )
}

type Tree = {
  storeId: string
  query: PeriodSalesQuery
  totalGross: number
  expanded: ReadonlySet<string>
  toggle: (key: string) => void
  openChart?: (target: SalesChartTarget) => void
  /** Wykres grupy liczy całą sprzedaż nomenklatury, więc przy filtrze marki, dostawcy albo wyszukiwania go nie ma. */
  groupCharts: boolean
}

const TreeContext = createContext<Tree | null>(null)

function useTree() {
  const tree = useContext(TreeContext)
  if (!tree) throw new Error('Wiersze sprzedaży poza tabelą')
  return tree
}

/** Klucze wierszy rozwiniętych od razu dla poziomu: rejony pokazują rodziny, rodziny podrodziny. */
function expandedFor(depth: PeriodSalesDepth, regions: PeriodSalesNode[]) {
  const keys = new Set<string>()
  if (regions.length === 1) keys.add(keyOf(regions[0]))
  if (depth === 'REGION' || depth === 'ARTICLE') return keys
  for (const region of regions) {
    if (region.code === '') continue
    keys.add(region.code)
    if (depth === 'SUBFAMILY') region.children.forEach((family) => keys.add(family.code))
  }
  return keys
}

function Results({
  depth,
  storeId,
  query,
  regions,
  total,
  groupCharts,
  filter,
  lastSaleDate,
  refreshing,
}: {
  depth: PeriodSalesDepth
  storeId: string
  query: PeriodSalesQuery
  regions: PeriodSalesNode[]
  total: PeriodSalesFigures
  groupCharts: boolean
  filter: string[]
  lastSaleDate: string
  refreshing: boolean
}) {
  // Tabela otwiera się od razu do wybranego poziomu (zmiana poziomu tworzy ją od nowa, `key`), a jeden rejon
  // (np. wybrana nomenklatura) zawsze jest rozwinięty.
  const [expanded, setExpanded] = useState<ReadonlySet<string>>(() => expandedFor(depth, regions))
  const [chart, setChart] = useState<SalesChartTarget | null>(null)
  const toggle = (key: string) =>
    setExpanded((previous) => {
      const next = new Set(previous)
      if (!next.delete(key)) next.add(key)
      return next
    })

  if (regions.length === 0) {
    return (
      <Card className="items-center px-6 py-10 text-center">
        <p className="font-medium">Brak sprzedaży</p>
        <p className="text-sm text-muted-foreground">W tym okresie żaden artykuł nie spełnia filtrów.</p>
      </Card>
    )
  }

  const tree: Tree = {
    storeId,
    query,
    totalGross: total.saleValueGross,
    expanded,
    toggle,
    openChart: setChart,
    groupCharts,
  }

  return (
    <div className={cn('transition-opacity duration-150', refreshing && 'opacity-60')}>
      {/* overflow-clip zamiast hidden, żeby nagłówek i „Razem” kleiły się do okna. */}
      <Card className="overflow-clip py-0">
        <div className="max-lg:overflow-x-auto">
          <table className="w-full text-sm tabular-nums">
            <TableHeader className="sticky top-0 z-20 bg-card shadow-[0_1px_0_var(--border)] lg:top-(--chrome-top)">
              <TableRow className="hover:bg-transparent">
                <TableHead className="sticky left-0 z-10 min-w-64 bg-card pl-4">
                  {depth === 'ARTICLE' ? 'Artykuł' : 'Pozycja'}
                </TableHead>
                <NumberHead>Ilość</NumberHead>
                <NumberHead>Zakup FIFO</NumberHead>
                <NumberHead>Sprzedaż netto</NumberHead>
                <NumberHead>Sprzedaż brutto</NumberHead>
                <NumberHead>Marża</NumberHead>
                <NumberHead>Marża %</NumberHead>
                <NumberHead className="pr-4">Udział</NumberHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              <TreeContext.Provider value={tree}>
                {depth === 'ARTICLE' ? (
                  <ArticleRows parent={ALL_ARTICLES} depth={0} flat />
                ) : (
                  regions.map((region) => <NodeRow key={keyOf(region)} node={region} depth={0} />)
                )}
              </TreeContext.Provider>
            </TableBody>
            <TableFooter className="sticky bottom-0 z-20 bg-foreground text-background shadow-[0_-1px_0_var(--border)]">
              <TableRow className="hover:bg-foreground">
                <TableCell className="sticky left-0 z-10 bg-foreground py-3 pl-4 font-semibold">Razem</TableCell>
                <FigureCells figures={total} totalGross={total.saleValueGross} strong />
              </TableRow>
            </TableFooter>
          </table>
        </div>
      </Card>

      <SalesChartDialog
        storeId={storeId}
        kind="sales"
        target={chart}
        filter={filter}
        basis="gross"
        lastSaleDate={lastSaleDate}
        onClose={() => setChart(null)}
      />
    </div>
  )
}

function NodeRow({ node, depth }: { node: PeriodSalesNode; depth: number }) {
  const { expanded, toggle, openChart, groupCharts, totalGross } = useTree()
  const key = keyOf(node)
  const open = expanded.has(key)
  const style = LEVEL_STYLES[node.level]
  const unassigned = node.code === ''
  const name = unassigned ? 'Bez nomenklatury' : node.name ? nomenclatureName(node.name) : 'Brak nazwy w nomenklaturze'
  const leaf = unassigned || node.level === 'SUBFAMILY'
  return (
    <>
      <TableRow className={cn('cursor-pointer', open ? style.open : style.row)} onClick={() => toggle(key)}>
        <TableCell
          className={cn('sticky left-0 z-10 bg-inherit py-2.5 pr-4 whitespace-normal', barClass, style.bar)}
          style={{ paddingLeft: indent(depth) }}
        >
          <div className="flex items-start gap-1">
            <ExpandButton open={open} onToggle={() => toggle(key)}>
              <span className="flex min-w-0 items-baseline gap-2">
                {!unassigned && (
                  <span className="shrink-0 text-xs text-muted-foreground">{displayCode(node.code)}</span>
                )}
                <span
                  className={cn(node.level !== 'SUBFAMILY' && 'font-medium', !node.name && 'text-muted-foreground')}
                >
                  {name}
                </span>
                <span className="shrink-0 text-xs text-muted-foreground">{formatQuantity(node.articleCount)} art.</span>
              </span>
            </ExpandButton>
            {groupCharts && openChart && (
              <ChartButton
                onClick={() =>
                  openChart({
                    kind: 'group',
                    code: node.code,
                    unassigned,
                    name,
                    levelLabel: unassigned ? 'Artykuły spoza kartoteki' : `${style.label} ${displayCode(node.code)}`,
                  })
                }
              />
            )}
          </div>
        </TableCell>
        <FigureCells figures={node.figures} totalGross={totalGross} strong={node.level === 'REGION'} />
      </TableRow>
      {open &&
        (leaf ? (
          <ArticleRows parent={key} depth={depth + 1} />
        ) : (
          node.children.map((child) => <NodeRow key={keyOf(child)} node={child} depth={depth + 1} />)
        ))}
    </>
  )
}

/** Artykuły podrodziny pod jej wierszem albo ({@code flat}) wszystkie artykuły raportu alfabetycznie, porcjami. */
function ArticleRows({ parent, depth, flat }: { parent: string; depth: number; flat?: boolean }) {
  const { storeId, query, totalGross, openChart } = useTree()
  const { data, isPending, isError, refetch } = usePeriodSalesArticles(storeId, query, parent)
  const [shown, setShown] = useState(ARTICLE_PAGE)
  const visible = flat && data ? data.slice(0, shown) : data
  const hasMore = !!flat && !!data && shown < data.length
  const more = useLoadMore<HTMLTableRowElement>(
    () => setShown((count) => count + ARTICLE_PAGE),
    hasMore,
    visible?.length ?? 0,
  )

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
  if (isError || !data) {
    return (
      <TableRow className="hover:bg-transparent">
        <TableCell
          colSpan={1 + NUMBER_COLUMNS}
          className="py-3 text-sm text-muted-foreground"
          style={{ paddingLeft: indent(depth) }}
        >
          Nie udało się wczytać artykułów.{' '}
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
  if (flat && data.length === 0) {
    return (
      <TableRow className="hover:bg-transparent">
        <TableCell colSpan={1 + NUMBER_COLUMNS} className="py-6 text-center text-sm text-muted-foreground">
          Brak artykułów ze sprzedażą.
        </TableCell>
      </TableRow>
    )
  }
  const rows = (visible ?? []).map((article, index) => (
    <Fragment key={article.itm8}>
      <TableRow className={cn('bg-card hover:bg-muted', index % 2 === 1 && 'bg-muted/40')}>
        <TableCell
          className="sticky left-0 z-10 bg-inherit py-2 pr-4 whitespace-normal"
          style={{ paddingLeft: indent(depth) }}
        >
          <div className={cn('flex items-start gap-1', !flat && 'pl-5.5')}>
            <span className="min-w-0 flex-1">
              <span className={cn('block', !article.name && 'text-muted-foreground')}>
                {article.name ?? 'Brak w kartotece'}
              </span>
              <span className="block text-xs text-muted-foreground">
                {[`ITM8 ${article.itm8}`, article.ean && `EAN ${article.ean}`, article.brand]
                  .filter(Boolean)
                  .join(' · ')}
              </span>
            </span>
            {openChart && (
              <ChartButton
                onClick={() =>
                  openChart({
                    kind: 'article',
                    itm8: article.itm8,
                    name: article.name,
                    ean: article.ean,
                    brand: article.brand,
                  })
                }
              />
            )}
          </div>
        </TableCell>
        <FigureCells figures={article.figures} totalGross={totalGross} />
      </TableRow>
    </Fragment>
  ))
  if (!hasMore) return rows
  return (
    <>
      {rows}
      <TableRow ref={more} aria-hidden className="hover:bg-transparent">
        <TableCell colSpan={1 + NUMBER_COLUMNS} className="py-2">
          <div className="h-4 loading-shimmer rounded" />
        </TableCell>
      </TableRow>
    </>
  )
}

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
  totalGross,
  strong,
}: {
  figures: PeriodSalesFigures
  totalGross: number
  strong?: boolean
}) {
  const share = totalGross ? (figures.saleValueGross * 100) / totalGross : null
  const cell = cn('px-3 py-2.5 text-right whitespace-nowrap', strong && 'font-semibold')
  return (
    <>
      <td className={cell}>{formatQuantity(figures.quantity)}</td>
      <td className={cell}>{money(figures.costValue)}</td>
      <td className={cell}>{money(figures.saleValueNet)}</td>
      <td className={cell}>{money(figures.saleValueGross)}</td>
      <td className={cell}>{money(figures.marginValue)}</td>
      <td className={cell}>{formatPercent(figures.marginPercent)}</td>
      <td className={cn(cell, 'pr-4')}>{formatPercent(share)}</td>
    </>
  )
}

function NumberHead({ children, className }: { children: string; className?: string }) {
  return <TableHead className={cn('text-right whitespace-nowrap', className)}>{children}</TableHead>
}

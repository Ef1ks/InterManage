import { createContext, Fragment, type ReactNode, useContext, useMemo, useState } from 'react'
import { ChevronRightIcon, DownloadIcon, FileSpreadsheetIcon, ListIcon, PrinterIcon } from 'lucide-react'
import { toast } from 'sonner'

import { useLoadMore } from '@/lib/use-load-more'
import { LST_FOLDER, lstFile, lstFileName } from '@/features/data-entry/lst-file'
import { ensureFolderAccess, saveToFolder } from '@/lib/saved-folders'
import { MultiComboboxField, NomenclatureTreeField, SegmentedField, SelectField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { ReportFreshness } from '@/components/ReportFreshness'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { ArticleLinkButton, ReportArticleLinks } from '@/features/article-links/ReportArticleLinks'
import { formatMoney, formatQuantity } from '@/features/documents/format'
import {
  type PeriodSalesPrint,
  type PeriodSalesQuery,
  type SalesChartTarget,
  usePeriodSales,
  usePeriodSalesArticles,
  usePeriodSalesPeriods,
  usePeriodSalesPdf,
  useCounterStores,
  useSalesNomenclatures,
  useSalesReportsOverview,
  useTurnoverSuppliers,
} from '@/features/sales/api'
import { barClass, displayCode, LEVEL_STYLES } from '@/features/sales/nomenclature-levels'
import {
  ReportError,
  ReportFilterGrid,
  ReportFilterRow,
  ReportFilters,
  ReportHeader,
  ReportStats,
  ReportToolbar,
} from '@/features/sales/report-layout'
import { dayCount, daysLabel, formatRange, PERIOD_MODES, PERIOD_SALES_MAX_DAYS } from '@/features/sales/periods'
import { ChartButton, FilterGroup, formatPercent, nomenclatureName, StatTile } from '@/features/sales/report-parts'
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
  CounterStoreOption,
  PeriodSalesBreakdown,
  PeriodSalesDepth,
  PeriodSalesFigures,
  PeriodSalesNode,
  PeriodSalesSlice,
  PeriodSalesStore,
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

/** Klucz rozwiniętej pozycji „Bez nomenklatury”, jak `parent=brak` w API. */
const UNASSIGNED_KEY = 'brak'
/** {@code parent} wszystkich artykułów raportu bez nomenklatury, alfabetycznie (poziom „Artykuły”). */
const ALL_ARTICLES = 'wszystkie'
/** Ile wierszy płaskiej listy artykułów rysujemy na raz; kolejne przy przewijaniu. */
const ARTICLE_PAGE = 200
const NUMBER_COLUMNS = 7
/** Kolumny liczb przy porównaniu ze sklepem: ilość (2), sprzedaż brutto (3), marża % (3). */
const COMPARE_COLUMNS = 8
/** Wartość listy sklepów bez porównania (pusty tekst SelectField traktuje jak brak wyboru). */
const NO_STORE = 'brak'
/** Ile sklepów można złączyć z bieżącym (`PeriodSalesService.MAX_JOINED_STORES` bez niego). */
const MAX_JOINED = 9

const money = (value: number) => `${formatMoney(value)} zł`
const wholeFormat = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 0 })
const signedFormat = new Intl.NumberFormat('pl-PL', {
  minimumFractionDigits: 1,
  maximumFractionDigits: 1,
  signDisplay: 'exceptZero',
})
/** O ile % u nas więcej (minus = mniej) niż w sklepie porównania; bez jego sprzedaży procentu nie ma. */
const percentAhead = (ours: number, theirs: number) => (theirs ? ((ours - theirs) * 100) / theirs : null)
/** Różnica marży w punktach procentowych: nasza minus jego. */
const pointsAhead = (ours: number | null, theirs: number | null) =>
  ours == null || theirs == null ? null : ours - theirs
const signed = (value: number | null, unit: string) => (value == null ? '–' : `${signedFormat.format(value)}${unit}`)
const aheadClass = (value: number | null) =>
  value == null || Math.abs(value) < 0.05
    ? 'text-muted-foreground'
    : value > 0
      ? 'text-emerald-700 dark:text-emerald-300'
      : 'text-red-700 dark:text-red-300'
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
  const storeOptions = useCounterStores(storeId)
  const { params, update } = useReportParams()
  const joinStores = useMemo(() => {
    const wanted = params.getAll('razem')
    return (storeOptions.data ?? [])
      .map((option) => option.id)
      .filter((id) => wanted.includes(id))
      .slice(0, MAX_JOINED)
  }, [params, storeOptions.data])
  const joined = joinStores.length > 0
  const linkStores = (storeOptions.data ?? []).filter((option) =>
    joined ? joinStores.includes(option.id) : option.id === params.get('sklep'),
  )
  const otherStore = joined ? null : (storeOptions.data?.find((option) => option.id === params.get('sklep')) ?? null)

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
    compareStore: otherStore?.id ?? null,
    joinStores,
  }
  // Sklepy z adresu czekają na listę sklepów, żeby nie liczyć raportu dwa razy (bez nich i z nimi).
  const storesReady = (!params.get('sklep') && !params.get('razem')) || !storeOptions.isPending
  const report = usePeriodSales(storeId, query, !customError && !overview.isPending && storesReady)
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
  const otherTotal = otherStore ? (report.data?.otherTotal ?? null) : null
  const noSales = empty && !(report.data?.otherArticleCount ?? 0)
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
      <ReportHeader
        title="Sprzedaż za okres"
        freshness={overview.data && <ReportFreshness generatedAt={overview.data.lastReportGeneratedAt} />}
      >
        Cała sprzedaż albo tylko wybrana nomenklatura, marki, dostawcy i wyszukane artykuły, rozwijana od rejonu do
        artykułów. Wydruk i Excel mają ten sam okres, filtry i poziom.
      </ReportHeader>

      <ReportFilters
        hint={
          !customError && (
            <span className="tabular-nums">
              <span className="font-medium text-foreground">{formatRange(range)}</span> · {daysLabel(dayCount(range))}
              {anyFilter && <> · tylko wyfiltrowana sprzedaż</>}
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
          {(storeOptions.data?.length ?? 0) > 0 && (
            <FilterGroup legend="Porównaj ze sklepem">
              <SelectField
                label="Sklep do porównania"
                options={[
                  { value: NO_STORE, label: 'Bez porównania' },
                  ...(storeOptions.data ?? []).map((option) => ({
                    value: option.id,
                    label: `${option.number} ${option.name}${option.partner ? ' (zaprzyjaźniony)' : ''}`,
                  })),
                ]}
                value={otherStore?.id ?? NO_STORE}
                onChange={(id) => update({ sklep: id === NO_STORE ? null : id, razem: null })}
                className="w-full sm:w-72"
              />
            </FilterGroup>
          )}
        </ReportFilterRow>
        {(storeOptions.data?.length ?? 0) > 0 && (
          <ReportFilterGrid>
            <FilterGroup legend="Połącz ze sklepami">
              <MultiComboboxField
                label="Połącz ze sklepami"
                hideLabel
                hint="Raport pokaże łączną sprzedaż tego sklepu i wybranych. Puste = tylko ten sklep."
                options={(storeOptions.data ?? []).map((option) => ({
                  value: option.id,
                  label: `${option.number} ${option.name}`,
                  hint: option.partner ? 'zaprzyjaźniony' : undefined,
                }))}
                value={joinStores}
                onChange={(ids) => {
                  if (ids.length > MAX_JOINED) toast.warning(`Połączyć można najwyżej ${MAX_JOINED} sklepów z tym.`)
                  update({ razem: ids.slice(0, MAX_JOINED), sklep: null })
                }}
                commitDelay={500}
                placeholder="Wybierz sklepy…"
              />
            </FilterGroup>
          </ReportFilterGrid>
        )}
        <ReportFilterRow>
          <FilterGroup legend="Poziom tabeli, wydruku i Excela">
            <SegmentedField
              label="Poziom tabeli, wydruku i Excela"
              size="field"
              options={DEPTHS}
              value={depth}
              onChange={(next) => update({ wydruk: DEPTHS.find((item) => item.value === next)?.param ?? null })}
            />
          </FilterGroup>
          <FilterGroup legend="Podział na okresy">
            <SegmentedField
              label="Podział na okresy"
              size="field"
              options={BREAKDOWNS}
              value={breakdown}
              onChange={(next) => update({ podzial: BREAKDOWNS.find((item) => item.value === next)?.param ?? null })}
            />
          </FilterGroup>
          {breakdown === 'WEEK' && (
            <FilterGroup legend="Tydzień">
              <SegmentedField
                label="Tydzień w podziale"
                size="field"
                options={WEEK_STARTS}
                value={weekStart}
                onChange={(next) => update({ tydzien: next === 'THURSDAY' ? 'czw' : null })}
              />
            </FilterGroup>
          )}
        </ReportFilterRow>
        <ReportFilterGrid className="xl:grid-cols-3">
          <FilterGroup legend="Nomenklatura">
            <NomenclatureTreeField
              label="Nomenklatura"
              hideLabel
              hint="Rejony, rodziny albo podrodziny. Puste = cały sklep."
              options={nomenclatures.data}
              loading={nomenclatures.isPending}
              value={filter}
              onChange={(codes) => update({ nom: codes })}
            />
          </FilterGroup>
          <FilterGroup legend="Marka">
            <MultiComboboxField
              label="Marka"
              hideLabel
              hint="Z kartoteki. Ta sama marka bywa zapisana różnie, wybierz wszystkie."
              options={brandOptions}
              value={brands}
              onChange={(next) => update({ marka: next })}
              commitDelay={500}
              placeholder={report.data ? 'Szukaj marki…' : 'Wczytuję marki…'}
            />
          </FilterGroup>
          <FilterGroup legend="Dostawca">
            <MultiComboboxField
              label="Dostawca"
              hideLabel
              hint="Ostatni dostawca artykułu z przyjęć PZ. Puste = wszyscy."
              options={(suppliers.data ?? []).map((supplier) => ({
                value: supplier.code,
                label: `${supplier.code} ${supplier.name}`,
              }))}
              value={supplierCodes}
              onChange={(next) => update({ dostawca: next })}
              placeholder={suppliers.data?.length === 0 ? 'Brak przyjęć PZ' : 'Szukaj po kodzie albo nazwie…'}
            />
          </FilterGroup>
        </ReportFilterGrid>
      </ReportFilters>

      {customError ? null : report.isError && !report.data ? (
        <ReportError error={report.error} onRetry={() => report.refetch()} />
      ) : !report.data ? (
        <LoadingPanel className="h-72 rounded-xl" />
      ) : (
        <>
          {otherStore && otherTotal ? (
            <CompareStats total={report.data.total} other={otherTotal} store={otherStore} />
          ) : (
            <ReportStats>
              <StatTile
                label={report.data.stores.length > 0 ? 'Łączna sprzedaż brutto' : 'Sprzedaż brutto'}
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
            </ReportStats>
          )}
          {report.data.stores.length > 0 && (
            <StoreShares
              stores={report.data.stores}
              total={report.data.total}
              to={report.data.to}
              refreshing={report.isFetching}
            />
          )}

          <ReportToolbar
            search={
              <SearchInput
                value={search.text}
                onChange={search.setText}
                placeholder="Szukaj: nazwa, marka, EAN, ITM8 (wszystkie słowa naraz)"
              />
            }
          >
            <Button
              variant="outline"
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
              disabled={noSales || tooManySlices}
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
          </ReportToolbar>
          <p className="-mt-1 mb-3 text-xs text-muted-foreground">
            {breakdown === 'NONE'
              ? depth === 'ARTICLE'
                ? 'Wszystkie artykuły bez podziału na nomenklaturę, alfabetycznie. Wydruk i Excel tak samo.'
                : 'Tabela otwiera się do wybranego poziomu. Wydruk i Excel mają ten sam okres, filtry i poziom.'
              : 'Okresy widać niżej na stronie. Wydruk i Excel mają najpierw zestawienie okresów, potem tabelę każdego okresu ze sprzedażą (udział w okresie).'}
            {otherStore && <> Wydruk PDF ma tylko nasz sklep, Excel ma też kolumny sklepu {otherStore.number}.</>}
            {joined && <> Liczby to suma wybranych sklepów, a wykres artykułu pokazuje tylko ten sklep.</>}
            {linkStores.length > 0 && (
              <>
                {' '}
                Ten sam towar z różnymi kodami w sklepach (garmaż, mięso, pieczywo) połączysz ikoną ogniwa przy
                artykule: będzie w jednym wierszu tutaj, na wydruku i w Excelu.
              </>
            )}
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

          {showPeriods && (
            <PeriodBreakdown
              storeId={storeId}
              query={{ ...query, compareStore: null }}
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
            <ReportError error={table.error} onRetry={() => table.refetch()} />
          ) : !table.data ? (
            <LoadingPanel className="h-72 rounded-xl" />
          ) : (
            <ReportArticleLinks storeId={storeId} stores={linkStores} range={range}>
              <Results
                key={depth}
                depth={depth}
                storeId={storeId}
                query={focusQuery}
                regions={table.data.regions}
                total={table.data.total}
                compare={
                  otherStore && table.data.otherTotal ? { store: otherStore, total: table.data.otherTotal } : null
                }
                groupCharts={!articleFilters && !joined}
                filter={filter}
                lastSaleDate={lastSaleDate}
                refreshing={table.isFetching}
              />
            </ReportArticleLinks>
          )}
        </>
      )}
    </>
  )
}

/** Złączone sklepy: ile każdy dołożył do łącznej sprzedaży w całym okresie i czy ma wgraną sprzedaż do końca. */
function StoreShares({
  stores,
  total,
  to,
  refreshing,
}: {
  stores: PeriodSalesStore[]
  total: PeriodSalesFigures
  to: string
  refreshing: boolean
}) {
  return (
    <Card className={cn('mb-4 overflow-clip py-0 transition-opacity duration-150', refreshing && 'opacity-60')}>
      <h3 className="px-4 pt-4 font-semibold tracking-tight">Sklepy</h3>
      <div className="overflow-x-auto">
        <table className="w-full text-sm tabular-nums">
          <TableHeader>
            <TableRow className="hover:bg-transparent">
              <TableHead className="sticky left-0 z-10 min-w-64 bg-card pl-4">Sklep</TableHead>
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
            {stores.map((store) => {
              const late = !store.lastSaleDate || store.lastSaleDate < to
              return (
                <TableRow key={store.id} className="bg-card">
                  <TableCell className="sticky left-0 z-10 bg-inherit py-2 pr-4 pl-4 whitespace-normal">
                    <span className="font-medium">{store.number}</span> {store.name}
                    <span className="block text-xs text-muted-foreground">
                      {formatQuantity(store.articleCount)} art.
                    </span>
                    {late && (
                      <span className="block text-xs font-medium text-amber-700 dark:text-amber-300">
                        {store.lastSaleDate
                          ? `Sprzedaż wgrana tylko do ${formatRange({ from: store.lastSaleDate, to: store.lastSaleDate })}`
                          : 'Brak wgranej sprzedaży'}
                      </span>
                    )}
                  </TableCell>
                  <FigureCells figures={store.figures} totalGross={total.saleValueGross} />
                </TableRow>
              )
            })}
          </TableBody>
        </table>
      </div>
    </Card>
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
  /** Porównanie ze sklepem: węższe kolumny (ilość, sprzedaż brutto, marża %) z naszą i jego wartością. */
  compare: boolean
  numberColumns: number
}

/** Sklep porównania i jego suma, gdy raport porównuje. */
type Compare = { store: CounterStoreOption; total: PeriodSalesFigures }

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
  compare,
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
  compare: Compare | null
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
    compare: compare != null,
    numberColumns: compare ? COMPARE_COLUMNS : NUMBER_COLUMNS,
  }

  return (
    <div className={cn('transition-opacity duration-150', refreshing && 'opacity-60')}>
      {/* overflow-clip zamiast hidden, żeby nagłówek i „Razem” kleiły się do okna. */}
      <Card className="overflow-clip py-0">
        <div className="max-lg:overflow-x-auto">
          <table className="w-full text-sm tabular-nums">
            <TableHeader className="sticky top-0 z-20 bg-card shadow-[0_1px_0_var(--border)] lg:top-(--chrome-top)">
              {compare ? (
                <CompareHead label={depth === 'ARTICLE' ? 'Artykuł' : 'Pozycja'} store={compare.store} />
              ) : (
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
              )}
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
                {compare ? (
                  <CompareCells figures={total} other={compare.total} strong inverted />
                ) : (
                  <FigureCells figures={total} totalGross={total.saleValueGross} strong />
                )}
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
  const { expanded, toggle, openChart, groupCharts, totalGross, compare } = useTree()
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
                {!compare && (
                  <span className="shrink-0 text-xs text-muted-foreground">
                    {formatQuantity(node.articleCount)} art.
                  </span>
                )}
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
        {compare ? (
          <CompareCells figures={node.figures} other={node.other} strong={node.level === 'REGION'} />
        ) : (
          <FigureCells figures={node.figures} totalGross={totalGross} strong={node.level === 'REGION'} />
        )}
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
  const { storeId, query, totalGross, openChart, compare, numberColumns } = useTree()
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
        {Array.from({ length: numberColumns }, (_, column) => (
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
          colSpan={1 + numberColumns}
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
        <TableCell colSpan={1 + numberColumns} className="py-6 text-center text-sm text-muted-foreground">
          Brak artykułów ze sprzedażą.
        </TableCell>
      </TableRow>
    )
  }
  const rows = (visible ?? []).map((article, index) => (
    <Fragment key={`${article.itm8} ${article.localStore ?? ''}`}>
      <TableRow className={cn('group bg-card hover:bg-muted', index % 2 === 1 && 'bg-muted/40')}>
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
                {[
                  `ITM8 ${article.itm8}`,
                  article.ean && `EAN ${article.ean}`,
                  article.brand,
                  article.localStore && `tylko sklep ${article.localStore}`,
                ]
                  .filter(Boolean)
                  .join(' · ')}
              </span>
            </span>
            <ArticleLinkButton link={article.link} name={article.name} />
            {openChart && !article.localStore && (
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
        {compare ? (
          <CompareCells figures={article.figures} other={article.other} />
        ) : (
          <FigureCells figures={article.figures} totalGross={totalGross} />
        )}
      </TableRow>
    </Fragment>
  ))
  if (!hasMore) return rows
  return (
    <>
      {rows}
      <TableRow ref={more} aria-hidden className="hover:bg-transparent">
        <TableCell colSpan={1 + numberColumns} className="py-2">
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

/** Kafelki przy porównaniu ze sklepem: sprzedaż i marża % obu sklepów oraz różnice. */
function CompareStats({
  total,
  other,
  store,
}: {
  total: PeriodSalesFigures
  other: PeriodSalesFigures
  store: CounterStoreOption
}) {
  const sale = percentAhead(total.saleValueGross, other.saleValueGross)
  const margin = pointsAhead(total.marginPercent, other.marginPercent)
  const tone = (value: number | null) =>
    value == null || Math.abs(value) < 0.05 ? undefined : value > 0 ? 'good' : 'bad'
  return (
    <ReportStats>
      <StatTile
        label="Sprzedaż brutto"
        value={money(total.saleValueGross)}
        detail={`sklep ${store.number}: ${money(other.saleValueGross)}`}
        tone="strong"
      />
      <StatTile
        label={`Sprzedaż wobec sklepu ${store.number}`}
        value={signed(sale, '%')}
        detail={`ilość ${formatQuantity(total.quantity)} · u nich ${formatQuantity(other.quantity)}`}
        tone={tone(sale)}
      />
      <StatTile
        label="Marża %"
        value={formatPercent(total.marginPercent)}
        detail={`sklep ${store.number}: ${formatPercent(other.marginPercent)}`}
      />
      <StatTile
        label={`Marża wobec sklepu ${store.number}`}
        value={signed(margin, ' p.p.')}
        detail={`marża ${money(total.marginValue)} · u nich ${money(other.marginValue)}`}
        tone={tone(margin)}
      />
    </ReportStats>
  )
}

/**
 * Nagłówek przy porównaniu: grupy Ilość, Sprzedaż brutto i Marża %, w każdej „U nas” i numer drugiego sklepu, a w
 * sprzedaży i marży różnica. Bez zakupu, netto, marży w zł i udziału, żeby tabela zmieściła się na ekranie.
 */
function CompareHead({ label, store }: { label: string; store: CounterStoreOption }) {
  const group = 'border-l text-center whitespace-nowrap'
  const sub = 'h-8 px-2 text-right text-xs font-normal whitespace-nowrap text-muted-foreground'
  const ours = 'U nas'
  const theirs = store.number
  return (
    <>
      <TableRow className="hover:bg-transparent">
        <TableHead rowSpan={2} className="sticky left-0 z-10 min-w-56 bg-card pl-4">
          {label}
        </TableHead>
        <TableHead colSpan={2} className={group}>
          Ilość
        </TableHead>
        <TableHead colSpan={3} className={group}>
          Sprzedaż brutto, zł
        </TableHead>
        <TableHead colSpan={3} className={group}>
          Marża %
        </TableHead>
      </TableRow>
      <TableRow className="hover:bg-transparent" title={`${store.number} = sklep ${store.number} ${store.name}`}>
        <TableHead className={cn(sub, 'border-l')}>{ours}</TableHead>
        <TableHead className={sub}>{theirs}</TableHead>
        <TableHead className={cn(sub, 'border-l')}>{ours}</TableHead>
        <TableHead className={sub}>{theirs}</TableHead>
        <TableHead className={sub} title={`O ile % sprzedaliśmy więcej (minus = mniej) niż sklep ${store.number}`}>
          Różnica
        </TableHead>
        <TableHead className={cn(sub, 'border-l')}>{ours}</TableHead>
        <TableHead className={sub}>{theirs}</TableHead>
        <TableHead className={cn(sub, 'pr-4')} title={`Nasza marża minus marża sklepu ${store.number}, w p.p.`}>
          Różnica
        </TableHead>
      </TableRow>
    </>
  )
}

/** Wiersz przy porównaniu: kwoty w pełnych złotych, różnice zielone, gdy u nas lepiej, czerwone, gdy gorzej. */
function CompareCells({
  figures,
  other,
  strong,
  inverted,
}: {
  figures: PeriodSalesFigures
  other: PeriodSalesFigures | null
  strong?: boolean
  /** Ciemny wiersz „Razem”: różnice bez kolorów. */
  inverted?: boolean
}) {
  const cell = cn('px-2 py-2.5 text-right whitespace-nowrap', strong && 'font-semibold')
  const theirs = cn(cell, !inverted && 'text-muted-foreground')
  const sale = other ? percentAhead(figures.saleValueGross, other.saleValueGross) : null
  const margin = other ? pointsAhead(figures.marginPercent, other.marginPercent) : null
  const ahead = (value: number | null) => (inverted ? undefined : aheadClass(value))
  return (
    <>
      <td className={cn(cell, 'border-l')}>{formatQuantity(figures.quantity)}</td>
      <td className={theirs}>{other ? formatQuantity(other.quantity) : '–'}</td>
      <td className={cn(cell, 'border-l')}>{wholeFormat.format(figures.saleValueGross)}</td>
      <td className={theirs}>{other ? wholeFormat.format(other.saleValueGross) : '–'}</td>
      <td className={cn(cell, ahead(sale))}>{signed(sale, '%')}</td>
      <td className={cn(cell, 'border-l')}>{formatPercent(figures.marginPercent)}</td>
      <td className={theirs}>{other ? formatPercent(other.marginPercent) : '–'}</td>
      <td className={cn(cell, 'pr-4', ahead(margin))}>{signed(margin, '')}</td>
    </>
  )
}

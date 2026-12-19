import { useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react'
import {
  ChevronDownIcon,
  ChevronsDownUpIcon,
  ChevronsUpDownIcon,
  DownloadIcon,
  PrinterIcon,
  TriangleAlertIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { MultiComboboxField, NomenclatureTreeField, SegmentedField, SelectField, TextField } from '@/components/form'
import { ReportFreshness } from '@/components/ReportFreshness'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { LoadingPanel } from '@/components/LoadingPanel'
import { ArticleLinkButton, ReportArticleLinks } from '@/features/article-links/ReportArticleLinks'
import { formatMoney, formatQuantity } from '@/features/documents/format'
import {
  type SalesChartTarget,
  type TopSalesPrint,
  type TopSalesQuery,
  useSalesNomenclatures,
  useSalesReportsOverview,
  useTopSales,
  useTopSalesPartners,
  useTopSalesPdf,
  useTurnoverSuppliers,
} from '@/features/sales/api'
import { EmbeddedReportContext } from '@/features/sales/embedded-report'
import { displayCode } from '@/features/sales/nomenclature-levels'
import { NomenclatureNav, type NomenclatureNavItem } from '@/features/sales/NomenclatureNav'
import { ReportExportButtons } from '@/features/sales/report-export'
import {
  ReportEmpty,
  ReportError,
  ReportFilterGrid,
  ReportFilterRow,
  ReportFilters,
  ReportHeader,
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
import { dayCount, daysLabel, formatRange, PERIOD_MODES } from '@/features/sales/periods'
import { SalesChartDialog } from '@/features/sales/SalesChartDialog'
import { ApiError } from '@/lib/api'
import type { TopSalesGroup, TopSalesLevel, TopSalesMetric, TopSalesReport as Report, TopSalesRow } from '@/lib/types'
import { matchesSearch } from '@/lib/search'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

const METRICS: { value: TopSalesMetric; label: string; param: string }[] = [
  { value: 'QUANTITY', label: 'Ilość', param: 'ilosc' },
  { value: 'MARGIN', label: 'Marża zł', param: 'marza' },
  { value: 'MARGIN_PERCENT', label: 'Marża %', param: 'marza-procent' },
]
const LEVELS: { value: TopSalesLevel; label: string; param: string }[] = [
  { value: 'REGION', label: 'Rejon', param: 'rejon' },
  { value: 'FAMILY', label: 'Rodzina', param: 'rodzina' },
  { value: 'SUBFAMILY', label: 'Podrodzina', param: 'podrodzina' },
  { value: 'STORE', label: 'Cały sklep', param: 'sklep' },
]

const DEFAULT_LIMIT = 20
const MAX_LIMIT = 1000
/** Przy pojedynczych sztukach procent marży jest przypadkowy, więc top % ma próg ilości. */
const DEFAULT_MIN_QUANTITY = 5
const UNASSIGNED_KEY = 'brak'
/** Przyklejony nagłówek aplikacji: pozycja jest bieżąca, gdy jej kafelek doszedł do tej wysokości. */
const HEADER_OFFSET_PX = 96

const money = (value: number) => `${formatMoney(value)} zł`
const groupKey = (group: TopSalesGroup) => (group.code === '' ? UNASSIGNED_KEY : (group.code ?? 'sklep'))
const groupName = (group: TopSalesGroup) =>
  group.code === '' ? 'Bez nomenklatury' : group.name ? nomenclatureName(group.name) : 'Brak nazwy w nomenklaturze'

const metricValue = (
  metric: TopSalesMetric,
  figures: { quantity: number; marginValue: number; marginPercent: number | null },
) =>
  metric === 'QUANTITY'
    ? formatQuantity(figures.quantity)
    : metric === 'MARGIN'
      ? money(figures.marginValue)
      : formatPercent(figures.marginPercent)

/**
 * Topy sprzedażowe: najlepsze artykuły okresu według ilości, marży zł albo marży %, w każdej pozycji wybranego poziomu
 * nomenklatury albo w całym sklepie, z porównaniem ze sklepami zaprzyjaźnionymi. Stan raportu jest w adresie.
 */
export function TopSalesReport({ storeId }: { storeId: string }) {
  const overview = useSalesReportsOverview(storeId)
  const nomenclatures = useSalesNomenclatures(storeId)
  const partners = useTopSalesPartners(storeId)
  const suppliers = useTurnoverSuppliers(storeId)
  const { params, update } = useReportParams()

  const lastSaleDate = lastCompleteDay(overview.data?.lastSaleDate)
  const period = useReportPeriod({ params, lastDate: lastSaleDate, defaultMode: 'day', customDays: 7 })
  const { mode, customError, range } = period

  const metric = METRICS.find((item) => item.param === params.get('top'))?.value ?? 'QUANTITY'
  const level = LEVELS.find((item) => item.param === params.get('poziom'))?.value ?? 'REGION'
  const filter = useMemo(() => [...new Set(params.getAll('nom'))].sort(), [params])
  const brands = useMemo(() => [...new Set(params.getAll('marka'))].sort(), [params])
  const supplierCodes = useMemo(() => [...new Set(params.getAll('dostawca'))].sort(), [params])
  const compared = useMemo(() => [...new Set(params.getAll('sklep'))].sort(), [params])
  const rankParam = params.get('ranking')
  const rankStore = rankParam && compared.includes(rankParam) ? rankParam : storeId

  const limitField = useSearchParamText('ile')
  const limit = limitField.debounced === '' ? DEFAULT_LIMIT : Number(limitField.debounced)
  const limitError =
    Number.isInteger(limit) && limit >= 1 && limit <= MAX_LIMIT ? undefined : `Podaj liczbę od 1 do ${MAX_LIMIT}.`
  const minQuantityField = useSearchParamText('min_ilosc')
  const minQuantity =
    minQuantityField.debounced === '' ? DEFAULT_MIN_QUANTITY : Number(minQuantityField.debounced.replace(',', '.'))
  const minQuantityError = Number.isFinite(minQuantity) && minQuantity >= 0 ? undefined : 'Podaj ilość.'

  const valid = !customError && !limitError && !(metric === 'MARGIN_PERCENT' && minQuantityError)
  const query: TopSalesQuery = {
    range,
    metric,
    level,
    limit,
    minQuantity: metric === 'MARGIN_PERCENT' ? minQuantity : 0,
    filter,
    brands,
    suppliers: supplierCodes,
    compared,
    rankStore,
  }
  const report = useTopSales(storeId, query, valid && !overview.isPending)

  // Wybrane marki zostają na liście, nawet gdy w nowym okresie ich nie ma, żeby dało się je odznaczyć.
  const brandOptions = useMemo(() => {
    const known = report.data?.brands ?? []
    const names = new Set(known.map((brand) => brand.name))
    return [
      ...brands.filter((brand) => !names.has(brand)).map((brand) => ({ value: brand, label: brand })),
      ...known.map((brand) => ({ value: brand.name, label: brand.name, hint: `${brand.articleCount} art.` })),
    ]
  }, [report.data?.brands, brands])

  const storeOptions = [
    { value: storeId, label: 'Ten sklep' },
    ...(partners.data ?? [])
      .filter((partner) => compared.includes(partner.id))
      .map((partner) => ({ value: partner.id, label: `${partner.number} ${partner.name}` })),
  ]

  return (
    <>
      <ReportHeader
        title="Topy sprzedażowe"
        freshness={overview.data && <ReportFreshness generatedAt={overview.data.lastReportGeneratedAt} />}
      >
        Najlepiej sprzedające się artykuły w rejonach, rodzinach albo podrodzinach: po ilości, marży zł albo marży %,
        także w porównaniu ze sklepami zaprzyjaźnionymi.
      </ReportHeader>

      <ReportFilters
        hint={
          !customError && (
            <span className="tabular-nums">
              <span className="font-medium text-foreground">{formatRange(range)}</span> · {daysLabel(dayCount(range))}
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
        <ReportFilterRow>
          <FilterGroup legend="Czym jest top">
            <SegmentedField
              label="Czym jest top"
              size="field"
              options={METRICS}
              value={metric}
              onChange={(next) => update({ top: METRICS.find((item) => item.value === next)?.param ?? null })}
            />
          </FilterGroup>
          <FilterGroup legend="Poziom">
            <SegmentedField
              label="Poziom"
              size="field"
              options={LEVELS}
              value={level}
              onChange={(next) => update({ poziom: LEVELS.find((item) => item.value === next)?.param ?? null })}
            />
          </FilterGroup>
          <FilterGroup legend="Ile wyników">
            <TextField
              label={`Wyników (domyślnie ${DEFAULT_LIMIT})`}
              inputMode="numeric"
              value={limitField.text}
              onChange={(event) => limitField.setText(event.target.value)}
              error={limitError}
              className="w-full sm:w-48"
            />
          </FilterGroup>
          {metric === 'MARGIN_PERCENT' && (
            <FilterGroup legend="Najmniejsza ilość">
              <TextField
                label={`Sztuk (domyślnie ${DEFAULT_MIN_QUANTITY})`}
                inputMode="decimal"
                value={minQuantityField.text}
                onChange={(event) => minQuantityField.setText(event.target.value)}
                error={minQuantityError}
                className="w-full sm:w-48"
              />
            </FilterGroup>
          )}
        </ReportFilterRow>
        <ReportFilterGrid>
          <FilterGroup legend="Nomenklatura">
            <NomenclatureTreeField
              label="Nomenklatura"
              hideLabel
              description="Tylko wybrane rejony, rodziny albo podrodziny. Puste = wszystkie."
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
              description="Marka z kartoteki. Ta sama marka bywa zapisana na kilka sposobów, wybierz wszystkie."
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
              description="Ostatni dostawca artykułu z przyjęć PZ. Puste = wszyscy."
              options={(suppliers.data ?? []).map((supplier) => ({
                value: supplier.code,
                label: `${supplier.code} ${supplier.name}`,
              }))}
              value={supplierCodes}
              onChange={(next) => update({ dostawca: next })}
              placeholder={suppliers.data?.length === 0 ? 'Brak przyjęć PZ' : 'Szukaj po kodzie albo nazwie…'}
            />
          </FilterGroup>
          {(partners.data?.length ?? 0) > 0 && (
            <FilterGroup legend="Porównanie">
              <div className="flex flex-wrap items-start gap-3">
                <MultiComboboxField
                  label="Porównaj ze sklepami"
                  hideLabel
                  description="Sklepy zaprzyjaźnione. Puste = tylko ten sklep."
                  options={(partners.data ?? []).map((partner) => ({
                    value: partner.id,
                    label: `${partner.number} ${partner.name}`,
                  }))}
                  value={compared}
                  onChange={(stores) => update({ sklep: stores })}
                  placeholder="Wybierz sklepy…"
                  className="min-w-0 flex-1 basis-64"
                />
                {compared.length > 0 && (
                  <SelectField
                    label="Ranking ze sklepu"
                    options={storeOptions}
                    value={rankStore}
                    onChange={(next) => update({ ranking: next === storeId ? null : next })}
                    className="w-full sm:w-64"
                  />
                )}
              </div>
            </FilterGroup>
          )}
        </ReportFilterGrid>
      </ReportFilters>

      {!valid ? null : report.isError && !report.data ? (
        <ReportError error={report.error} onRetry={() => report.refetch()} />
      ) : !report.data ? (
        <LoadingPanel className="h-96 rounded-xl" label="Liczę topy…" />
      ) : (
        <ReportArticleLinks
          storeId={storeId}
          stores={report.data.stores.filter((store) => store.id !== storeId)}
          range={range}
        >
          <Results
            key={`${level}:${report.data.rankStoreId}`}
            storeId={storeId}
            report={report.data}
            query={query}
            lastSaleDate={lastSaleDate}
            refreshing={report.isFetching}
          />
        </ReportArticleLinks>
      )}
    </>
  )
}

function Results({
  storeId,
  report,
  query,
  lastSaleDate,
  refreshing,
}: {
  storeId: string
  report: Report
  query: TopSalesQuery
  lastSaleDate: string
  refreshing: boolean
}) {
  /** W wąskim panelu obok rozmowy spis nomenklatur zabierałby miejsce tabeli. */
  const embedded = useContext(EmbeddedReportContext)
  const { level } = report
  const searchField = useSearchParamText('szukaj')
  const search = searchField.debounced
  const groups = useMemo(
    () =>
      search === ''
        ? report.groups
        : report.groups
            .map((group) => ({
              ...group,
              rows: group.rows.filter((row) => matchesSearch([row.name, row.brand, row.ean, row.itm8], search)),
            }))
            .filter((group) => group.rows.length > 0),
    [report.groups, search],
  )
  const pdf = useTopSalesPdf(storeId)
  const [printingGroup, setPrintingGroup] = useState<string | null>(null)
  const onPdfError = (error: unknown) =>
    toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować wydruku')
  // Wydruk bierze filtry raportu na ekranie; w trakcie przeliczania ekran pokazuje jeszcze poprzedni wynik.
  const printAll: TopSalesPrint = { query, groups: [] }
  const printGroup = (group: TopSalesGroup) => {
    const key = groupKey(group)
    setPrintingGroup(key)
    pdf.print.mutate(
      { query, groups: group.code === null ? [] : [group.code === '' ? UNASSIGNED_KEY : group.code] },
      { onError: onPdfError, onSettled: () => setPrintingGroup(null) },
    )
  }
  const [opened, setOpened] = useState<ReadonlySet<string>>(() => new Set())
  const [current, setCurrent] = useState<string | null>(null)
  const [chart, setChart] = useState<SalesChartTarget | null>(null)
  const tiles = useRef(new Map<string, HTMLDivElement>())
  // Jedna pozycja nie ma czego zwijać, więc od razu pokazuje wyniki.
  const single = groups.length === 1
  const isOpen = (key: string) => single || opened.has(key)
  const toggle = (key: string) =>
    setOpened((previous) => {
      const next = new Set(previous)
      if (!next.delete(key)) next.add(key)
      return next
    })

  useEffect(() => {
    let frame = 0
    const update = () => {
      cancelAnimationFrame(frame)
      frame = requestAnimationFrame(() => {
        let active: string | null = null
        for (const group of groups) {
          const key = groupKey(group)
          const top = tiles.current.get(key)?.getBoundingClientRect().top
          if (top == null) continue
          if (top > HEADER_OFFSET_PX && active != null) break
          active = key
        }
        setCurrent(active)
      })
    }
    update()
    window.addEventListener('scroll', update, { passive: true })
    return () => {
      cancelAnimationFrame(frame)
      window.removeEventListener('scroll', update)
    }
  }, [groups])

  const jump = useCallback((key: string) => {
    setOpened((previous) => new Set(previous).add(key))
    const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    tiles.current.get(key)?.scrollIntoView({ behavior: reduceMotion ? 'auto' : 'smooth', block: 'start' })
  }, [])

  const navItems: NomenclatureNavItem[] =
    level === 'STORE'
      ? []
      : groups.map((group) => ({
          key: groupKey(group),
          code: group.code ?? '',
          name: groupName(group),
          level,
          depth: 0,
        }))

  const rankedStore = report.stores[0]
  const others = report.stores.slice(1)
  const withoutSales = report.stores.filter((store) => store.articleCount === 0)
  const allOpen = groups.every((group) => opened.has(groupKey(group)))

  return (
    <div className={cn('transition-opacity duration-150', refreshing && 'opacity-60')}>
      <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
        <div className="space-y-1 text-sm text-muted-foreground">
          {rankedStore.promotionSkipped > 0 && (
            <p>
              Pominięto {formatQuantity(rankedStore.promotionSkipped)} art. z promocji z marżą do{' '}
              {report.maxPromotionMarginPercent}%, bo ich ilość to efekt ceny.
            </p>
          )}
          {rankedStore.noCostSkipped > 0 && (
            <p>
              Pominięto {formatQuantity(rankedStore.noCostSkipped)} art. z zerowym kosztem FIFO, bo marża byłaby
              fałszywa.
            </p>
          )}
        </div>
      </div>
      <ReportToolbar
        search={
          <SearchInput
            value={searchField.text}
            onChange={searchField.setText}
            placeholder="Szukaj: nazwa, marka, EAN, ITM8"
          />
        }
      >
        {!single && (
          <Button
            variant="outline"
            size="lg"
            onClick={() => setOpened(allOpen ? new Set() : new Set(groups.map(groupKey)))}
          >
            {allOpen ? <ChevronsDownUpIcon /> : <ChevronsUpDownIcon />}
            {allOpen ? 'Zwiń wszystko' : 'Rozwiń wszystko'}
          </Button>
        )}
        <ReportExportButtons
          storeId={storeId}
          print={false}
          disabled={groups.length === 0}
          table={() => ({
            title: 'Topy sprzedażowe',
            notes: [`${formatRange(query.range)} · top: ${METRICS.find((item) => item.value === query.metric)?.label}`],
            columns: [
              {
                header: LEVELS.find((item) => item.value === level)?.label ?? 'Pozycja',
                value: (row) => row.group,
                width: 26,
              },
              { header: 'Miejsce', kind: 'number', value: (row) => row.row.rank, width: 8 },
              { header: 'ITM8', value: (row) => row.row.itm8.replace(/^0+/, ''), width: 10 },
              { header: 'EAN', value: (row) => row.row.ean, width: 15 },
              { header: 'Nazwa', value: (row) => row.row.name, width: 34 },
              { header: 'Marka', value: (row) => row.row.brand, width: 14 },
              { header: 'Ilość', kind: 'number', value: (row) => row.row.quantity },
              { header: 'Sprzedaż brutto', kind: 'money', value: (row) => row.row.saleValueGross },
              { header: 'Sprzedaż netto', kind: 'money', value: (row) => row.row.saleValueNet },
              { header: 'Marża zł', kind: 'money', value: (row) => row.row.marginValue },
              { header: 'Marża %', kind: 'percent', value: (row) => row.row.marginPercent },
            ],
            rows: groups.flatMap((group) =>
              group.rows.map((row) => ({
                group: group.code ? `${displayCode(group.code)} ${groupName(group)}` : groupName(group),
                row,
              })),
            ),
          })}
        />
        <Button
          variant="outline"
          size="lg"
          loading={pdf.download.isPending}
          disabled={groups.length === 0}
          onClick={() => pdf.download.mutate(printAll, { onError: onPdfError })}
        >
          <DownloadIcon />
          Pobierz PDF
        </Button>
        <Button
          variant="outline"
          size="lg"
          loading={pdf.print.isPending && printingGroup === null}
          disabled={groups.length === 0}
          title={single ? undefined : 'Wszystkie pozycje z wybranymi filtrami'}
          onClick={() => pdf.print.mutate(printAll, { onError: onPdfError })}
        >
          <PrinterIcon />
          {single ? 'Drukuj' : `Drukuj wszystkie (${groups.length})`}
        </Button>
      </ReportToolbar>

      {withoutSales.length > 0 && (
        <p className="mb-3 flex items-center gap-2 rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-950/60 dark:text-amber-100">
          <TriangleAlertIcon className="size-4 shrink-0" />
          Brak sprzedaży w tym okresie: {withoutSales.map((store) => `${store.number} ${store.name}`).join(', ')}.
        </p>
      )}

      {groups.length === 0 ? (
        <ReportEmpty>
          {search
            ? 'Żaden artykuł nie pasuje do wyszukiwania.'
            : 'W tym okresie żaden artykuł nie spełnia warunków raportu.'}
        </ReportEmpty>
      ) : (
        <div className={cn(!embedded && 'xl:grid xl:grid-cols-[minmax(0,1fr)_16rem] xl:items-start xl:gap-4')}>
          <div className="space-y-3">
            {groups.map((group) => {
              const key = groupKey(group)
              return (
                <Tile
                  key={key}
                  ref={(element) => {
                    if (element) tiles.current.set(key, element)
                    else tiles.current.delete(key)
                  }}
                  group={group}
                  report={report}
                  others={others}
                  open={isOpen(key)}
                  collapsible={!single}
                  onToggle={() => toggle(key)}
                  onPrint={single ? undefined : () => printGroup(group)}
                  printing={printingGroup === key}
                  onChart={
                    report.rankStoreId === storeId
                      ? (row) =>
                          setChart({ kind: 'article', itm8: row.itm8, name: row.name, ean: row.ean, brand: row.brand })
                      : undefined
                  }
                />
              )
            })}
          </div>
          {!embedded && <NomenclatureNav items={navItems} current={current} onJump={jump} />}
        </div>
      )}

      <SalesChartDialog
        storeId={storeId}
        kind="sales"
        target={chart}
        filter={[]}
        basis="gross"
        lastSaleDate={lastSaleDate}
        onClose={() => setChart(null)}
      />
    </div>
  )
}

function Tile({
  ref,
  group,
  report,
  others,
  open,
  collapsible,
  onToggle,
  onPrint,
  printing,
  onChart,
}: {
  ref: (element: HTMLDivElement | null) => void
  group: TopSalesGroup
  report: Report
  others: Report['stores']
  open: boolean
  collapsible: boolean
  onToggle: () => void
  /** Wydruk samej tej pozycji. */
  onPrint?: () => void
  printing: boolean
  onChart?: (row: TopSalesRow) => void
}) {
  const header = (
    <>
      <span className="flex min-w-0 flex-1 items-center gap-2">
        {collapsible && (
          <ChevronDownIcon
            aria-hidden
            className={cn(
              'size-4 shrink-0 text-muted-foreground transition-transform duration-200 ease-out',
              !open && '-rotate-90',
            )}
          />
        )}
        <span className="min-w-0">
          <span className="flex items-baseline gap-2">
            {group.code && (
              <span className="shrink-0 text-xs text-muted-foreground tabular-nums">{displayCode(group.code)}</span>
            )}
            <span className="truncate font-semibold">{group.code === null ? 'Cały sklep' : groupName(group)}</span>
          </span>
          <span className="block text-xs text-muted-foreground">
            {Math.min(report.limit, group.articleCount)} z {formatQuantity(group.articleCount)} art.
          </span>
        </span>
      </span>
      <span className="flex gap-6 text-right tabular-nums">
        <HeaderFigure label="Sprzedaż netto" value={money(group.saleValueNet)} />
        <HeaderFigure label="Marża" value={money(group.marginValue)} />
        <HeaderFigure label="Marża %" value={formatPercent(group.marginPercent)} />
      </span>
    </>
  )
  const headerClass = 'flex w-full flex-wrap items-center gap-x-6 gap-y-2 px-4 py-3 text-left'

  return (
    <Card ref={ref} className="scroll-mt-[calc(var(--chrome-top)+1.5rem)] gap-0 overflow-hidden py-0">
      <div className="flex items-stretch">
        {collapsible ? (
          <button
            type="button"
            aria-expanded={open}
            onClick={onToggle}
            className={cn(
              headerClass,
              'min-w-0 flex-1 transition-colors duration-150 outline-none hover:bg-muted/50 focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:ring-inset',
            )}
          >
            {header}
          </button>
        ) : (
          <div className={cn(headerClass, 'min-w-0 flex-1')}>{header}</div>
        )}
        {onPrint && (
          <div className="flex items-center pr-3">
            <Button
              variant="ghost"
              size="icon-sm"
              loading={printing}
              onClick={onPrint}
              title={`Drukuj: ${group.code === null ? 'cały sklep' : groupName(group)}`}
              aria-label={`Drukuj ${group.code === null ? 'cały sklep' : groupName(group)}`}
            >
              {!printing && <PrinterIcon />}
            </Button>
          </div>
        )}
      </div>

      {open && (
        <div className="overflow-x-auto border-t">
          <table className="w-full text-sm tabular-nums">
            <thead>
              <tr className="border-b text-muted-foreground">
                <th className="w-12 py-2 pr-2 pl-4 text-right font-medium">Nr</th>
                <th className="px-3 py-2 text-left font-medium">Artykuł</th>
                <NumberHead strong={report.metric === 'QUANTITY'}>Ilość</NumberHead>
                <NumberHead>Sprzedaż brutto</NumberHead>
                <NumberHead strong={report.metric === 'MARGIN'}>Marża</NumberHead>
                <NumberHead strong={report.metric === 'MARGIN_PERCENT'}>Marża %</NumberHead>
                {others.map((store) => (
                  <th key={store.id} className="border-l px-3 py-2 text-right font-medium" title={store.name}>
                    {store.number}
                  </th>
                ))}
                {onChart && <th className="w-10" aria-label="Wykres" />}
              </tr>
            </thead>
            <tbody>
              {group.rows.map((row) => (
                <tr key={row.itm8} className="group border-b last:border-b-0">
                  <td className="py-2 pr-2 pl-4 text-right font-medium text-muted-foreground">{row.rank}</td>
                  <td className="px-3 py-2">
                    <div className="flex items-start gap-1">
                      <span className="min-w-0 flex-1">
                        <span className={cn('block', !row.name && 'text-muted-foreground')}>
                          {row.name ?? 'Brak w kartotece'}
                        </span>
                        <span className="block text-xs text-muted-foreground">
                          {[`ITM8 ${row.itm8}`, row.ean && `EAN ${row.ean}`, row.brand].filter(Boolean).join(' · ')}
                        </span>
                      </span>
                      <ArticleLinkButton link={row.link} name={row.name} />
                    </div>
                  </td>
                  <NumberCell strong={report.metric === 'QUANTITY'}>{formatQuantity(row.quantity)}</NumberCell>
                  <NumberCell>{money(row.saleValueGross)}</NumberCell>
                  <NumberCell strong={report.metric === 'MARGIN'}>{money(row.marginValue)}</NumberCell>
                  <NumberCell strong={report.metric === 'MARGIN_PERCENT'}>
                    {formatPercent(row.marginPercent)}
                  </NumberCell>
                  {others.map((store) => {
                    const other = row.others.find((item) => item.storeId === store.id)
                    return (
                      <td key={store.id} className="border-l px-3 py-2 text-right whitespace-nowrap">
                        {other ? (
                          <>
                            <span className="block">{metricValue(report.metric, other)}</span>
                            <span className="block text-xs text-muted-foreground">miejsce {other.rank}</span>
                          </>
                        ) : (
                          <span className="text-muted-foreground">–</span>
                        )}
                      </td>
                    )
                  })}
                  {onChart && (
                    <td className="pr-2">
                      <ChartButton onClick={() => onChart(row)} />
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  )
}

function HeaderFigure({ label, value }: { label: string; value: string }) {
  return (
    <span>
      <span className="block text-xs text-muted-foreground">{label}</span>
      <span className="block font-medium">{value}</span>
    </span>
  )
}

function NumberHead({ children, strong }: { children: string; strong?: boolean }) {
  return (
    <th className={cn('px-3 py-2 text-right font-medium whitespace-nowrap', strong && 'text-foreground')}>
      {children}
    </th>
  )
}

function NumberCell({ children, strong }: { children: string; strong?: boolean }) {
  return <td className={cn('px-3 py-2 text-right whitespace-nowrap', strong && 'font-semibold')}>{children}</td>
}

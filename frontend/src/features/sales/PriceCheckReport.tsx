import {
  CircleCheckIcon,
  InfoIcon,
  PackageXIcon,
  SearchCheckIcon,
  TriangleAlertIcon,
  UploadIcon,
  XIcon,
} from 'lucide-react'
import { Link, useSearchParams } from 'react-router'

import { SegmentedField, SearchableSelectField } from '@/components/form'
import { compareSupplierCodes } from '@/lib/supplier-order'
import { ReportFreshness } from '@/components/ReportFreshness'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import {
  bonNumber,
  countFormat,
  formatDocumentDate,
  formatMoney,
  formatPercent,
  formatPrice,
  formatQuantity,
} from '@/features/documents/format'
import { usePriceCheck, usePriceCheckCategories } from '@/features/sales/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { IncidentUpload } from '@/features/sales/IncidentUpload'
import { ReportExportButtons } from '@/features/sales/report-export'
import {
  ReportError,
  ReportFilterGrid,
  ReportFilterRow,
  ReportFilters,
  ReportHeader,
  ReportStats,
  ReportToolbar,
} from '@/features/sales/report-layout'
import { FilterGroup } from '@/features/sales/report-parts'
import {
  ALL_CATEGORIES,
  ALL_SUPPLIERS,
  articlesWord,
  CadencierDifference,
  type CategoryKey,
  CategoryTabs,
  FILTER_PARAMS,
  filterOf,
  inCategory,
  regionInCategory,
  MoneyPill,
  OTHER_CATEGORY,
  PERIOD_FILTERS,
  periodStart,
  ReviewedDeliveryRow,
  STATUS_FILTERS,
  STATUS_ORDER,
  STATUS_STYLES,
  type StatusFilter,
  SummaryTile,
  supplierKey,
  useExpanded,
} from '@/features/sales/price-review'
import { ReportExclusions } from '@/features/sales/ReportExclusions'
import { storeSettingsPaths } from '@/features/store-settings/paths'
import { matchesSearch } from '@/lib/search'
import type { PriceCheckDelivery, PriceCheckReport as Report } from '@/lib/types'
import { cn } from '@/lib/utils'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { LoadingPanel } from '@/components/LoadingPanel'

type PriceFilter = 'all' | 'below-minimum' | 'above-cadencier'
const PRICE_FILTERS: { value: PriceFilter; label: string }[] = [
  { value: 'all', label: 'Wszystkie' },
  { value: 'below-minimum', label: 'Poniżej minimum' },
  { value: 'above-cadencier', label: 'Drożej niż cadencier' },
]
const PRICE_PARAMS: Record<PriceFilter, string | null> = {
  all: null,
  'below-minimum': 'ponizej-minimum',
  'above-cadencier': 'drozej-niz-cadencier',
}

/** Weryfikacja albo przyjęcia usprawiedliwione incydentem zamówienia do bazy (`?widok=incydenty`). */
type View = 'verify' | 'incidents'
const VIEW_PARAMS: Record<View, string> = { verify: 'weryfikacja', incidents: 'incydenty' }

/**
 * Zakup bazowy poza bazą: przyjęcia z ostatnich 30 dni, w których artykuł z cadencier (formularza zamówień do bazy)
 * przyszedł od innego dostawcy niż baza. Jeden wiersz na przyjęcie, rozwinięty pokazuje te artykuły; linie z marżą
 * na bonie poniżej minimum z Ustawień sklepu są podświetlone. Sprawę wyjaśnia się z dostawcą: status przyjęcia
 * (zgłoszone, wyjaśnione) z notatką, każda zmiana do cofnięcia. Korekta przypięta do przyjęcia od razu zmienia raport.
 */
export function PriceCheckReport({ storeId }: { storeId: string }) {
  const [params, setParams] = useSearchParams()
  const filter =
    (Object.keys(FILTER_PARAMS) as StatusFilter[]).find((key) => FILTER_PARAMS[key] === params.get('status')) ?? 'open'
  const { expanded, toggle } = useExpanded(`price-check-expanded:${storeId}`)
  const view: View = params.get('widok') === VIEW_PARAMS.incidents ? 'incidents' : 'verify'
  const { text: query, setText: setQuery } = useSearchParamText('szukaj')
  const supplier = params.get('dostawca') ?? ALL_SUPPLIERS
  const period = PERIOD_FILTERS.find((option) => option.value === params.get('okres'))?.value ?? '30'
  const priceFilter =
    (Object.keys(PRICE_PARAMS) as PriceFilter[]).find((key) => PRICE_PARAMS[key] === params.get('ceny')) ?? 'all'
  const setParam = (key: string, value: string | null) =>
    setParams(
      (current) => {
        const updated = new URLSearchParams(current)
        if (value) updated.set(key, value)
        else updated.delete(key)
        return updated
      },
      { replace: true },
    )

  const report = usePriceCheck(storeId)
  const categories = usePriceCheckCategories(storeId).data ?? []
  const all = report.data?.deliveries ?? []
  const suppliers = [...new Map(all.map((delivery) => [supplierKey(delivery), delivery])).values()]
    .sort(
      (a, b) =>
        compareSupplierCodes(a.supplierCode, b.supplierCode) ||
        (a.supplierName ?? '').localeCompare(b.supplierName ?? '', 'pl'),
    )
    .map((delivery) => ({
      value: supplierKey(delivery),
      label: [delivery.supplierCode, delivery.supplierName].filter(Boolean).join(' ') || 'Nieznany dostawca',
    }))
  const from = report.data && period !== '30' ? periodStart(report.data.to, Number(period)) : null
  // Przyjęcie ze statusem wyjaśniania zostaje bez względu na datę, więc okres zawęża tylko te do wyjaśnienia.
  const filtered = all.filter(
    (delivery) =>
      (supplier === ALL_SUPPLIERS || supplierKey(delivery) === supplier) &&
      (!from || delivery.review != null || delivery.documentDate.slice(0, 10) >= from) &&
      (priceFilter !== 'below-minimum' || delivery.belowMinimumCount > 0) &&
      (priceFilter !== 'above-cadencier' || delivery.cadencierDifferenceValue > 0) &&
      (!query ||
        matchesSearch(
          [
            delivery.supplierName,
            delivery.supplierCode,
            delivery.number,
            bonNumber(delivery.number),
            delivery.supplierDocumentNumber,
            ...delivery.lines.flatMap((line) => [line.name, line.brand, line.ean, line.itm8, line.cadencierItm8]),
          ],
          query,
        )),
  )
  const filtersActive = query !== '' || supplier !== ALL_SUPPLIERS || period !== '30' || priceFilter !== 'all'
  const viewCounts = { verify: 0, incidents: 0 }
  filtered.forEach((delivery) => viewCounts[delivery.afterIncident ? 'incidents' : 'verify']++)
  const inView = filtered.filter((delivery) => delivery.afterIncident === (view === 'incidents'))
  const categoryParam = params.get('kategoria')
  const category: CategoryKey =
    categories.find((item) => item.id === categoryParam)?.id ??
    (categoryParam === OTHER_CATEGORY && categories.length > 0 ? OTHER_CATEGORY : ALL_CATEGORIES)
  // W zakładce kategorii przyjęcie pokazuje tylko artykuły tej kategorii i z nich liczy kwoty.
  const deliveries = inView
    .filter((delivery) => inCategory(delivery, category, categories))
    .map((delivery) => {
      if (category === ALL_CATEGORIES) return delivery
      const lines = delivery.lines.filter((line) => regionInCategory(line.regionCode, category, categories))
      if (lines.length === delivery.lines.length) return delivery
      return {
        ...delivery,
        lines,
        linesPurchaseValue: lines.reduce((sum, line) => sum + line.purchaseValue, 0),
        belowMinimumCount: lines.filter((line) => line.belowMinimum).length,
        excessValue: lines.reduce((sum, line) => sum + line.excessValue, 0),
        cadencierDifferenceValue: lines.reduce(
          (sum, line) =>
            line.cadencierPurchasePrice == null
              ? sum
              : sum + Math.round((line.purchasePrice - line.cadencierPurchasePrice) * line.quantity * 100) / 100,
          0,
        ),
      }
    })
  const counts = { open: 0, reported: 0, resolved: 0 }
  deliveries.forEach((delivery) => counts[filterOf(delivery)]++)
  const open = deliveries.filter((delivery) => filterOf(delivery) === 'open')
  const openValue = open.reduce((sum, delivery) => sum + delivery.linesPurchaseValue, 0)
  const openExcess = open.reduce((sum, delivery) => sum + delivery.excessValue, 0)
  const shown = filter === 'all' ? deliveries : deliveries.filter((delivery) => filterOf(delivery) === filter)

  return (
    <>
      <ReportHeader
        title="Zakup bazowy poza bazą"
        freshness={report.data && <ReportFreshness generatedAt={report.data.documentsReportGeneratedAt} />}
        actions={
          <ReportExclusions
            storeId={storeId}
            report="BASE_PURCHASE"
            description="Artykuły z tych nomenklatur i od tych dostawców nie trafiają do raportu. Listy obowiązują w całym sklepie."
          />
        }
      >
        Przyjęcia z ostatnich 30 dni, w których artykuł z cadencier (formularza zamówień do bazy) przyszedł od innego
        dostawcy niż baza, rozpoznany po ITM8 albo EAN-ie. Przyjęcia ze statusem wyjaśniania zostają bez względu na
        datę. Wartości po korektach: korekta przypięta do przyjęcia od razu zmienia raport. Raport pomija prasę od
        Kolportera.
      </ReportHeader>

      {report.isError ? (
        <ReportError error={report.error} onRetry={() => report.refetch()} />
      ) : !report.data ? (
        <LoadingPanel className="h-48 rounded-xl" />
      ) : report.data.cadencierCount === 0 ? (
        <MissingCadencier />
      ) : (
        <>
          <ReportFilters>
            <ReportFilterRow>
              <FilterGroup legend="Przyjęte w ostatnich">
                <SegmentedField
                  label="Okres"
                  size="field"
                  options={PERIOD_FILTERS}
                  value={period}
                  onChange={(next) => setParam('okres', next === '30' ? null : next)}
                />
              </FilterGroup>
              <FilterGroup legend="Status">
                <SegmentedField
                  label="Status"
                  size="field"
                  options={STATUS_FILTERS}
                  value={filter}
                  onChange={(next) => setParam('status', FILTER_PARAMS[next])}
                />
              </FilterGroup>
              <FilterGroup legend="Ceny">
                <SegmentedField
                  label="Ceny"
                  size="field"
                  options={PRICE_FILTERS}
                  value={priceFilter}
                  onChange={(next) => setParam('ceny', PRICE_PARAMS[next])}
                />
              </FilterGroup>
            </ReportFilterRow>
            <ReportFilterGrid>
              <FilterGroup legend="Dostawca">
                <SearchableSelectField
                  label="Dostawca"
                  options={[{ value: ALL_SUPPLIERS, label: 'Wszyscy dostawcy' }, ...suppliers]}
                  value={supplier}
                  onChange={(next) => setParam('dostawca', next && next !== ALL_SUPPLIERS ? next : null)}
                />
              </FilterGroup>
            </ReportFilterGrid>
          </ReportFilters>

          <ViewTabs
            view={view}
            counts={viewCounts}
            incidentDays={report.data.incidentDays}
            onChange={(next) => setParam('widok', next === 'incidents' ? VIEW_PARAMS.incidents : null)}
          />

          <CategoryTabs
            categories={categories}
            deliveries={inView}
            value={category}
            onChange={(next) => setParam('kategoria', next === ALL_CATEGORIES ? null : next)}
          />

          <ReportNotices report={report.data} />

          {view === 'incidents' && <IncidentUpload storeId={storeId} incidentDays={report.data.incidentDays} />}

          <ReportStats>
            <SummaryTile
              status="open"
              value={counts.open}
              detail={
                counts.open
                  ? `zakup ${formatMoney(openValue)} zł${openExcess > 0 ? ` · za drogo o ${formatMoney(openExcess)} zł` : ''}`
                  : 'nic nie czeka'
              }
            />
            <SummaryTile status="reported" value={counts.reported} detail="czekają na odpowiedź" />
            <SummaryTile status="resolved" value={counts.resolved} detail="także starsze niż 30 dni" />
          </ReportStats>

          <ReportToolbar
            search={
              <SearchInput
                value={query}
                onChange={setQuery}
                placeholder="Szukaj: dostawca, bon, faktura, artykuł, EAN, ITM8"
              />
            }
          >
            {filtersActive && (
              <Button
                variant="ghost"
                size="lg"
                onClick={() =>
                  setParams(
                    (current) => {
                      const updated = new URLSearchParams(current)
                      for (const key of ['szukaj', 'dostawca', 'okres', 'ceny']) updated.delete(key)
                      return updated
                    },
                    { replace: true },
                  )
                }
              >
                <XIcon />
                Wyczyść filtry
              </Button>
            )}
            <ReportExportButtons
              storeId={storeId}
              disabled={shown.length === 0}
              table={() => ({
                title: 'Zakup bazowy poza bazą',
                notes: [view === 'incidents' ? 'Po incydentach' : 'Do sprawdzenia'],
                columns: [
                  { header: 'Data', value: (row) => formatDocumentDate(row.delivery.documentDate), width: 11 },
                  { header: 'Bon', value: (row) => bonNumber(row.delivery.number), width: 12 },
                  {
                    header: 'Dostawca',
                    value: (row) => [row.delivery.supplierCode, row.delivery.supplierName].filter(Boolean).join(' '),
                    width: 24,
                  },
                  { header: 'Status', value: (row) => STATUS_STYLES[filterOf(row.delivery)].label, width: 14 },
                  { header: 'ITM8', value: (row) => row.line.itm8.replace(/^0+/, ''), width: 10 },
                  { header: 'EAN', value: (row) => row.line.ean, width: 15 },
                  { header: 'Nazwa', value: (row) => row.line.name, width: 34 },
                  { header: 'Ilość', kind: 'number', value: (row) => row.line.quantity },
                  { header: 'Cena zakupu', kind: 'money', value: (row) => row.line.purchasePrice },
                  { header: 'Cena z cadencier', kind: 'money', value: (row) => row.line.cadencierPurchasePrice },
                  { header: 'Zakup netto', kind: 'money', value: (row) => row.line.purchaseValue },
                  { header: 'Marża %', kind: 'percent', value: (row) => row.line.marginPercent },
                  { header: 'Za drogo zł', kind: 'money', value: (row) => row.line.excessValue },
                ],
                rows: shown.flatMap((delivery) => delivery.lines.map((line) => ({ delivery, line }))),
              })}
            />
          </ReportToolbar>

          <p className="mb-3 text-sm text-muted-foreground tabular-nums">
            {report.data.minMarginPercent == null ? (
              <>
                Bez minimalnej marży linie nie są oceniane.{' '}
                <Link to={storeSettingsPaths.priceCheck} className="underline underline-offset-4 hover:text-foreground">
                  Ustaw ją
                </Link>
              </>
            ) : (
              <>
                <span
                  aria-hidden
                  className="mr-1.5 inline-block size-2.5 rounded-sm bg-red-200 align-middle dark:bg-red-500/40"
                />
                marża poniżej {formatPercent(report.data.minMarginPercent)} od sprzedaży brutto
              </>
            )}
          </p>

          {shown.length === 0 ? (
            <Card className="items-center gap-1 px-6 py-10 text-center">
              <CircleCheckIcon aria-hidden className="mb-1 size-6 text-muted-foreground" />
              <p className="font-medium">
                {filtersActive
                  ? 'Brak przyjęć dla wybranych filtrów'
                  : filter === 'open'
                    ? 'Nic nie czeka na wyjaśnienie'
                    : 'Brak przyjęć z tym statusem'}
              </p>
              <p className="max-w-sm text-sm text-muted-foreground">
                {filtersActive
                  ? 'Zmień albo wyczyść filtry nad listą.'
                  : view === 'incidents'
                    ? `Żadne przyjęcie od innego dostawcy nie przyszło do ${report.data.incidentDays} dni po incydencie z bazy.`
                    : 'W ostatnich 30 dniach artykuły z cadencier przychodziły tylko z bazy.'}
              </p>
            </Card>
          ) : (
            <div className="grid gap-6">
              {STATUS_ORDER.map((status) => {
                const group = shown.filter((delivery) => filterOf(delivery) === status)
                if (group.length === 0) return null
                const style = STATUS_STYLES[status]
                const excess = group.reduce((sum, delivery) => sum + delivery.cadencierDifferenceValue, 0)
                return (
                  <section key={status} aria-label={style.label}>
                    <h3 className="mb-2 flex flex-wrap items-baseline gap-x-2 px-1 text-sm">
                      <span aria-hidden className={cn('size-2.5 self-center rounded-full', style.dot)} />
                      <span className="font-semibold">{style.label}</span>
                      <span className="text-muted-foreground tabular-nums">
                        {group.length} {group.length === 1 ? 'przyjęcie' : 'przyjęć'}
                        {excess > 0 && ` · drożej niż cadencier o ${formatMoney(excess)} zł`}
                      </span>
                    </h3>
                    <Card className="gap-0 divide-y py-0">
                      {group.map((delivery) => (
                        <ReviewedDeliveryRow
                          key={delivery.id}
                          storeId={storeId}
                          report="BASE_PURCHASE"
                          delivery={delivery}
                          emptyText="Po korektach w tym przyjęciu nie ma już artykułów z cadencier od innego dostawcy."
                          open={expanded.has(delivery.id)}
                          onToggle={() => toggle(delivery.id)}
                          pills={
                            <>
                              <MoneyPill
                                label="z cadencier"
                                value={articlesWord(delivery.lines.length)}
                                tone="neutral"
                              />
                              {report.data.minMarginPercent != null && delivery.belowMinimumCount > 0 && (
                                <MoneyPill
                                  label="poniżej minimum"
                                  value={String(delivery.belowMinimumCount)}
                                  tone="loss"
                                />
                              )}
                              <MoneyPill
                                label="zakup"
                                value={`${formatMoney(delivery.linesPurchaseValue)} zł`}
                                tone="neutral"
                              />
                              {delivery.cadencierDifferenceValue > 0 && (
                                <MoneyPill
                                  label="drożej niż cadencier"
                                  value={`${formatMoney(delivery.cadencierDifferenceValue)} zł`}
                                  tone="loss"
                                />
                              )}
                            </>
                          }
                        >
                          <LinesTable delivery={delivery} hasMinimum={report.data.minMarginPercent != null} />
                        </ReviewedDeliveryRow>
                      ))}
                    </Card>
                  </section>
                )
              })}
            </div>
          )}
        </>
      )}
    </>
  )
}

/** Dwie kategorie raportu u góry: do weryfikacji i po incydencie z bazy, z liczbą przyjęć po filtrach. */
function ViewTabs({
  view,
  counts,
  incidentDays,
  onChange,
}: {
  view: View
  counts: Record<View, number>
  incidentDays: number
  onChange: (view: View) => void
}) {
  const tabs: { value: View; label: string; detail: string; icon: typeof SearchCheckIcon; tone: string }[] = [
    {
      value: 'verify',
      label: 'Do weryfikacji',
      detail: 'zakup u innego dostawcy bez powodu z bazy',
      icon: SearchCheckIcon,
      tone: 'border-amber-300 bg-amber-50 text-amber-950 dark:border-amber-500/40 dark:bg-amber-500/10 dark:text-amber-100 [&_[data-icon]]:bg-amber-500 [&_[data-icon]]:text-white',
    },
    {
      value: 'incidents',
      label: 'Po incydencie z bazy',
      detail: `baza nie dowiozła: przyjęcie do ${incidentDays} dni po incydencie`,
      icon: PackageXIcon,
      tone: 'border-sky-300 bg-sky-50 text-sky-950 dark:border-sky-500/40 dark:bg-sky-500/10 dark:text-sky-100 [&_[data-icon]]:bg-sky-600 [&_[data-icon]]:text-white',
    },
  ]
  return (
    <div role="tablist" aria-label="Kategoria" className="mb-2 grid gap-2 sm:grid-cols-2">
      {tabs.map((tab) => {
        const selected = tab.value === view
        const Icon = tab.icon
        return (
          <button
            key={tab.value}
            type="button"
            role="tab"
            aria-selected={selected}
            onClick={() => onChange(tab.value)}
            className={cn(
              'flex items-center gap-3 rounded-xl border px-4 py-3 text-left transition-[background-color,border-color,box-shadow,transform] duration-150 ease-out outline-none focus-visible:ring-3 focus-visible:ring-ring/50 active:scale-[0.99] motion-reduce:active:scale-100',
              selected
                ? cn('shadow-sm', tab.tone)
                : 'bg-card text-foreground hover:bg-muted/60 [&_[data-icon]]:bg-muted [&_[data-icon]]:text-muted-foreground',
            )}
          >
            <span
              data-icon
              aria-hidden
              className="flex size-9 shrink-0 items-center justify-center rounded-lg transition-colors duration-150"
            >
              <Icon className="size-4.5" />
            </span>
            <span className="min-w-0 flex-1">
              <span className="block font-semibold">{tab.label}</span>
              <span className={cn('block text-sm', selected ? 'opacity-80' : 'text-muted-foreground')}>
                {tab.detail}
              </span>
            </span>
            <span className="text-2xl font-semibold tabular-nums">{counts[tab.value]}</span>
          </button>
        )
      })}
    </div>
  )
}

/** Skąd raport ma dane: lista cadencier z ustawień i dokumenty; ostrzega, gdy dokumenty nie sięgają do dziś. */
function ReportNotices({ report }: { report: Report }) {
  const documentsBehind = !report.documentsCoveredUntil || report.documentsCoveredUntil < report.to
  return (
    <div className="mb-4 grid gap-2 text-sm">
      <p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-muted-foreground tabular-nums">
        <span>
          Przyjęcia {formatDocumentDate(report.from)} – {formatDocumentDate(report.to)} · cadencier:{' '}
          {countFormat.format(report.cadencierCount)} artykułów · baza: dostawcy {report.baseSupplierCodes.join(' i ')}
        </span>
        <ReportFreshness generatedAt={report.cadencierGeneratedAt ?? report.cadencierImportedAt} />
      </p>
      {report.cadencierNumber ? (
        <p className="text-muted-foreground tabular-nums">
          Ceny z cadencier {report.cadencierNumber}
          {report.cadencierFrom && `, obowiązuje od ${formatDocumentDate(report.cadencierFrom)}`}
        </p>
      ) : (
        <p className="flex items-start gap-2 text-amber-700 dark:text-amber-400">
          <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
          Brak obowiązującego cadencier, więc raport nie zna jego cen. Sprawdź plan i pliki TOP w Imporcie danych.
        </p>
      )}
      {documentsBehind && (
        <p className="flex items-start gap-2 text-amber-700 dark:text-amber-400">
          <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
          {report.documentsCoveredUntil
            ? `Dokumenty są wgrane do ${formatDocumentDate(report.documentsCoveredUntil)}, więc późniejszych przyjęć w raporcie nie ma.`
            : 'Brak wgranych dokumentów. Wgraj raport Wejścia/Wyjścia w Imporcie danych.'}
        </p>
      )}
    </div>
  )
}

function MissingCadencier() {
  const canEdit = useCan('REPORT_BASE_PURCHASES', 'EDIT')
  return (
    <Card className="items-center gap-2 px-6 py-10 text-center">
      <InfoIcon aria-hidden className="size-6 text-muted-foreground" />
      <p className="font-medium">Wgraj listę artykułów z cadencier</p>
      <p className="max-w-md text-sm text-muted-foreground">
        Raport sprawdza artykuły z listy „OBECNE W CADENCIER” kupione u innego dostawcy niż baza.
        {!canEdit && ' Wgrywa ją osoba z uprawnieniem do edycji sprzedaży.'}
      </p>
      {canEdit && (
        <Button render={<Link to={storeSettingsPaths.priceCheck} />} variant="outline" size="lg">
          <UploadIcon />
          Przejdź do ustawień
        </Button>
      )}
    </Card>
  )
}

function LinesTable({ delivery, hasMinimum }: { delivery: PriceCheckDelivery; hasMinimum: boolean }) {
  return (
    <div className="overflow-x-auto rounded-lg border bg-background shadow-xs">
      <Table className="tabular-nums">
        <TableHeader className="bg-muted/60">
          <TableRow className="hover:bg-transparent">
            <TableHead className="pl-4">Artykuł</TableHead>
            <TableHead className="text-right">Ilość</TableHead>
            <TableHead className="text-right">
              Cena zakupu<span className="block text-xs font-normal text-muted-foreground">netto, za szt.</span>
            </TableHead>
            <TableHead className="text-right">Zakup zł</TableHead>
            <TableHead className="text-right">
              Na bonie<span className="block text-xs font-normal text-muted-foreground">sprzedaż brutto</span>
            </TableHead>
            <TableHead className="text-right">Marża</TableHead>
            <TableHead className="text-right">
              Cena z cadencier
              <span className="block text-xs font-normal text-muted-foreground">aktualna, zakup netto</span>
            </TableHead>
            {hasMinimum && (
              <>
                <TableHead className="text-right">
                  Max cena zakupu<span className="block text-xs font-normal text-muted-foreground">dla minimum</span>
                </TableHead>
                <TableHead className="pr-4 text-right">Za drogo zł</TableHead>
              </>
            )}
          </TableRow>
        </TableHeader>
        <TableBody>
          {delivery.lines.map((line) => (
            <TableRow
              key={line.itm8}
              className={cn(
                line.belowMinimum && 'bg-red-50 hover:bg-red-100/70 dark:bg-red-500/10 dark:hover:bg-red-500/15',
              )}
            >
              <TableCell className="max-w-80 pl-4 whitespace-normal">
                <p className="font-medium">
                  {line.name ?? 'Bez nazwy'}
                  {line.corrected && (
                    <span className="ml-1 text-muted-foreground" title="Po korekcie">
                      *
                    </span>
                  )}
                  <ArticleStatsButton article={{ ...line, itm8: line.cadencierItm8 ?? line.itm8 }} className="ml-1" />
                </p>
                <p className="text-xs text-muted-foreground">
                  {[line.brand, line.ean && `EAN ${line.ean}`, `ITM8 ${line.itm8}`].filter(Boolean).join(' · ')}
                </p>
                {line.cadencierItm8 && (
                  <p className="text-xs text-muted-foreground">
                    w cadencier jako ITM8 {line.cadencierItm8} (ten sam EAN)
                  </p>
                )}
                {line.incidentDate && (
                  <p
                    className="mt-1 inline-flex items-center gap-1 rounded bg-sky-50 px-1.5 py-0.5 text-xs font-medium text-sky-900 dark:bg-sky-500/10 dark:text-sky-200"
                    title={line.incidentComment ?? undefined}
                  >
                    <PackageXIcon aria-hidden className="size-3.5 shrink-0" />
                    Incydent z bazy {formatDocumentDate(line.incidentDate)}
                    {line.incidentReason && `: ${line.incidentReason}`}
                  </p>
                )}
              </TableCell>
              <TableCell className="text-right">{formatQuantity(line.quantity)}</TableCell>
              <TableCell className="text-right font-medium">{formatPrice(line.purchasePrice)}</TableCell>
              <TableCell className="text-right">{formatMoney(line.purchaseValue)}</TableCell>
              <TableCell className="text-right">
                {formatPrice(line.salePriceGross) || '–'}
                {line.cadencierPrice != null && line.cadencierPrice !== line.salePriceGross && (
                  <span className="block text-xs text-muted-foreground">
                    cadencier {formatPrice(line.cadencierPrice)}
                  </span>
                )}
              </TableCell>
              <TableCell className={cn('text-right font-medium', line.belowMinimum && 'text-destructive')}>
                {formatPercent(line.marginPercent) || '–'}
              </TableCell>
              <TableCell className="text-right">
                {line.cadencierPurchasePrice == null ? (
                  <span className="text-xs text-muted-foreground">brak ceny</span>
                ) : (
                  <>
                    <span className="block">{formatPrice(line.cadencierPurchasePrice)}</span>
                    <CadencierDifference
                      purchasePrice={line.purchasePrice}
                      cadencierPrice={line.cadencierPurchasePrice}
                    />
                  </>
                )}
              </TableCell>
              {hasMinimum && (
                <>
                  <TableCell className="text-right">{formatPrice(line.targetPurchasePrice) || '–'}</TableCell>
                  <TableCell className="pr-4 text-right font-semibold">
                    {line.belowMinimum ? formatMoney(line.excessValue) : '–'}
                  </TableCell>
                </>
              )}
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  )
}

import { type ReactNode, useState } from 'react'
import { CircleCheckIcon, TriangleAlertIcon, XIcon } from 'lucide-react'
import { useSearchParams } from 'react-router'
import type { UseQueryResult } from '@tanstack/react-query'

import { SegmentedField, SearchableSelectField } from '@/components/form'
import { compareSupplierCodes } from '@/lib/supplier-order'
import { ReportFreshness } from '@/components/ReportFreshness'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { bonNumber, formatDocumentDate, formatMoney } from '@/features/documents/format'
import { type ReviewedReport, usePriceCheckCategories } from '@/features/sales/api'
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
  CategoryTabs,
  FILTER_PARAMS,
  filterOf,
  inCategory,
  MoneyPill,
  OTHER_CATEGORY,
  PERIOD_FILTERS,
  type PeriodOption,
  periodStart,
  regionInCategory,
  ReviewedDeliveryRow,
  type ReviewedDelivery,
  STATUS_FILTERS,
  STATUS_ORDER,
  STATUS_STYLES,
  type StatusFilter,
  SummaryTile,
  supplierKey,
  useExpanded,
} from '@/features/sales/price-review'
import { matchesSearch } from '@/lib/search'
import { cn } from '@/lib/utils'
import { useLoadMore } from '@/lib/use-load-more'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { LoadingPanel } from '@/components/LoadingPanel'

/** Przyjęcia rysujemy porcjami przy przewijaniu, bo w dłuższym okresie są ich setki. */
const PAGE = 30

type ArticleLine = {
  regionCode: string | null
  name: string | null
  brand: string | null
  ean: string | null
  itm8: string
  purchaseValue: number
  excessValue: number | null
}

type Delivery = Omit<ReviewedDelivery, 'lines'> & {
  linesPurchaseValue: number
  excessValue: number
  lines: ArticleLine[]
}

type Report<D extends Delivery> = {
  from: string
  to: string
  documentsCoveredUntil: string | null
  documentsReportGeneratedAt: string | null
  deliveries: D[]
}

/**
 * Raport przyjęć z ostatnich 30 dni wyjaśnianych z dostawcą, jeden wiersz na przyjęcie: przepłacone artykuły i za niskie
 * marże. Różnią je opis, nazwy kwot i tabela artykułów (`renderLines`).
 */
export function ReviewedReportPage<D extends Delivery>({
  storeId,
  report: reportKind,
  query: report,
  title,
  intro,
  actions,
  notice,
  filters,
  filterParams = [],
  periods = PERIOD_FILTERS,
  linesLabel,
  excessLabel,
  emptyDeliveryText,
  nothingFoundText,
  renderLines,
  renderBadges,
  renderPills,
  renderDataEntry,
  countsExcess = () => true,
  lineExcess = (line) => line.excessValue ?? 0,
}: {
  storeId: string
  report: ReviewedReport
  query: UseQueryResult<Report<D>>
  title: string
  /** Krótki opis pod tytułem; bez niego od razu raport. */
  intro?: ReactNode
  /** Przyciski w prawym rogu nagłówka, np. ustawienia raportu. */
  actions?: ReactNode
  /** Dodatkowe ostrzeżenie nad kafelkami. */
  notice?: ReactNode
  /** Filtry tego raportu, w wierszu z okresem. */
  filters?: ReactNode
  /** Parametry adresu filtrów z `filters`: czyści je „Wyczyść filtry”. */
  filterParams?: string[]
  /**
   * Okresy do wyboru (`?okres=`, domyślnie 30 dni). Krótsze niż okres raportu zawęża przeglądarka; dłuższy raport
   * pobiera sam, z tym samym parametrem adresu.
   */
  periods?: PeriodOption[]
  /** Podpis liczby artykułów w wierszu przyjęcia. */
  linesLabel: string
  /** Podpis kwoty `excessValue`. */
  excessLabel: string
  emptyDeliveryText: string
  nothingFoundText: string
  renderLines: (delivery: D) => ReactNode
  /** Dodatkowe plakietki w wierszu przyjęcia (bez przycisków, bo wiersz sam jest przyciskiem). */
  renderBadges?: (delivery: D) => ReactNode
  /** Plakietki wiersza przyjęcia zamiast domyślnych (liczba artykułów, zakup, kwota). */
  renderPills?: (delivery: D) => ReactNode
  /** Własna akcja wprowadzania danych w rozwiniętym przyjęciu (bez niej zwykły „Bon do wprowadzania danych”). */
  renderDataEntry?: (delivery: D) => ReactNode
  /** Czy kwota artykułu wchodzi do kwoty przyjęcia (przy przeliczeniu w zakładce kategorii). */
  countsExcess?: (line: D['lines'][number]) => boolean
  /** Kwota artykułu do kwoty przyjęcia (domyślnie `excessValue`). */
  lineExcess?: (line: D['lines'][number]) => number
}) {
  const [params, setParams] = useSearchParams()
  const filter =
    (Object.keys(FILTER_PARAMS) as StatusFilter[]).find((key) => FILTER_PARAMS[key] === params.get('status')) ?? 'open'
  const { expanded, toggle } = useExpanded(`${reportKind}-expanded:${storeId}`)
  const { text: search, setText: setSearch } = useSearchParamText('szukaj')
  const supplier = params.get('dostawca') ?? ALL_SUPPLIERS
  const period = periods.find((option) => option.value === params.get('okres'))?.value ?? '30'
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
      (!search ||
        matchesSearch(
          [
            delivery.supplierName,
            delivery.supplierCode,
            delivery.number,
            bonNumber(delivery.number),
            delivery.supplierDocumentNumber,
            ...delivery.lines.flatMap((line) => [line.name, line.brand, line.ean, line.itm8]),
          ],
          search,
        )),
  )
  const filtersActive =
    search !== '' || supplier !== ALL_SUPPLIERS || period !== '30' || filterParams.some((key) => params.has(key))
  const categoryParam = params.get('kategoria')
  const category =
    categories.find((item) => item.id === categoryParam)?.id ??
    (categoryParam === OTHER_CATEGORY && categories.length > 0 ? OTHER_CATEGORY : ALL_CATEGORIES)
  // W zakładce kategorii przyjęcie pokazuje tylko artykuły tej kategorii, a kwoty liczą się z nich, żeby osoba od
  // jednej części sklepu (np. świeże) nie dostawała artykułów drugiej (suche) z tego samego bonu.
  const deliveries = filtered
    .filter((delivery) => inCategory(delivery, category, categories))
    .map((delivery) => {
      if (category === ALL_CATEGORIES) return delivery
      const lines = delivery.lines.filter((line) => regionInCategory(line.regionCode, category, categories))
      if (lines.length === delivery.lines.length) return delivery
      return {
        ...delivery,
        lines,
        linesPurchaseValue: lines.reduce((sum, line) => sum + line.purchaseValue, 0),
        excessValue: lines.filter(countsExcess).reduce((sum, line) => sum + lineExcess(line), 0),
      }
    })
  const counts = { open: 0, reported: 0, resolved: 0 }
  deliveries.forEach((delivery) => counts[filterOf(delivery)]++)
  const openExcess = deliveries
    .filter((delivery) => filterOf(delivery) === 'open')
    .reduce((sum, delivery) => sum + delivery.excessValue, 0)
  const shown = filter === 'all' ? deliveries : deliveries.filter((delivery) => filterOf(delivery) === filter)
  // Kolejność jak na ekranie (grupy statusów), z niej pierwsze `limit` przyjęć; zmiana filtrów zaczyna od nowa.
  const ordered = STATUS_ORDER.flatMap((status) => shown.filter((delivery) => filterOf(delivery) === status))
  const listKey = [filter, search, supplier, period, ...filterParams.map((key) => params.get(key))].join('|')
  const [paging, setPaging] = useState({ key: listKey, limit: PAGE })
  const limit = paging.key === listKey ? paging.limit : PAGE
  const visible = new Set(ordered.slice(0, limit).map((delivery) => delivery.id))
  const more = useLoadMore<HTMLDivElement>(
    () => setPaging({ key: listKey, limit: limit + PAGE }),
    limit < ordered.length,
    limit,
  )

  const exportRows = ordered.flatMap((delivery) => delivery.lines.map((line) => ({ delivery, line })))

  return (
    <>
      <ReportHeader
        title={title}
        freshness={report.data && <ReportFreshness generatedAt={report.data.documentsReportGeneratedAt} />}
        actions={actions}
      >
        {intro}
      </ReportHeader>

      {report.isError ? (
        <ReportError error={report.error} onRetry={() => report.refetch()} />
      ) : !report.data ? (
        <LoadingPanel className="h-48 rounded-xl" />
      ) : (
        <>
          <ReportFilters>
            <ReportFilterRow>
              <FilterGroup legend="Przyjęte w ostatnich">
                <SegmentedField
                  label="Przyjęte w ostatnich"
                  size="field"
                  options={periods}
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
              {filters}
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

          <CategoryTabs
            categories={categories}
            deliveries={filtered}
            value={category}
            onChange={(next) => setParam('kategoria', next === ALL_CATEGORIES ? null : next)}
          />

          <ReportNotices report={report.data} notice={notice} />

          <ReportStats>
            <SummaryTile
              status="open"
              value={counts.open}
              detail={counts.open ? `${excessLabel} ${formatMoney(openExcess)} zł` : 'nic nie czeka'}
            />
            <SummaryTile status="reported" value={counts.reported} detail="czekają na odpowiedź" />
            <SummaryTile status="resolved" value={counts.resolved} detail="także starsze niż 30 dni" />
          </ReportStats>

          <ReportToolbar
            search={
              <SearchInput
                value={search}
                onChange={setSearch}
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
                      for (const key of ['szukaj', 'dostawca', 'okres', ...filterParams]) updated.delete(key)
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
              disabled={exportRows.length === 0}
              table={() => ({
                title,
                notes: [`Przyjęcia ${formatDocumentDate(report.data.from)} – ${formatDocumentDate(report.data.to)}`],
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
                  { header: 'Marka', value: (row) => row.line.brand, width: 14 },
                  { header: 'Zakup netto', kind: 'money', value: (row) => row.line.purchaseValue },
                  {
                    header: excessLabel.charAt(0).toUpperCase() + excessLabel.slice(1),
                    kind: 'money',
                    value: (row) => lineExcess(row.line),
                  },
                ],
                rows: exportRows,
              })}
            />
          </ReportToolbar>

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
                {filtersActive ? 'Zmień albo wyczyść filtry nad listą.' : nothingFoundText}
              </p>
            </Card>
          ) : (
            <div className="grid gap-6">
              {STATUS_ORDER.map((status) => {
                const group = shown.filter((delivery) => filterOf(delivery) === status)
                const rows = group.filter((delivery) => visible.has(delivery.id))
                if (rows.length === 0) return null
                const style = STATUS_STYLES[status]
                const excess = group.reduce((sum, delivery) => sum + delivery.excessValue, 0)
                return (
                  <section key={status} aria-label={style.label}>
                    <h3 className="mb-2 flex flex-wrap items-baseline gap-x-2 px-1 text-sm">
                      <span aria-hidden className={cn('size-2.5 self-center rounded-full', style.dot)} />
                      <span className="font-semibold">{style.label}</span>
                      <span className="text-muted-foreground tabular-nums">
                        {group.length} {group.length === 1 ? 'przyjęcie' : 'przyjęć'}
                        {excess > 0 && ` · ${excessLabel} ${formatMoney(excess)} zł`}
                      </span>
                    </h3>
                    <Card className="gap-0 divide-y py-0">
                      {rows.map((delivery) => (
                        <ReviewedDeliveryRow
                          key={delivery.id}
                          storeId={storeId}
                          report={reportKind}
                          delivery={delivery}
                          emptyText={emptyDeliveryText}
                          open={expanded.has(delivery.id)}
                          onToggle={() => toggle(delivery.id)}
                          dataEntry={renderDataEntry?.(delivery)}
                          pills={
                            renderPills ? (
                              renderPills(delivery)
                            ) : (
                              <>
                                <MoneyPill
                                  label={linesLabel}
                                  value={articlesWord(delivery.lines.length)}
                                  tone="neutral"
                                />
                                <MoneyPill
                                  label="zakup"
                                  value={`${formatMoney(delivery.linesPurchaseValue)} zł`}
                                  tone="neutral"
                                />
                                {delivery.excessValue > 0 && (
                                  <MoneyPill
                                    label={excessLabel}
                                    value={`${formatMoney(delivery.excessValue)} zł`}
                                    tone="loss"
                                  />
                                )}
                                {renderBadges?.(delivery)}
                              </>
                            )
                          }
                        >
                          {renderLines(delivery)}
                        </ReviewedDeliveryRow>
                      ))}
                    </Card>
                  </section>
                )
              })}
              {limit < ordered.length && <div ref={more} aria-hidden className="h-1" />}
            </div>
          )}
        </>
      )}
    </>
  )
}

/** Skąd raport ma dane; ostrzega, gdy dokumenty nie sięgają do dziś. */
function ReportNotices({
  report,
  notice,
}: {
  report: Pick<Report<Delivery>, 'from' | 'to' | 'documentsCoveredUntil'>
  notice: ReactNode
}) {
  const behind = !report.documentsCoveredUntil || report.documentsCoveredUntil < report.to
  return (
    <div className="mb-4 grid gap-2 text-sm">
      <p className="text-muted-foreground tabular-nums">
        Przyjęcia {formatDocumentDate(report.from)} – {formatDocumentDate(report.to)}
      </p>
      {behind && (
        <p className="flex items-start gap-2 text-amber-700 dark:text-amber-400">
          <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
          {report.documentsCoveredUntil
            ? `Dokumenty są wgrane do ${formatDocumentDate(report.documentsCoveredUntil)}, więc późniejszych przyjęć w raporcie nie ma.`
            : 'Brak wgranych dokumentów. Wgraj raport Wejścia/Wyjścia w Imporcie danych.'}
        </p>
      )}
      {notice}
    </div>
  )
}

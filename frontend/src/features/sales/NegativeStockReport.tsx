import { ChevronDownIcon } from 'lucide-react'
import { Fragment, type ReactNode, useMemo, useState } from 'react'

import { DateField, NomenclatureTreeField, SegmentedField, SearchableSelectField, TextField } from '@/components/form'
import { compareSupplierCodes } from '@/lib/supplier-order'
import { ReportFreshness } from '@/components/ReportFreshness'
import { SearchInput } from '@/components/SearchInput'
import { SortableHead } from '@/components/SortableHead'
import { Card } from '@/components/ui/card'
import { TableBody, TableCell, TableHeader, TableRow } from '@/components/ui/table'
import { formatDocumentDate, formatMoney, formatQuantity } from '@/features/documents/format'
import { type NegativeStockQuery, useNegativeStock, useSalesNomenclatures } from '@/features/sales/api'
import { InsertIntoDataEntry } from '@/features/data-entry/InsertIntoDataEntry'
import { emptyRow, withScannedProduct } from '@/features/data-entry/rows'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import type { TaskItemDraft } from '@/features/tasks/api'
import { AssignTaskButton } from '@/features/tasks/AssignTaskButton'
import { taskMoney, taskNumber, useTaskSelection, useTaskSource } from '@/features/tasks/task-helpers'
import { TaskSelectCell, TaskSelectHead, TaskSelectionBar } from '@/features/tasks/task-selection'
import { FilterGroup, StatTile } from '@/features/sales/report-parts'
import { ReportExportButtons } from '@/features/sales/report-export'
import {
  FilterSwitch,
  ReportEmpty,
  ReportError,
  ReportFilterGrid,
  ReportFilterRow,
  ReportFilters,
  ReportHeader,
  ReportStats,
  ReportSwitches,
  ReportToolbar,
} from '@/features/sales/report-layout'
import { ExclusionButtons, ReportExcludedDialog, useArticleExclusion } from '@/features/sales/ReportExcludedArticles'
import { rangeError, useReportParams } from '@/features/sales/report-period'
import { addDays, todayIso } from '@/lib/dates'
import { nextSort, type SortAccessors, sortRows, type SortState } from '@/lib/table-sort'
import type {
  DataEntryCatalogProduct,
  NegativeStockCounterpart,
  NegativeStockDelivery,
  NegativeStockItem,
} from '@/lib/types'
import { useLoadMore } from '@/lib/use-load-more'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'
import { LoadingPanel } from '@/components/LoadingPanel'

const PAGE = 100
const DEFAULT_DAYS = 14
const DEFAULT_PERIOD_DAYS = 30
const ALL_SUPPLIERS = 'all'
const NO_SUPPLIER = 'none'

const DELIVERY: { value: NegativeStockDelivery; label: string; param: string | null; hint: string }[] = [
  {
    value: 'NO_DELIVERY_SINCE',
    label: 'Bez dostawy od',
    param: null,
    hint: 'Stan na minusie, a dostawy nie było od podanej liczby dni (albo nigdy). Jeśli towar się sprzedaje, przyjechał najpewniej pod innym kodem.',
  },
  {
    value: 'NEVER',
    label: 'Nigdy bez dostawy',
    param: 'nigdy',
    hint: 'Artykuły, do których nigdy nic nie przyszło, a stan mają na minusie: sprzedają się pod kodem, pod którym towar nie jest przyjmowany.',
  },
  {
    value: 'DELIVERED_IN',
    label: 'Z dostawą w okresie',
    param: 'w-okresie',
    hint: 'Była dostawa w wybranym okresie, a stan i tak jest na minusie: przyjęto za mało albo sprzedaż idzie pod innym kodem.',
  },
  { value: 'ANY', label: 'Wszystkie', param: 'wszystkie', hint: 'Wszystkie artykuły ze stanem na minusie.' },
]

const DEFAULT_TOLERANCE = 20
const TOLERANCES = [10, 20, 30, 50]

const CADENCIER = [
  { value: 'all', label: 'Wszystkie', param: null },
  { value: 'with', label: 'W cadencier', param: 'tak' },
  { value: 'without', label: 'Poza', param: 'nie' },
] as const

type SortKey = 'itm8' | 'name' | 'delivery' | 'stock' | 'pair' | 'value' | 'sold' | 'lastSale'

const SORT_PARAMS: Record<SortKey, string> = {
  itm8: 'itm8',
  name: 'nazwa',
  delivery: 'dostawa',
  stock: 'stan',
  pair: 'para',
  value: 'wartosc',
  sold: 'sprzedaz',
  lastSale: 'ostatnia',
}

const DEFAULT_SORT: SortState<SortKey> = { key: 'value', direction: 'asc' }

const decimal = (text: string) => Number(text.replace(',', '.'))
const money = (value: number) => `${formatMoney(value)} zł`
const itm8Label = (itm8: string) => itm8.replace(/^0+/, '')
const daysAgo = (days: number) => (days === 0 ? 'dziś' : days === 1 ? 'wczoraj' : `${formatQuantity(days)} dni temu`)

function matches(item: NegativeStockItem, words: string[]) {
  const text = [item.name, item.brand, item.ean, item.itm8, item.supplierName, item.supplierCode]
    .join(' ')
    .toLowerCase()
  return words.every((word) => text.includes(word))
}

export function NegativeStockReport({ storeId }: { storeId: string }) {
  const nomenclatures = useSalesNomenclatures(storeId)
  const { params, update } = useReportParams()

  const daysField = useSearchParamText('dni')
  const searchField = useSearchParamText('szukaj')

  const delivery = DELIVERY.find((option) => option.param === params.get('dostawy')) ?? DELIVERY[0]
  const days = daysField.debounced === '' ? DEFAULT_DAYS : decimal(daysField.debounced)
  const daysError =
    delivery.value !== 'NO_DELIVERY_SINCE' || (Number.isInteger(days) && days >= 1)
      ? undefined
      : 'Podaj liczbę dni od 1.'
  const today = todayIso()
  const from = params.get('od') ?? addDays(today, -(DEFAULT_PERIOD_DAYS - 1))
  const to = params.get('do') ?? today
  const periodError = (delivery.value === 'DELIVERED_IN' && rangeError({ from, to })) || undefined

  const query: NegativeStockQuery = {
    delivery: delivery.value,
    days: delivery.value === 'NO_DELIVERY_SINCE' ? days : DEFAULT_DAYS,
    from: delivery.value === 'DELIVERED_IN' ? from : null,
    to: delivery.value === 'DELIVERED_IN' ? to : null,
    withProduction: params.get('produkcja') === 'tak',
    nomenclatures: [...new Set(params.getAll('nom'))].sort(),
    pairTolerance: TOLERANCES.find((value) => String(value) === params.get('tolerancja')) ?? DEFAULT_TOLERANCE,
  }
  const valid = !daysError && !periodError
  const report = useNegativeStock(storeId, query, valid)

  const supplier = params.get('dostawca') ?? ALL_SUPPLIERS
  const cadencier = CADENCIER.find((option) => option.param === params.get('cadencier')) ?? CADENCIER[0]
  const onlySelling = params.get('sprzedaje') === 'tak'
  const onlyPaired = params.get('podobne') === 'tak'
  const sortKey = (Object.keys(SORT_PARAMS) as SortKey[]).find((key) => SORT_PARAMS[key] === params.get('sortuj'))
  const direction = params.get('kierunek') === 'malejaco' ? 'desc' : 'asc'
  const sort = useMemo<SortState<SortKey>>(
    () => (sortKey ? { key: sortKey, direction } : DEFAULT_SORT),
    [sortKey, direction],
  )
  const onSort = (column: SortKey) => {
    const next = nextSort(sort, column)
    update({ sortuj: SORT_PARAMS[next.key], kierunek: next.direction === 'desc' ? 'malejaco' : null })
  }

  const inPeriod = report.data?.delivery === 'DELIVERED_IN'
  const accessors = useMemo<SortAccessors<NegativeStockItem, SortKey>>(
    () => ({
      itm8: (item) => item.itm8,
      name: (item) => item.name,
      delivery: (item) => item.lastDeliveryDate,
      stock: (item) => item.stock,
      pair: (item) => item.counterparts[0]?.similarity ?? null,
      value: (item) => item.stockValue,
      sold: (item) => item.soldQuantity,
      lastSale: (item) => item.lastSale,
    }),
    [],
  )

  const items = useMemo(() => {
    const words = searchField.debounced.toLowerCase().split(/\s+/).filter(Boolean)
    const filtered = (report.data?.items ?? []).filter(
      (item) =>
        (supplier === ALL_SUPPLIERS ||
          (supplier === NO_SUPPLIER ? item.supplierCode == null : item.supplierCode === supplier)) &&
        (cadencier.value === 'all' || item.cadencier === (cadencier.value === 'with')) &&
        (!onlySelling || item.soldQuantity > 0) &&
        (!onlyPaired || item.counterparts.length > 0) &&
        matches(item, words),
    )
    return sortRows(filtered, accessors, sort)
  }, [report.data, searchField.debounced, supplier, cadencier.value, onlySelling, onlyPaired, accessors, sort])

  const suppliers = useMemo(() => {
    const found = new Map<string, { name: string | null; count: number }>()
    let without = 0
    for (const item of report.data?.items ?? []) {
      if (!item.supplierCode) {
        without++
        continue
      }
      const known = found.get(item.supplierCode)
      found.set(item.supplierCode, { name: item.supplierName, count: (known?.count ?? 0) + 1 })
    }
    return {
      without,
      list: [...found.entries()].sort(([a], [b]) => compareSupplierCodes(a, b)),
    }
  }, [report.data])

  const search = (
    <SearchInput
      value={searchField.text}
      onChange={searchField.setText}
      placeholder="Szukaj: nazwa, marka, EAN, ITM8, dostawca"
    />
  )

  return (
    <>
      <ReportHeader
        title="Ujemne stany"
        freshness={report.data && <ReportFreshness generatedAt={report.data.stockReportGeneratedAt} />}
      >
        Artykuły ze stanem na minusie. Stan schodzi poniżej zera, gdy towar się sprzedaje, a nie przyjechał pod tym
        kodem: dostawa weszła pod innym artykułem albo kasa sprzedaje pod złym EAN-em. Dostawa to przyjęcie PZ albo
        towar od innego sklepu. Bez produkcji, mięsa i garmażu, chyba że je włączysz.
      </ReportHeader>

      <ReportFilters hint={delivery.hint}>
        <ReportFilterRow>
          <FilterGroup legend="Dostawy">
            <SegmentedField
              label="Dostawy"
              size="field"
              options={DELIVERY.map(({ value, label }) => ({ value, label }))}
              value={delivery.value}
              onChange={(next) => update({ dostawy: DELIVERY.find((option) => option.value === next)?.param ?? null })}
            />
          </FilterGroup>
          {delivery.value === 'NO_DELIVERY_SINCE' && (
            <FilterGroup legend="Bez dostawy od">
              <TextField
                label={`Dni (domyślnie ${DEFAULT_DAYS})`}
                inputMode="numeric"
                value={daysField.text}
                onChange={(event) => daysField.setText(event.target.value)}
                error={daysError}
                className="w-full sm:w-44"
              />
            </FilterGroup>
          )}
          {delivery.value === 'DELIVERED_IN' && (
            <FilterGroup legend="Okres dostawy">
              <div className="flex flex-wrap items-start gap-3">
                <DateField
                  label="Od"
                  value={from}
                  max={to}
                  onChange={(next) => update({ od: next || null })}
                  error={periodError}
                  shortcuts={[
                    { label: 'Tydzień temu', value: addDays(today, -6) },
                    { label: '30 dni temu', value: addDays(today, -29) },
                    { label: '90 dni temu', value: addDays(today, -89) },
                  ]}
                  className="w-full sm:w-48"
                />
                <DateField
                  label="Do"
                  value={to}
                  min={from}
                  max={today}
                  onChange={(next) => update({ do: next || null })}
                  shortcuts={[{ label: 'Dziś', value: today }]}
                  className="w-full sm:w-48"
                />
              </div>
            </FilterGroup>
          )}
          <FilterGroup legend="Cadencier">
            <SegmentedField
              label="Cadencier"
              size="field"
              options={CADENCIER.map(({ value, label }) => ({ value, label }))}
              value={cadencier.value}
              onChange={(next) =>
                update({ cadencier: CADENCIER.find((option) => option.value === next)?.param ?? null })
              }
            />
          </FilterGroup>
          <FilterGroup legend="Stan podobnego na plusie">
            <SegmentedField
              label="Stan podobnego na plusie"
              size="field"
              options={TOLERANCES.map((value) => ({ value: String(value), label: `±${value}%` }))}
              value={String(query.pairTolerance)}
              onChange={(next) => update({ tolerancja: next === String(DEFAULT_TOLERANCE) ? null : next })}
            />
          </FilterGroup>
        </ReportFilterRow>

        <ReportFilterGrid>
          <FilterGroup legend="Nomenklatura">
            <NomenclatureTreeField
              label="Nomenklatura"
              hideLabel
              options={nomenclatures.data}
              loading={nomenclatures.isPending}
              value={query.nomenclatures}
              onChange={(codes) => update({ nom: codes })}
            />
          </FilterGroup>
          <FilterGroup legend="Dostawca">
            <SearchableSelectField
              label="Ostatni dostawca"
              options={[
                { value: ALL_SUPPLIERS, label: 'Wszyscy dostawcy' },
                ...(suppliers.without > 0
                  ? [{ value: NO_SUPPLIER, label: `Bez przyjęcia PZ (${suppliers.without})` }]
                  : []),
                ...suppliers.list.map(([code, { name, count }]) => ({
                  value: code,
                  label: `${code} ${name ?? ''} (${count})`,
                })),
              ]}
              value={supplier}
              onChange={(next) => update({ dostawca: next === ALL_SUPPLIERS ? null : next })}
            />
          </FilterGroup>
        </ReportFilterGrid>

        <ReportSwitches>
          <FilterSwitch
            label="Tylko sprzedające się"
            description="Ze sprzedażą w ostatnich 28 dniach: tu najczęściej towar przyjechał pod innym kodem."
            checked={onlySelling}
            onCheckedChange={(checked) => update({ sprzedaje: checked ? 'tak' : null })}
          />
          <FilterSwitch
            label="Tylko z podobnym na plusie"
            description={`Podobny artykuł (ta sama podrodzina albo marka, podobna nazwa) na plusie bliskim brakującej ilości: przy −100 od +${100 - query.pairTolerance} do +${100 + query.pairTolerance}.`}
            checked={onlyPaired}
            onCheckedChange={(checked) => update({ podobne: checked ? 'tak' : null })}
          />
          <FilterSwitch
            label="Z produkcją, mięsem i garmażem"
            description="Rejony 24, 36, 46: stany schodzą tam na minus przez produkcję, nie przez złe kody."
            checked={query.withProduction}
            onCheckedChange={(checked) => update({ produkcja: checked ? 'tak' : null })}
          />
        </ReportSwitches>
      </ReportFilters>

      {!valid ? null : report.isError && !report.data ? (
        <ReportError onRetry={() => report.refetch()} />
      ) : !report.data ? (
        <LoadingPanel className="h-72 rounded-xl" />
      ) : (
        <div className={cn('transition-opacity duration-150', report.isPlaceholderData && 'opacity-60')}>
          <Results
            key={JSON.stringify(query)}
            storeId={storeId}
            items={items}
            inPeriod={inPeriod}
            sort={sort}
            onSort={onSort}
            salesFrom={report.data.salesFrom}
            salesTo={report.data.lastSaleDate}
            search={search}
          />
        </div>
      )}
    </>
  )
}

function Results({
  storeId,
  items: allItems,
  inPeriod,
  sort,
  onSort,
  salesFrom,
  salesTo,
  search,
}: {
  storeId: string
  items: NegativeStockItem[]
  inPeriod: boolean
  sort: SortState<SortKey>
  onSort: (column: SortKey) => void
  salesFrom: string
  salesTo: string | null
  search: ReactNode
}) {
  const exclusion = useArticleExclusion(storeId, 'NEGATIVE_STOCK')
  // Oznaczone przed chwilą znikają od razu, zanim raport policzy się od nowa.
  const items = exclusion.hidden.size > 0 ? allItems.filter((item) => !exclusion.hidden.has(item.itm8)) : allItems
  const [shown, setShown] = useState(PAGE)
  const [open, setOpen] = useState<ReadonlySet<string>>(new Set())
  const toggle = (itm8: string) =>
    setOpen((current) => {
      const next = new Set(current)
      if (!next.delete(itm8)) next.add(itm8)
      return next
    })
  const paired = items.filter((item) => item.counterparts.length > 0).length
  const selection = useTaskSelection()
  const source = useTaskSource('NEGATIVE_STOCK', 'Ujemne stany')
  const loadMore = useLoadMore<HTMLDivElement>(() => setShown((count) => count + PAGE), shown < items.length, shown)
  const sorting = { sort, onSort }
  const selling = items.filter((item) => item.soldQuantity > 0).length
  const salesPeriod = salesTo
    ? `${formatDocumentDate(salesFrom)} – ${formatDocumentDate(salesTo)}`
    : 'Brak wgranej sprzedaży'

  return (
    <>
      <ReportStats>
        <StatTile
          label="Artykułów"
          value={formatQuantity(items.length)}
          detail={`Sprzedających się: ${formatQuantity(selling)} · z podobnym na plusie: ${formatQuantity(paired)}`}
          tone="strong"
        />
        <StatTile
          label="Wartość stanu na minusie"
          value={money(items.reduce((sum, item) => sum + item.stockValue, 0))}
          detail="Stan × cena zakupu z kartoteki"
        />
        <StatTile
          label="Sprzedaż brutto (28 dni)"
          value={money(items.reduce((sum, item) => sum + item.soldGross, 0))}
          detail={salesPeriod}
        />
      </ReportStats>

      <ReportToolbar search={search}>
        <NegativeExcludedDialog storeId={storeId} />
        <ReportExportButtons
          storeId={storeId}
          disabled={items.length === 0}
          table={() => ({
            title: 'Ujemne stany',
            notes: [`Sprzedaż: ${salesPeriod}`, `Artykułów: ${formatQuantity(items.length)}`],
            columns: [
              { header: 'ITM8', value: (item) => itm8Label(item.itm8), width: 10 },
              { header: 'EAN', value: (item) => item.ean, width: 15 },
              { header: 'Nazwa', value: (item) => item.name, width: 36 },
              { header: 'Marka', value: (item) => item.brand, width: 14 },
              { header: 'Cadencier', value: (item) => (item.cadencier ? 'tak' : ''), width: 9 },
              {
                header: 'Ostatni dostawca',
                value: (item) => (item.supplierCode ? `${item.supplierCode} ${item.supplierName ?? ''}` : null),
                width: 22,
              },
              {
                header: 'Ostatnia dostawa',
                value: (item) => (item.lastDeliveryDate ? formatDocumentDate(item.lastDeliveryDate) : 'nigdy'),
                width: 11,
              },
              {
                header: inPeriod ? 'Dostaw w okresie' : 'Dni z dostawą',
                kind: 'number',
                value: (item) => (inPeriod ? item.periodDeliveries : item.deliveryDays),
              },
              { header: 'Stan', kind: 'number', value: (item) => item.stock },
              {
                header: 'Podobny na plusie',
                value: (item) =>
                  item.counterparts[0]
                    ? `+${formatQuantity(item.counterparts[0].stock)} ${item.counterparts[0].name ?? ''}`
                    : null,
                width: 30,
              },
              { header: 'Wartość stanu', kind: 'money', value: (item) => item.stockValue },
              { header: 'Sprzedaż 28 dni', kind: 'number', value: (item) => item.soldQuantity },
              { header: 'Brutto 28 dni', kind: 'money', value: (item) => item.soldGross },
              {
                header: 'Ostatnia sprzedaż',
                value: (item) => (item.lastSale ? formatDocumentDate(item.lastSale) : 'nigdy'),
                width: 11,
              },
            ],
            rows: items,
          })}
        />
        {items.length > 0 && (
          <AssignTaskButton
            size="lg"
            title={`Ujemne stany: sprawdź ${formatQuantity(items.length)} art.`}
            items={() => items.map(negativeTaskItem)}
            source={source}
          >
            Zleć wszystkie ({formatQuantity(items.length)})
          </AssignTaskButton>
        )}
      </ReportToolbar>

      {items.length === 0 ? (
        <ReportEmpty />
      ) : (
        <>
          <Card className="overflow-clip p-0">
            <div className="overflow-x-auto lg:overflow-x-visible">
              <table className="w-full caption-bottom text-sm">
                <TableHeader className="bg-card lg:sticky lg:top-(--chrome-top) lg:z-10">
                  <TableRow>
                    <TaskSelectHead selection={selection} keys={items.slice(0, shown).map((item) => item.itm8)} />
                    <SortableHead column="itm8" {...sorting}>
                      ITM8 / EAN
                    </SortableHead>
                    <SortableHead column="name" {...sorting} className="min-w-56">
                      Nazwa
                    </SortableHead>
                    <SortableHead column="delivery" {...sorting}>
                      Ostatnia dostawa
                    </SortableHead>
                    <SortableHead column="stock" align="right" {...sorting}>
                      Stan
                    </SortableHead>
                    <SortableHead column="pair" {...sorting} className="min-w-48">
                      Podobny na plusie
                    </SortableHead>
                    <SortableHead column="value" align="right" {...sorting}>
                      Wartość
                    </SortableHead>
                    <SortableHead column="sold" align="right" {...sorting}>
                      Sprzedaż 28 dni
                    </SortableHead>
                    <SortableHead column="lastSale" {...sorting}>
                      Ost. sprzedaż
                    </SortableHead>
                    {exclusion.canEdit && (
                      <th className="px-2 text-right text-xs font-medium whitespace-nowrap text-muted-foreground">
                        Oznacz
                      </th>
                    )}
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {items.slice(0, shown).map((item) => (
                    <Fragment key={item.itm8}>
                      <TableRow className={cn(open.has(item.itm8) && 'border-b-0 bg-muted/50')}>
                        <TaskSelectCell selection={selection} rowKey={item.itm8} label={item.name ?? item.itm8} />
                        <TableCell className="tabular-nums">
                          {itm8Label(item.itm8)}
                          <div className="text-xs text-muted-foreground">{item.ean ?? '–'}</div>
                        </TableCell>
                        <TableCell className="whitespace-normal">
                          <div className="flex items-center gap-1.5">
                            <span className="min-w-0">
                              {item.name}
                              {item.brand && <span className="ml-1.5 text-muted-foreground">{item.brand}</span>}
                            </span>
                            {item.cadencier && (
                              <span className="shrink-0 rounded-md bg-blue-200 px-1.5 text-xs font-medium text-blue-950 dark:bg-blue-500/30 dark:text-blue-100">
                                cadencier
                              </span>
                            )}
                            {!item.active && (
                              <span className="shrink-0 rounded-md bg-zinc-200 px-1.5 text-xs font-medium text-zinc-900 dark:bg-zinc-600/40 dark:text-zinc-100">
                                nieaktywny
                              </span>
                            )}
                            <ArticleStatsButton
                              article={{ itm8: item.itm8, name: item.name, ean: item.ean, brand: item.brand }}
                            />
                          </div>
                        </TableCell>
                        <TableCell className="max-w-52">
                          <div
                            className="tabular-nums"
                            title={item.daysSinceDelivery != null ? daysAgo(item.daysSinceDelivery) : undefined}
                          >
                            {item.lastDeliveryDate ? (
                              formatDocumentDate(item.lastDeliveryDate)
                            ) : (
                              <span className="rounded-md bg-amber-200 px-1.5 text-xs font-medium text-amber-950 dark:bg-amber-500/30 dark:text-amber-100">
                                nigdy
                              </span>
                            )}
                            <span className="ml-1.5 text-xs text-muted-foreground">
                              {inPeriod
                                ? `${formatQuantity(item.periodDeliveries)}× w okresie`
                                : `${formatQuantity(item.deliveryDays)} dni z dostawą`}
                            </span>
                          </div>
                          {item.supplierCode && (
                            <div
                              className="truncate text-xs text-muted-foreground"
                              title={`${item.supplierCode} ${item.supplierName ?? ''}`}
                            >
                              {item.supplierCode} {item.supplierName}
                            </div>
                          )}
                        </TableCell>
                        <TableCell className="text-right font-medium text-red-700 tabular-nums dark:text-red-400">
                          {formatQuantity(item.stock)}
                        </TableCell>
                        <TableCell>
                          <div className="flex items-center gap-1">
                            <PairButton item={item} open={open.has(item.itm8)} onToggle={() => toggle(item.itm8)} />
                            {item.counterparts[0] && (
                              <ArticleStatsButton
                                article={{
                                  itm8: item.counterparts[0].itm8,
                                  name: item.counterparts[0].name,
                                  ean: item.counterparts[0].ean,
                                  brand: item.counterparts[0].brand,
                                }}
                              />
                            )}
                          </div>
                        </TableCell>
                        <TableCell className="text-right tabular-nums">{money(item.stockValue)}</TableCell>
                        <TableCell className="text-right tabular-nums">
                          {item.soldQuantity > 0 ? formatQuantity(item.soldQuantity) : '–'}
                          {item.soldGross !== 0 && (
                            <div className="text-xs text-muted-foreground">{money(item.soldGross)}</div>
                          )}
                        </TableCell>
                        <TableCell className="text-muted-foreground tabular-nums">
                          {item.lastSale ? formatDocumentDate(item.lastSale) : 'nigdy'}
                        </TableCell>
                        {exclusion.canEdit && (
                          <TableCell className="px-2">
                            <ExclusionButtons article={item} reasons={['DONE', 'NOT_FIXED']} onMark={exclusion.mark} />
                          </TableCell>
                        )}
                      </TableRow>
                      {open.has(item.itm8) && (
                        <TableRow className="bg-muted/50 hover:bg-muted/50">
                          <TableCell
                            colSpan={8 + (selection.enabled ? 1 : 0) + (exclusion.canEdit ? 1 : 0)}
                            className="px-4 pt-0 pb-3 whitespace-normal"
                          >
                            <PairComparison storeId={storeId} item={item} />
                          </TableCell>
                        </TableRow>
                      )}
                    </Fragment>
                  ))}
                </TableBody>
              </table>
            </div>
            <div ref={loadMore} />
          </Card>
          <TaskSelectionBar
            selection={selection}
            rows={items}
            rowKey={(item) => item.itm8}
            toItem={negativeTaskItem}
            title="Ujemne stany: sprawdź zaznaczone artykuły"
            source={source}
          />
        </>
      )}
    </>
  )
}

/** Artykuły oznaczone jako zrobione albo „nie poprawiamy”: nie wracają do raportu, dopóki ktoś ich nie przywróci. */
function NegativeExcludedDialog({ storeId }: { storeId: string }) {
  return (
    <ReportExcludedDialog
      storeId={storeId}
      report="NEGATIVE_STOCK"
      title="Oznaczone"
      description="Zrobione i „nie poprawiamy” nie wracają do raportu, nawet gdy stan dalej jest na minusie. Lista jest wspólna dla całego sklepu."
    />
  )
}

/** Pozycja zadania z danymi z chwili zlecenia: stan, wartość i sprzedaż. */
function negativeTaskItem(item: NegativeStockItem): TaskItemDraft {
  return {
    itm8: item.itm8,
    ean: item.ean,
    name: [item.name, item.brand].filter(Boolean).join(' · ') || item.itm8,
    details: `stan ${taskNumber(item.stock, 3)} · wartość ${taskMoney(item.stockValue)} · sprzedaż 28 dni ${taskNumber(item.soldQuantity, 3)}`,
  }
}

const similarityLabel = (similarity: number) => `${Math.round(similarity * 100)}%`

/** Najlepiej pasujący artykuł na plusie; klik rozwija porównanie wszystkich podpowiedzi. */
function PairButton({ item, open, onToggle }: { item: NegativeStockItem; open: boolean; onToggle: () => void }) {
  const [best, ...rest] = item.counterparts
  if (!best) return <span className="text-muted-foreground">–</span>
  return (
    <button
      type="button"
      onClick={onToggle}
      aria-expanded={open}
      title="Porównaj z podobnymi artykułami na plusie"
      className="flex w-full max-w-72 items-center gap-1.5 rounded-md px-1.5 py-0.5 text-left hover:bg-accent"
    >
      <span className="shrink-0 rounded-md bg-emerald-200 px-1.5 text-xs font-semibold text-emerald-950 tabular-nums dark:bg-emerald-500/30 dark:text-emerald-100">
        +{formatQuantity(best.stock)}
      </span>
      <span className="min-w-0 truncate">{best.name}</span>
      {rest.length > 0 && <span className="shrink-0 text-xs text-muted-foreground">+{rest.length}</span>}
      <ChevronDownIcon
        aria-hidden
        className={cn('ml-auto size-4 shrink-0 text-muted-foreground transition-transform', open && 'rotate-180')}
      />
    </button>
  )
}

/** Artykuł z minusem nad podobnymi z plusem: suma stanów bliska zera to ten sam towar pod dwoma kodami. */
function PairComparison({ storeId, item }: { storeId: string; item: NegativeStockItem }) {
  return (
    <div className="rounded-lg border bg-card p-3">
      <p className="mb-2 text-xs text-muted-foreground">
        Jeśli to ten sam towar, dostawa weszła albo kasa sprzedaje pod drugim kodem. Suma stanów bliska zera to mocna
        wskazówka; sprzedaż tylko na minusie i brak sprzedaży na plusie też.
      </p>
      <div className="overflow-x-auto">
        <table className="w-full text-sm">
          <thead className="text-xs text-muted-foreground">
            <tr className="text-left">
              <th className="py-1 pr-3 font-medium">Artykuł</th>
              <th className="py-1 pr-3 font-medium">ITM8</th>
              <th className="py-1 pr-3 font-medium">EAN</th>
              <th className="py-1 pr-3 text-right font-medium">Stan</th>
              <th className="py-1 pr-3 text-right font-medium whitespace-nowrap">Suma stanów</th>
              <th className="py-1 pr-3 text-right font-medium whitespace-nowrap">Sprzedaż 28 dni</th>
              <th className="py-1 pr-3 text-right font-medium whitespace-nowrap">Wartość stanu</th>
              <th className="py-1" />
            </tr>
          </thead>
          <tbody>
            <tr className="border-t">
              <td className="py-1.5 pr-3">
                <span className="font-medium">{item.name}</span>
                {item.brand && <span className="ml-1.5 text-muted-foreground">{item.brand}</span>}
              </td>
              <td className="py-1.5 pr-3 tabular-nums">{itm8Label(item.itm8)}</td>
              <td className="py-1.5 pr-3 tabular-nums">{item.ean ?? '–'}</td>
              <td className="py-1.5 pr-3 text-right font-medium text-red-700 tabular-nums dark:text-red-400">
                {formatQuantity(item.stock)}
              </td>
              <td className="py-1.5 pr-3 text-right text-muted-foreground">–</td>
              <td className="py-1.5 pr-3 text-right tabular-nums">
                {item.soldQuantity > 0 ? formatQuantity(item.soldQuantity) : '–'}
              </td>
              <td className="py-1.5 pr-3 text-right tabular-nums">{money(item.stockValue)}</td>
              <td />
            </tr>
            {item.counterparts.map((counterpart) => (
              <CounterpartRow key={counterpart.itm8} storeId={storeId} item={item} counterpart={counterpart} />
            ))}
          </tbody>
        </table>
      </div>
    </div>
  )
}

function CounterpartRow({
  storeId,
  item,
  counterpart,
}: {
  storeId: string
  item: NegativeStockItem
  counterpart: NegativeStockCounterpart
}) {
  const sum = Math.round((item.stock + counterpart.stock) * 1000) / 1000
  return (
    <tr className="border-t">
      <td className="py-1.5 pr-3">
        <div className="flex flex-wrap items-center gap-1.5">
          <span>
            {counterpart.name}
            {counterpart.brand && <span className="ml-1.5 text-muted-foreground">{counterpart.brand}</span>}
          </span>
          <span
            className="rounded-md bg-zinc-200 px-1.5 text-xs font-medium text-zinc-900 tabular-nums dark:bg-zinc-600/40 dark:text-zinc-100"
            title="Podobieństwo nazw"
          >
            nazwa {similarityLabel(counterpart.similarity)}
          </span>
          {counterpart.sameBrand && (
            <span className="rounded-md bg-violet-200 px-1.5 text-xs font-medium text-violet-950 dark:bg-violet-500/30 dark:text-violet-100">
              ta sama marka
            </span>
          )}
          {counterpart.sameSubfamily && (
            <span className="rounded-md bg-teal-200 px-1.5 text-xs font-medium text-teal-950 dark:bg-teal-500/30 dark:text-teal-100">
              ta sama podrodzina
            </span>
          )}
          <ArticleStatsButton
            article={{
              itm8: counterpart.itm8,
              name: counterpart.name,
              ean: counterpart.ean,
              brand: counterpart.brand,
            }}
          />
        </div>
      </td>
      <td className="py-1.5 pr-3 tabular-nums">{itm8Label(counterpart.itm8)}</td>
      <td className="py-1.5 pr-3 tabular-nums">{counterpart.ean ?? '–'}</td>
      <td className="py-1.5 pr-3 text-right font-medium text-emerald-700 tabular-nums dark:text-emerald-400">
        +{formatQuantity(counterpart.stock)}
      </td>
      <td className="py-1.5 pr-3 text-right tabular-nums">
        {sum > 0 ? '+' : ''}
        {formatQuantity(sum)}
      </td>
      <td className="py-1.5 pr-3 text-right tabular-nums">
        {counterpart.soldQuantity !== 0 ? formatQuantity(counterpart.soldQuantity) : '–'}
      </td>
      <td className="py-1.5 pr-3 text-right tabular-nums">{money(counterpart.stockValue)}</td>
      <td className="py-1.5 text-right">
        <TransferButton storeId={storeId} item={item} counterpart={counterpart} />
      </td>
    </tr>
  )
}

const round3 = (value: number) => Math.round(value * 1000) / 1000

/**
 * Przeniesienie 1:1 do tabeli wprowadzania danych: artykuł z plusem oddaje tyle, ile brakuje na minusie (najwyżej swój
 * stan), a artykuł z minusem dostaje tyle samo. W tabeli zostaje makro „Przeniesienie”.
 */
function TransferButton({
  storeId,
  item,
  counterpart,
}: {
  storeId: string
  item: NegativeStockItem
  counterpart: NegativeStockCounterpart
}) {
  const quantity = round3(Math.min(counterpart.stock, -item.stock))
  if (!item.ean || !counterpart.ean || quantity <= 0) return null
  const minusEan = item.ean
  const plusEan = counterpart.ean
  const row = (ean: string, amount: number, byEan: Map<string, DataEntryCatalogProduct>) => ({
    ...withScannedProduct({ ...emptyRow(), ean }, byEan.get(ean.replace(/^0+/, '')) ?? null),
    quantity: amount,
  })
  return (
    <InsertIntoDataEntry
      storeId={storeId}
      eans={[plusEan, minusEan]}
      buildRows={(byEan) => [row(plusEan, -quantity, byEan), row(minusEan, quantity, byEan)]}
      label={`Przenieś ${formatQuantity(quantity)}`}
      title={`Do wprowadzania danych: ${counterpart.name ?? counterpart.itm8} −${formatQuantity(quantity)}, ${item.name ?? item.itm8} +${formatQuantity(quantity)}`}
      successTitle="Przeniesienie w tabeli"
      successDescription={() =>
        `Plus −${formatQuantity(quantity)}, minus +${formatQuantity(quantity)}. Sprawdź i użyj „Wytwórz” → „Przeniesienie”.`
      }
      askDescription="Zastąpić je tym przeniesieniem czy dopisać je na końcu?"
      size="xs"
    />
  )
}

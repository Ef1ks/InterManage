import { type FormEvent, type ReactElement, type ReactNode, useMemo, useState } from 'react'
import {
  CheckIcon,
  FolderInputIcon,
  PencilIcon,
  PlusIcon,
  SettingsIcon,
  ShoppingBasketIcon,
  Trash2Icon,
  XIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import {
  Form,
  FormActions,
  NomenclatureTreeField,
  SearchableSelectField,
  SegmentedField,
  TextField,
} from '@/components/form'
import { ReportFreshness } from '@/components/ReportFreshness'
import { SearchInput } from '@/components/SearchInput'
import { SortableHead } from '@/components/SortableHead'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { formatDocumentDate, formatMoney, formatQuantity } from '@/features/documents/format'
import {
  type MissingAssortmentChange,
  type MissingAssortmentQuery,
  type SalesChartTarget,
  useChangeMissingAssortment,
  useMissingAssortment,
  useSalesNomenclatures,
  useSalesReportsOverview,
} from '@/features/sales/api'
import { BulkBasketDialog } from '@/features/sales/BulkBasketDialog'
import { ChartButton, FilterGroup, StatTile } from '@/features/sales/report-parts'
import { ReportExportButtons } from '@/features/sales/report-export'
import {
  ReportEmpty,
  ReportError,
  ReportFilterGrid,
  ReportFilterRow,
  ReportFilters,
  ReportHeader,
  ReportStats,
  ReportToolbar,
} from '@/features/sales/report-layout'
import { lastCompleteDay, useReportParams } from '@/features/sales/report-period'
import { BasketRowButton, SelectCell, SelectHead, useRowSelection } from '@/features/sales/row-selection'
import { AddToBasketDialog, type BasketArticle, BasketButton, useBasket } from '@/features/sales/SalesBasket'
import { SalesChartDialog } from '@/features/sales/SalesChartDialog'
import { ApiError } from '@/lib/api'
import { compareSupplierCodes } from '@/lib/supplier-order'
import { nextSort, type SortAccessors, sortRows, type SortState } from '@/lib/table-sort'
import type { TaskItemDraft } from '@/features/tasks/api'
import { AssignTaskButton } from '@/features/tasks/AssignTaskButton'
import { taskMoney, taskNumber, useTaskSource } from '@/features/tasks/task-helpers'
import type { MissingAssortmentCategory, MissingAssortmentItem } from '@/lib/types'
import { useLoadMore } from '@/lib/use-load-more'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'
import { LoadingPanel } from '@/components/LoadingPanel'

const PAGE = 100
const DEFAULT_MONTHS = '3'
const DEFAULT_SILENT_DAYS = 7
const DEFAULT_MAX_STOCK = 5
/** Raport według stanu: wszystko, czego zostało najwyżej tyle, bez względu na sprzedaż. */
const STOCK_MODE = 'stan'
const ALL_SUPPLIERS = 'all'
/** Zakładka artykułów bez kategorii (domyślna) i wszystkich artykułów; pozostałe to id kategorii. */
const TO_CHECK = null
const ALL = 'wszystkie'
/** Zakładka liczona z rotacji: towar kupiony okazyjnie i od razu wyprzedany, którego brak nic nie mówi. */
const SHORT_DATE = 'krotki-termin'
const SHORT_DATE_LABEL = 'Krótki termin'
/** Zakładka artykułu: id kategorii, krótki termin albo „Do sprawdzenia”. */
const tabOf = (item: MissingAssortmentItem) => item.categoryId ?? (item.shortDate ? SHORT_DATE : TO_CHECK)
const inTab = (item: MissingAssortmentItem, tab: string | null) => tab === ALL || tabOf(item) === tab

const MONTHS = [
  { value: '1', label: 'Miesiąc' },
  { value: '3', label: '3 miesiące' },
  { value: '6', label: 'Pół roku' },
  { value: '12', label: 'Rok' },
]

type SortKey = 'itm8' | 'name' | 'supplier' | 'purchase' | 'stock' | 'lastSale' | 'weekly' | 'value'

const SORT_PARAMS: Record<SortKey, string> = {
  itm8: 'itm8',
  name: 'nazwa',
  supplier: 'dostawca',
  purchase: 'zakup',
  stock: 'stan',
  lastSale: 'sprzedaz',
  weekly: 'tydzien',
  value: 'wartosc',
}

const ACCESSORS: SortAccessors<MissingAssortmentItem, SortKey> = {
  itm8: (item) => item.itm8,
  name: (item) => item.name,
  supplier: (item) => item.supplierName,
  purchase: (item) => item.lastPurchaseDate,
  stock: (item) => item.stock,
  lastSale: (item) => item.lastSale,
  weekly: (item) => item.weeklyInStock,
  value: (item) => item.weeklyValue,
}

const CADENCIER_ONLY = 'tak'
/** Artykuł z cadencier zamawia się przez bazę, więc zwykle chcemy go ukryć ({@code ?cadencier=nie}). */
const CADENCIER_OPTIONS = [
  { value: ALL, label: 'Wszystkie' },
  { value: 'nie', label: 'Bez cadencier' },
  { value: CADENCIER_ONLY, label: 'Tylko cadencier' },
]

const inCadencierFilter = (item: MissingAssortmentItem, filter: string) =>
  filter === ALL || item.cadencier === (filter === CADENCIER_ONLY)

const DEFAULT_SORT: SortState<SortKey> = { key: 'value', direction: 'desc' }

const money = (value: number) => `${formatMoney(value)} zł`
const itm8Label = (itm8: string) => itm8.replace(/^0+/, '')
const daysLabel = (days: number) => (days === 1 ? '1 dzień' : `${formatQuantity(days)} dni`)
/** Na ile starczy stan ({@code weeks}: stan / sprzedaż tygodniowa). */
const coverLabel = (weeks: number) => (weeks * 7 < 1 ? 'niecały dzień' : daysLabel(Math.floor(weeks * 7)))
/**
 * Średnia z mniej niż tygodnia na stanie (cała dostawa zeszła w 1-3 dni, zwykle akcja) mówi niewiele: 50 szt. w dniu
 * dostawy to 350 na tydzień. Liczbę zostawiamy, ale przygaszoną i z liczbą dni.
 */
const SHORT_STOCK_DAYS = 7
const shortStock = (item: MissingAssortmentItem) => item.daysInStock != null && item.daysInStock < SHORT_STOCK_DAYS
const errorText = (error: unknown) => (error instanceof ApiError ? error.message : 'Nie udało się zmienić kategorii')

function matches(item: MissingAssortmentItem, words: string[]) {
  const text = [item.name, item.brand, item.ean, item.itm8, item.supplierName, item.supplierCode]
    .join(' ')
    .toLowerCase()
  return words.every((word) => text.includes(word))
}

function categoryLabel(category: MissingAssortmentCategory) {
  return category.own ? category.name : `${category.name} (sklep ${category.storeNumber})`
}

export function MissingAssortmentReport({ storeId }: { storeId: string }) {
  const overview = useSalesReportsOverview(storeId)
  const nomenclatures = useSalesNomenclatures(storeId)
  const canEdit = useCan('REPORT_MISSING_ASSORTMENT', 'EDIT')
  const { params, update } = useReportParams()

  const silentField = useSearchParamText('cisza')
  const stockField = useSearchParamText('stan')
  const searchField = useSearchParamText('szukaj')
  const byStock = params.get('tryb') === STOCK_MODE
  const silentDays = silentField.debounced === '' ? DEFAULT_SILENT_DAYS : Number(silentField.debounced)
  const silentError =
    Number.isInteger(silentDays) && silentDays >= 0 && silentDays <= 365 ? undefined : 'Podaj liczbę dni.'
  const maxStock = stockField.debounced === '' ? DEFAULT_MAX_STOCK : Number(stockField.debounced.replace(',', '.'))
  const stockError = Number.isFinite(maxStock) && maxStock >= 0 && maxStock <= 1000 ? undefined : 'Od 0 do 1000.'
  const filterError = byStock ? stockError : silentError
  const months = MONTHS.find((option) => option.value === params.get('okres'))?.value ?? DEFAULT_MONTHS

  const query: MissingAssortmentQuery = {
    months: Number(months),
    silentDays: byStock || silentError ? DEFAULT_SILENT_DAYS : silentDays,
    maxStock: byStock ? maxStock : null,
    nomenclatures: [...new Set(params.getAll('nom'))].sort(),
  }
  const report = useMissingAssortment(storeId, query, !filterError)
  const lastSaleDate = lastCompleteDay(overview.data?.lastSaleDate)
  const categories = useMemo(() => report.data?.categories ?? [], [report.data])

  const tabParam = params.get('kategoria')
  const fixedTab = tabParam === ALL || tabParam === SHORT_DATE
  const tab = fixedTab || categories.some((category) => category.id === tabParam) ? tabParam : TO_CHECK
  const supplier = params.get('dostawca') ?? ALL_SUPPLIERS
  const cadencier = CADENCIER_OPTIONS.find((option) => option.value === params.get('cadencier'))?.value ?? ALL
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

  // Dostawca, cadencier i wyszukiwarka zawężają wszystkie zakładki, więc liczniki przy zakładkach też.
  const filtered = useMemo(() => {
    const words = searchField.debounced.toLowerCase().split(/\s+/).filter(Boolean)
    return (report.data?.items ?? []).filter(
      (item) =>
        (supplier === ALL_SUPPLIERS || item.supplierCode === supplier) &&
        inCadencierFilter(item, cadencier) &&
        matches(item, words),
    )
  }, [report.data, searchField.debounced, supplier, cadencier])
  const items = useMemo(
    () =>
      sortRows(
        filtered.filter((item) => inTab(item, tab)),
        ACCESSORS,
        sort,
      ),
    [filtered, tab, sort],
  )
  const suppliers = useMemo(() => {
    const found = new Map<string, { name: string | null; count: number }>()
    for (const item of report.data?.items ?? []) {
      if (inTab(item, tab) && inCadencierFilter(item, cadencier) && item.supplierCode) {
        const known = found.get(item.supplierCode)
        found.set(item.supplierCode, { name: item.supplierName, count: (known?.count ?? 0) + 1 })
      }
    }
    return [...found.entries()].sort(([a], [b]) => compareSupplierCodes(a, b))
  }, [report.data, tab, cadencier])

  const tabs: { key: string | null; label: string; hint?: string }[] = [
    { key: TO_CHECK, label: 'Do sprawdzenia' },
    { key: SHORT_DATE, label: SHORT_DATE_LABEL },
    ...categories.map((category) => ({
      key: category.id,
      label: category.name,
      hint: category.own ? undefined : `sklep ${category.storeNumber}`,
    })),
    { key: ALL, label: 'Wszystkie' },
  ]
  const count = (key: string | null) => filtered.filter((item) => inTab(item, key)).length

  const [managing, setManaging] = useState(false)
  const baseCodes = report.data?.baseSupplierCodes.join(' i ') ?? '538 i 88110'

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
        title="Brakujący asortyment"
        freshness={report.data && <ReportFreshness generatedAt={report.data.stockReportGeneratedAt} />}
      >
        Artykuły kupione w wybranym okresie od dostawców spoza bazy ({baseCodes} pomijamy),{' '}
        {byStock
          ? 'których zostało najwyżej tyle, ile podano, także te, które się sprzedają.'
          : 'których nie ma na stanie i które się nie sprzedają.'}{' '}
        Sprzedaż na tydzień liczy się tylko z dni, w których towar był: od dostawy do ostatniej sprzedaży przed kolejną.
        Bez produkcji, mięsa i garmażu.
      </ReportHeader>

      <ReportFilters>
        <ReportFilterRow>
          <FilterGroup legend="Zakupy z ostatnich">
            <SegmentedField
              label="Zakupy z ostatnich"
              size="field"
              options={MONTHS}
              value={months}
              onChange={(next) => update({ okres: next === DEFAULT_MONTHS ? null : next })}
            />
          </FilterGroup>
          <FilterGroup legend="Co pokazać">
            <SegmentedField
              label="Co pokazać"
              size="field"
              options={[
                { value: 'missing', label: 'Brak na stanie' },
                { value: STOCK_MODE, label: 'Niski stan' },
              ]}
              value={byStock ? STOCK_MODE : 'missing'}
              onChange={(next) => update({ tryb: next === STOCK_MODE ? STOCK_MODE : null })}
            />
          </FilterGroup>
          {byStock ? (
            <FilterGroup key="stock" legend="Stan najwyżej">
              <TextField
                label={`Sztuk (domyślnie ${DEFAULT_MAX_STOCK})`}
                inputMode="decimal"
                value={stockField.text}
                onChange={(event) => stockField.setText(event.target.value)}
                error={stockError}
                className="w-full sm:w-44"
              />
            </FilterGroup>
          ) : (
            <FilterGroup key="silent" legend="Bez sprzedaży od">
              <TextField
                label={`Dni (domyślnie ${DEFAULT_SILENT_DAYS})`}
                inputMode="numeric"
                value={silentField.text}
                onChange={(event) => silentField.setText(event.target.value)}
                error={silentError}
                className="w-full sm:w-44"
              />
            </FilterGroup>
          )}
          <FilterGroup legend="Cadencier">
            <SegmentedField
              label="Cadencier"
              size="field"
              options={CADENCIER_OPTIONS}
              value={cadencier}
              onChange={(next) => update({ cadencier: next === ALL ? null : next })}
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
              label="Ostatni zakup od"
              options={[
                { value: ALL_SUPPLIERS, label: 'Wszyscy dostawcy' },
                ...suppliers.map(([code, { name, count: itemCount }]) => ({
                  value: code,
                  label: `${code} ${name ?? ''} (${itemCount})`,
                })),
              ]}
              value={supplier}
              onChange={(next) => update({ dostawca: next === ALL_SUPPLIERS ? null : next })}
            />
          </FilterGroup>
        </ReportFilterGrid>
      </ReportFilters>

      <div className="mb-4 flex flex-wrap items-center gap-1.5">
        <div role="tablist" aria-label="Kategoria" className="flex flex-wrap gap-1.5">
          {tabs.map((option) => {
            const selected = option.key === tab
            return (
              <button
                key={option.key ?? 'do-sprawdzenia'}
                type="button"
                role="tab"
                aria-selected={selected}
                onClick={() => update({ kategoria: option.key })}
                className={cn(
                  'rounded-lg border px-3 py-1.5 text-sm font-medium transition-colors duration-150 outline-none focus-visible:ring-3 focus-visible:ring-ring/50',
                  selected ? 'border-foreground bg-foreground text-background' : 'bg-card hover:border-foreground/20',
                )}
              >
                {option.label}
                {option.hint && (
                  <span className={cn('ml-1 text-xs', selected ? 'text-background/70' : 'text-muted-foreground')}>
                    {option.hint}
                  </span>
                )}
                <span className={cn('ml-1.5 tabular-nums', selected ? 'text-background/70' : 'text-muted-foreground')}>
                  {count(option.key)}
                </span>
              </button>
            )
          })}
        </div>
        {canEdit && (
          <Button variant="ghost" size="sm" onClick={() => setManaging(true)}>
            <SettingsIcon />
            Kategorie
          </Button>
        )}
      </div>

      {tab === SHORT_DATE && (
        <p className="mb-4 max-w-prose text-sm text-muted-foreground">
          Towar, który po dostawie nagle sprzedawał się co najmniej 4 razy szybciej niż jego rodzina i 3 razy szybciej
          niż sam wcześniej. Gdy rośnie sprzedaż całej rodziny, np. przed świętami, progi rosną razem z nią. Wraca do
          sprawdzenia, gdy po kolejnej dostawie rotacja spadnie o ponad połowę, albo gdy go przeniesiesz.
        </p>
      )}

      {filterError ? null : report.isError && !report.data ? (
        <ReportError onRetry={() => report.refetch()} />
      ) : !report.data ? (
        <LoadingPanel className="h-72 rounded-xl" />
      ) : (
        <div className={cn('transition-opacity duration-150', report.isPlaceholderData && 'opacity-60')}>
          <Results
            key={`${tab}:${JSON.stringify(query)}:${supplier}`}
            storeId={storeId}
            items={items}
            categories={categories}
            canEdit={canEdit}
            sort={sort}
            onSort={onSort}
            lastSaleDate={lastSaleDate}
            dataUntil={report.data.lastSaleDate}
            since={report.data.since}
            byStock={byStock}
            search={search}
          />
        </div>
      )}

      <CategoriesDialog storeId={storeId} categories={categories} open={managing} onOpenChange={setManaging} />
    </>
  )
}

function Results({
  storeId,
  items,
  categories,
  canEdit,
  sort,
  onSort,
  lastSaleDate,
  dataUntil,
  since,
  byStock,
  search,
}: {
  storeId: string
  items: MissingAssortmentItem[]
  categories: MissingAssortmentCategory[]
  canEdit: boolean
  sort: SortState<SortKey>
  onSort: (column: SortKey) => void
  lastSaleDate: string
  dataUntil: string | null
  since: string
  byStock: boolean
  search: ReactNode
}) {
  const [chart, setChart] = useState<SalesChartTarget | null>(null)
  const [shown, setShown] = useState(PAGE)
  const selection = useRowSelection(items)
  const { selected, chosen } = selection
  const [basketArticle, setBasketArticle] = useState<BasketArticle | null>(null)
  const [bulk, setBulk] = useState(false)
  const basket = useBasket(storeId)
  const basketItm8s = useMemo(() => new Set(basket.map((line) => line.itm8)), [basket])
  const bulkItems = chosen.map((item) => ({ itm8: item.itm8, weekly: item.weeklyInStock }))
  const loadMore = useLoadMore<HTMLDivElement>(() => setShown((count) => count + PAGE), shown < items.length, shown)
  const sorting = { sort, onSort }
  const supplierCount = new Set(items.map((item) => item.supplierCode)).size
  const taskSource = useTaskSource('MISSING_ASSORTMENT', 'Brakujący asortyment')

  return (
    <>
      <ReportStats>
        <StatTile
          label="Artykułów"
          value={formatQuantity(items.length)}
          detail={`Zakupy od ${formatDocumentDate(since)}`}
          tone="strong"
        />
        <StatTile
          label="Dostawców"
          value={formatQuantity(supplierCount)}
          detail={dataUntil ? `Sprzedaż do ${formatDocumentDate(dataUntil)}` : 'Brak wgranej sprzedaży'}
        />
        <StatTile
          label="Sprzedaż na tydzień, gdy były"
          value={money(items.reduce((sum, item) => sum + (item.weeklyValue ?? 0), 0))}
          detail={
            byStock
              ? 'W cenach z kartoteki, z dni na stanie'
              : 'W cenach z kartoteki: tyle mniej więcej ucieka co tydzień'
          }
        />
      </ReportStats>

      <ReportToolbar search={search}>
        <ReportExportButtons
          storeId={storeId}
          disabled={items.length === 0}
          table={() => ({
            title: 'Brakujący asortyment',
            notes: [
              `Zakupy od ${formatDocumentDate(since)}`,
              byStock ? 'Niski stan' : 'Brak na stanie',
              dataUntil ? `Sprzedaż do ${formatDocumentDate(dataUntil)}` : null,
            ],
            columns: [
              { header: 'ITM8', value: (item) => itm8Label(item.itm8), width: 10 },
              { header: 'EAN', value: (item) => item.ean, width: 15 },
              { header: 'Nazwa', value: (item) => item.name, width: 36 },
              { header: 'Marka', value: (item) => item.brand, width: 14 },
              { header: 'Cadencier', value: (item) => (item.cadencier ? 'tak' : ''), width: 9 },
              {
                header: 'Ostatni zakup od',
                value: (item) => (item.supplierCode ? `${item.supplierCode} ${item.supplierName ?? ''}` : null),
                width: 22,
              },
              { header: 'Ostatni zakup', value: (item) => formatDocumentDate(item.lastPurchaseDate), width: 11 },
              { header: 'Ilość ostatniego zakupu', kind: 'number', value: (item) => item.lastPurchaseQuantity },
              { header: 'Cena zakupu', kind: 'money', value: (item) => item.lastPurchasePrice },
              { header: 'Zakupów', kind: 'number', value: (item) => item.purchases },
              { header: 'Stan', kind: 'number', value: (item) => item.stock },
              { header: 'Cena sprzedaży', kind: 'money', value: (item) => item.salePrice },
              { header: 'Sprzedaż / tydz.', kind: 'number', value: (item) => item.weeklyInStock },
              { header: 'Wartość / tydz.', kind: 'money', value: (item) => item.weeklyValue },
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
            title={`Brakujący asortyment: sprawdź ${formatQuantity(items.length)} art.`}
            items={() => items.map(missingTaskItem)}
            source={taskSource}
          >
            Zleć wszystkie ({formatQuantity(items.length)})
          </AssignTaskButton>
        )}
      </ReportToolbar>

      {items.length === 0 ? (
        <ReportEmpty />
      ) : (
        <Card className="overflow-clip p-0">
          <div className="overflow-x-auto min-[110rem]:overflow-x-visible">
            <table className="w-full caption-bottom text-sm">
              <TableHeader className="bg-card min-[110rem]:sticky min-[110rem]:top-(--chrome-top) min-[110rem]:z-10">
                <TableRow>
                  <SelectHead selection={selection} />
                  <SortableHead column="itm8" {...sorting}>
                    ITM8
                  </SortableHead>
                  <SortableHead column="name" {...sorting} className="min-w-56">
                    Nazwa
                  </SortableHead>
                  <SortableHead column="supplier" {...sorting}>
                    Dostawca
                  </SortableHead>
                  <SortableHead column="purchase" {...sorting} className="whitespace-nowrap">
                    Ostatni zakup
                  </SortableHead>
                  <SortableHead column="stock" align="right" {...sorting}>
                    Stan
                  </SortableHead>
                  <SortableHead column="lastSale" {...sorting} className="whitespace-nowrap">
                    Ostatnia sprzedaż
                  </SortableHead>
                  <SortableHead column="weekly" align="right" {...sorting} className="whitespace-nowrap">
                    Szt. / tydz. na stanie
                  </SortableHead>
                  <SortableHead column="value" align="right" {...sorting} className="whitespace-nowrap">
                    Sprzedaż / tydz.
                  </SortableHead>
                  <TableHead>Kategoria</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {items.slice(0, shown).map((item) => {
                  const category = categories.find((option) => option.id === item.categoryId)
                  return (
                    <TableRow key={item.itm8} data-state={selected.has(item.itm8) ? 'selected' : undefined}>
                      <SelectCell
                        label={item.name ?? item.itm8}
                        checked={selected.has(item.itm8)}
                        onToggle={() => selection.toggle(item.itm8)}
                      />
                      <TableCell className="tabular-nums">
                        {itm8Label(item.itm8)}
                        {item.ean && <div className="text-xs text-muted-foreground">{item.ean}</div>}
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
                          <BasketRowButton
                            inBasket={basketItm8s.has(item.itm8)}
                            onClick={() =>
                              setBasketArticle({ itm8: item.itm8, name: item.name, ean: item.ean, brand: item.brand })
                            }
                          />
                          <ChartButton
                            onClick={() =>
                              setChart({
                                kind: 'article',
                                itm8: item.itm8,
                                name: item.name,
                                ean: item.ean,
                                brand: item.brand,
                              })
                            }
                          />
                        </div>
                      </TableCell>
                      <TableCell className="max-w-40 truncate" title={item.supplierName ?? undefined}>
                        <span className="text-muted-foreground tabular-nums">{item.supplierCode}</span>{' '}
                        {item.supplierName ?? '–'}
                      </TableCell>
                      <TableCell className="tabular-nums" title={`Przyjęć w okresie: ${item.purchases}`}>
                        {formatDocumentDate(item.lastPurchaseDate)}
                        {item.lastPurchaseQuantity != null && (
                          <div className="text-xs text-muted-foreground">
                            {formatQuantity(item.lastPurchaseQuantity)} szt.
                            {item.lastPurchasePrice != null && ` × ${money(item.lastPurchasePrice)}`}
                          </div>
                        )}
                      </TableCell>
                      <TableCell className="text-right tabular-nums">
                        {formatQuantity(item.stock)}
                        {item.stock > 0 && item.weeklyInStock != null && item.weeklyInStock > 0 && (
                          <div className="text-xs text-muted-foreground">
                            na {coverLabel(item.stock / item.weeklyInStock)}
                          </div>
                        )}
                      </TableCell>
                      <TableCell className="tabular-nums">
                        {item.lastSale ? (
                          <>
                            {formatDocumentDate(item.lastSale)}
                            {item.silentDays != null && (
                              <div className="text-xs text-muted-foreground">{daysLabel(item.silentDays)} temu</div>
                            )}
                          </>
                        ) : (
                          <span className="text-muted-foreground">nigdy</span>
                        )}
                      </TableCell>
                      <TableCell
                        className="text-right tabular-nums"
                        title={
                          item.daysInStock != null && item.soldInStock != null
                            ? `${formatQuantity(item.soldInStock)} szt. w ${daysLabel(item.daysInStock)} na stanie`
                            : 'Po żadnej dostawie nic się nie sprzedało'
                        }
                      >
                        {item.weeklyInStock == null ? (
                          '–'
                        ) : (
                          <>
                            <span className={cn(shortStock(item) && 'text-muted-foreground')}>
                              {formatQuantity(item.weeklyInStock)}
                            </span>
                            <div
                              className={cn(
                                'text-xs',
                                shortStock(item)
                                  ? 'font-medium text-amber-700 dark:text-amber-400'
                                  : 'text-muted-foreground',
                              )}
                            >
                              {shortStock(item) ? 'tylko ' : 'z '}
                              {daysLabel(item.daysInStock ?? 0)} na stanie
                            </div>
                            {item.shortDate && item.familyWeekly != null && (
                              <div className="text-xs text-muted-foreground">
                                rodzina {formatQuantity(item.familyWeekly)}
                              </div>
                            )}
                          </>
                        )}
                      </TableCell>
                      <TableCell
                        className={cn(
                          'text-right font-medium tabular-nums',
                          shortStock(item) && 'text-muted-foreground',
                        )}
                      >
                        {item.weeklyValue == null ? '–' : money(item.weeklyValue)}
                      </TableCell>
                      <TableCell>
                        {canEdit ? (
                          <MoveMenu
                            storeId={storeId}
                            categories={categories}
                            items={[item]}
                            trigger={
                              <Button variant="ghost" size="sm" className="max-w-36 justify-start">
                                <FolderInputIcon />
                                <span className="truncate">
                                  {category ? categoryLabel(category) : item.shortDate ? SHORT_DATE_LABEL : 'Przenieś'}
                                </span>
                              </Button>
                            }
                          />
                        ) : (
                          <span className="text-muted-foreground">
                            {category ? categoryLabel(category) : item.shortDate ? SHORT_DATE_LABEL : '–'}
                          </span>
                        )}
                      </TableCell>
                    </TableRow>
                  )
                })}
              </TableBody>
            </table>
          </div>
          <div ref={loadMore} />
          {chosen.length > 0 && (
            <div
              className={cn(
                'sticky bottom-0 z-10 flex flex-wrap items-center gap-2 border-t bg-card px-4 py-2.5',
                // Miejsce na pływający przycisk koszyka.
                basket.length > 0 && 'max-sm:pb-20 sm:pr-72',
              )}
            >
              <span className="text-sm font-medium tabular-nums">Zaznaczone: {formatQuantity(chosen.length)}</span>
              <Button size="sm" onClick={() => setBulk(true)}>
                <ShoppingBasketIcon />
                Dodaj do koszyka
              </Button>
              {canEdit && (
                <MoveMenu
                  storeId={storeId}
                  categories={categories}
                  items={chosen}
                  onDone={selection.clear}
                  trigger={
                    <Button size="sm" variant="outline">
                      <FolderInputIcon />
                      Przenieś do kategorii
                    </Button>
                  }
                />
              )}
              <AssignTaskButton
                title="Brakujący asortyment: sprawdź zaznaczone artykuły"
                items={() => chosen.map(missingTaskItem)}
                source={taskSource}
              />
              <Button variant="ghost" size="sm" onClick={selection.clear}>
                <XIcon />
                Odznacz wszystko
              </Button>
            </div>
          )}
        </Card>
      )}

      <AddToBasketDialog storeId={storeId} article={basketArticle} onClose={() => setBasketArticle(null)} />
      <BulkBasketDialog
        storeId={storeId}
        items={bulkItems}
        open={bulk}
        onClose={() => setBulk(false)}
        onAdded={selection.clear}
      />
      <BasketButton storeId={storeId} />

      <SalesChartDialog
        storeId={storeId}
        kind="sales"
        target={chart}
        filter={[]}
        basis="gross"
        lastSaleDate={lastSaleDate}
        onClose={() => setChart(null)}
      />
    </>
  )
}

/** Przeniesienie artykułów do kategorii, krótkiego terminu albo „Do sprawdzenia”, z „Cofnij” w komunikacie. */
function MoveMenu({
  storeId,
  categories,
  items,
  trigger,
  onDone,
}: {
  storeId: string
  categories: MissingAssortmentCategory[]
  items: MissingAssortmentItem[]
  trigger: ReactElement
  onDone?: () => void
}) {
  const change = useChangeMissingAssortment(storeId)
  const [creating, setCreating] = useState(false)
  const move = (target: MissingAssortmentCategory | null, shortDate = false) => {
    const categoryId = target?.id ?? null
    const affected = items.filter((item) => item.categoryId !== categoryId || item.shortDate !== shortDate)
    if (affected.length === 0) return
    const undo: MissingAssortmentChange = {
      action: 'assign',
      items: affected.map((item) => ({ itm8: item.itm8, categoryId: item.categoryId, shortDate: item.shortDate })),
    }
    change.mutate(
      { action: 'assign', items: affected.map((item) => ({ itm8: item.itm8, categoryId, shortDate })) },
      {
        onError: (error) => toast.error(errorText(error)),
        onSuccess: () => {
          onDone?.()
          const what = affected.length === 1 ? 'Artykuł' : `${affected.length} art.`
          const name = shortDate ? SHORT_DATE_LABEL : target?.name
          toast.success(name ? `${what} w kategorii: ${name}` : `${what} wraca do sprawdzenia`, {
            action: {
              label: 'Cofnij',
              onClick: () => change.mutate(undo, { onError: (e) => toast.error(errorText(e)) }),
            },
          })
        },
      },
    )
  }
  const own = categories.filter((category) => category.own)
  const shared = categories.filter((category) => !category.own)
  return (
    <>
      <DropdownMenu>
        <DropdownMenuTrigger render={trigger} />
        <DropdownMenuContent align="end" className="min-w-60">
          <DropdownMenuGroup>
            <DropdownMenuItem onClick={() => move(null)}>Do sprawdzenia (bez kategorii)</DropdownMenuItem>
            <DropdownMenuItem onClick={() => move(null, true)}>{SHORT_DATE_LABEL}</DropdownMenuItem>
          </DropdownMenuGroup>
          {own.length > 0 && (
            <>
              <DropdownMenuSeparator />
              <DropdownMenuGroup>
                <DropdownMenuLabel>Kategorie sklepu</DropdownMenuLabel>
                {own.map((category) => (
                  <DropdownMenuItem key={category.id} onClick={() => move(category)}>
                    {category.name}
                  </DropdownMenuItem>
                ))}
              </DropdownMenuGroup>
            </>
          )}
          {shared.length > 0 && (
            <>
              <DropdownMenuSeparator />
              <DropdownMenuGroup>
                <DropdownMenuLabel>Sklepów zaprzyjaźnionych</DropdownMenuLabel>
                {shared.map((category) => (
                  <DropdownMenuItem key={category.id} onClick={() => move(category)}>
                    {category.name}
                    <span className="ml-auto text-xs text-muted-foreground">sklep {category.storeNumber}</span>
                  </DropdownMenuItem>
                ))}
              </DropdownMenuGroup>
            </>
          )}
          <DropdownMenuSeparator />
          <DropdownMenuGroup>
            <DropdownMenuItem onClick={() => setCreating(true)}>
              <PlusIcon />
              Nowa kategoria…
            </DropdownMenuItem>
          </DropdownMenuGroup>
        </DropdownMenuContent>
      </DropdownMenu>
      <Dialog open={creating} onOpenChange={setCreating}>
        <DialogContent className="sm:max-w-md">
          <NewCategoryForm
            storeId={storeId}
            onCreated={(category) => {
              setCreating(false)
              if (category) move(category)
            }}
            onCancel={() => setCreating(false)}
            description={`Od razu trafi do niej ${items.length === 1 ? 'wybrany artykuł' : `${items.length} wybranych artykułów`}.`}
          />
        </DialogContent>
      </Dialog>
    </>
  )
}

function NewCategoryForm({
  storeId,
  onCreated,
  onCancel,
  description,
}: {
  storeId: string
  onCreated: (category: MissingAssortmentCategory | null) => void
  onCancel: () => void
  description: string
}) {
  const change = useChangeMissingAssortment(storeId)
  const [name, setName] = useState('')
  const [error, setError] = useState<string | null>(null)
  const submit = async (event: FormEvent) => {
    event.preventDefault()
    const clean = name.trim().replace(/\s+/g, ' ')
    if (clean === '') {
      setError('Podaj nazwę kategorii')
      return
    }
    try {
      const result = await change.mutateAsync({ action: 'create', name: clean })
      toast.success(`Dodano kategorię: ${clean}`)
      onCreated(result.find((category) => category.own && category.name.toLowerCase() === clean.toLowerCase()) ?? null)
    } catch (caught) {
      setError(errorText(caught))
    }
  }
  return (
    <>
      <DialogHeader>
        <DialogTitle className="text-lg">Nowa kategoria</DialogTitle>
        <DialogDescription>{description}</DialogDescription>
      </DialogHeader>
      <Form onSubmit={submit} error={error}>
        <TextField
          label="Nazwa, np. Wycofane z produkcji"
          value={name}
          onChange={(event) => setName(event.target.value)}
          autoFocus
          maxLength={60}
        />
        <FormActions>
          <Button type="button" variant="outline" onClick={onCancel}>
            Anuluj
          </Button>
          <Button type="submit" loading={change.isPending}>
            Dodaj kategorię
          </Button>
        </FormActions>
      </Form>
    </>
  )
}

/** Kategorie sklepu (zmiana nazwy, usunięcie z „Przywróć”) i kategorie sklepów zaprzyjaźnionych do odczytu. */
function CategoriesDialog({
  storeId,
  categories,
  open,
  onOpenChange,
}: {
  storeId: string
  categories: MissingAssortmentCategory[]
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  const change = useChangeMissingAssortment(storeId)
  const [adding, setAdding] = useState(false)
  const [editing, setEditing] = useState<{ id: string; name: string } | null>(null)
  const own = categories.filter((category) => category.own)
  const shared = categories.filter((category) => !category.own)

  const remove = (category: MissingAssortmentCategory) =>
    change.mutate(
      { action: 'delete', id: category.id },
      {
        onError: (error) => toast.error(errorText(error)),
        onSuccess: () =>
          toast.success(`Usunięto kategorię: ${category.name}`, {
            description: category.articleCount > 0 ? 'Jej artykuły wracają do sprawdzenia.' : undefined,
            action: {
              label: 'Przywróć',
              onClick: () =>
                change.mutate({ action: 'restore', id: category.id }, { onError: (e) => toast.error(errorText(e)) }),
            },
          }),
      },
    )
  const rename = (event: FormEvent) => {
    event.preventDefault()
    if (!editing || editing.name.trim() === '') return
    change.mutate(
      { action: 'rename', id: editing.id, name: editing.name.trim() },
      { onError: (error) => toast.error(errorText(error)), onSuccess: () => setEditing(null) },
    )
  }

  return (
    <Dialog
      open={open}
      onOpenChange={(next) => {
        onOpenChange(next)
        if (!next) {
          setAdding(false)
          setEditing(null)
        }
      }}
    >
      <DialogContent className="sm:max-w-lg">
        {adding ? (
          <NewCategoryForm
            storeId={storeId}
            onCreated={() => setAdding(false)}
            onCancel={() => setAdding(false)}
            description="Kategoria widoczna też w sklepach zaprzyjaźnionych; artykuły każdy sklep przypisuje u siebie."
          />
        ) : (
          <>
            <DialogHeader>
              <DialogTitle className="text-lg">Kategorie brakującego asortymentu</DialogTitle>
              <DialogDescription>
                Np. „wycofane z produkcji” albo „aktualnie brak u dostawcy”. Artykuł z kategorią znika z „Do
                sprawdzenia”. „Krótki termin” wypełnia się sam. Sklepy zaprzyjaźnione widzą kategorie tego sklepu, a
                artykuły przypisują u siebie.
              </DialogDescription>
            </DialogHeader>
            <div className="grid gap-4">
              <ul className="grid gap-1">
                {own.length === 0 && <li className="text-sm text-muted-foreground">Sklep nie ma jeszcze kategorii.</li>}
                {own.map((category) =>
                  editing?.id === category.id ? (
                    <li key={category.id}>
                      <form onSubmit={rename} className="flex items-center gap-2">
                        <input
                          aria-label="Nazwa kategorii"
                          value={editing.name}
                          maxLength={60}
                          autoFocus
                          onChange={(event) => setEditing({ id: category.id, name: event.target.value })}
                          className="h-9 min-w-0 flex-1 rounded-lg border border-input bg-background px-3 text-sm outline-none focus:border-ring focus:ring-3 focus:ring-ring/30 dark:bg-input/30"
                        />
                        <Button type="submit" size="icon" aria-label="Zapisz nazwę" loading={change.isPending}>
                          <CheckIcon />
                        </Button>
                        <Button
                          type="button"
                          variant="ghost"
                          size="icon"
                          aria-label="Anuluj"
                          onClick={() => setEditing(null)}
                        >
                          <XIcon />
                        </Button>
                      </form>
                    </li>
                  ) : (
                    <li key={category.id} className="flex items-center gap-2 rounded-lg px-2 py-1.5 hover:bg-muted">
                      <span className="min-w-0 flex-1 truncate">{category.name}</span>
                      <span className="text-sm text-muted-foreground tabular-nums">
                        {formatQuantity(category.articleCount)} art.
                      </span>
                      <Button
                        variant="ghost"
                        size="icon"
                        aria-label={`Zmień nazwę: ${category.name}`}
                        onClick={() => setEditing({ id: category.id, name: category.name })}
                      >
                        <PencilIcon />
                      </Button>
                      <Button
                        variant="ghost"
                        size="icon"
                        aria-label={`Usuń kategorię: ${category.name}`}
                        onClick={() => remove(category)}
                      >
                        <Trash2Icon />
                      </Button>
                    </li>
                  ),
                )}
              </ul>
              {shared.length > 0 && (
                <div className="grid gap-1">
                  <p className="text-sm font-medium">Kategorie sklepów zaprzyjaźnionych</p>
                  <ul className="grid gap-1">
                    {shared.map((category) => (
                      <li key={category.id} className="flex items-center gap-2 px-2 py-1.5 text-sm">
                        <span className="min-w-0 flex-1 truncate">{category.name}</span>
                        <span className="text-muted-foreground">sklep {category.storeNumber}</span>
                        <span className="text-muted-foreground tabular-nums">
                          {formatQuantity(category.articleCount)} art.
                        </span>
                      </li>
                    ))}
                  </ul>
                </div>
              )}
              <div className="flex justify-end">
                <Button onClick={() => setAdding(true)}>
                  <PlusIcon />
                  Nowa kategoria
                </Button>
              </div>
            </div>
          </>
        )}
      </DialogContent>
    </Dialog>
  )
}

/** Pozycja zadania z danymi z chwili zlecenia: dostawca, ostatni zakup i sprzedaż na stanie. */
function missingTaskItem(item: MissingAssortmentItem): TaskItemDraft {
  return {
    itm8: item.itm8,
    ean: item.ean,
    name: [item.name, item.brand].filter(Boolean).join(' · ') || item.itm8,
    details: [
      item.supplierName ?? item.supplierCode,
      `stan ${taskNumber(item.stock, 3)}`,
      item.weeklyValue != null ? `sprzedaż tyg. ${taskMoney(item.weeklyValue)}` : null,
    ]
      .filter(Boolean)
      .join(' · '),
  }
}

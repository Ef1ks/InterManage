import { Popover } from '@base-ui/react/popover'
import {
  ChartColumnIcon,
  CheckIcon,
  EyeIcon,
  EyeOffIcon,
  ListIcon,
  ListPlusIcon,
  PlusIcon,
  TruckIcon,
  XIcon,
} from 'lucide-react'
import { Fragment, type ReactNode, useState } from 'react'
import { useForm } from 'react-hook-form'
import { toast } from 'sonner'

import { Form, FormActions, TextField } from '@/components/form'
import { SortableHead } from '@/components/SortableHead'
import { NomenclatureTreePicker } from '@/components/NomenclatureTreePicker'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { TableHead } from '@/components/ui/table'
import { useSuppliers } from '@/features/documents/api'
import { formatMoney, formatPrice, formatQuantity } from '@/features/documents/format'
import { SupplierPicker } from '@/features/documents/SupplierPicker'
import type { SalesChartTarget } from '@/features/sales/api'
import { SalesChartDialog } from '@/features/sales/SalesChartDialog'
import { formatShortDate } from '@/lib/dates'
import { nextSort, type SortState } from '@/lib/table-sort'
import type { DataEntryCatalogArticle, DataEntryCatalogListItem, Supplier } from '@/lib/types'
import { useDebouncedValue } from '@/lib/use-debounced-value'
import { useLoadMore } from '@/lib/use-load-more'
import { cn } from '@/lib/utils'

import { type CatalogListFilters, type CatalogSortKey, fetchCatalogPage, useCatalogList } from './api'
import { parseNumber } from './grid-values'
import { LoadingPanel } from '@/components/LoadingPanel'

const NO_FILTERS: CatalogListFilters = {
  query: '',
  itm8: '',
  ean: '',
  name: '',
  brand: '',
  supplier: '',
  nomenclature: '',
  purchaseFrom: '',
  purchaseTo: '',
  saleFrom: '',
  saleTo: '',
}

const hasFilter = (filters: CatalogListFilters) => Object.values(filters).some((value) => value.trim() !== '')

type TextFilter = 'itm8' | 'ean' | 'name' | 'brand' | 'supplier' | 'nomenclature'
type ColumnKey = TextFilter | 'purchase' | 'sale' | 'stock' | 'rotation'

/**
 * Kolumny listy w kolejności. Dostawca nie jest brany z kartoteki (bywa błędny): filtr szuka w przyjęciach PZ
 * z 6 miesięcy, a kolumna pokazuje ostatnią dostawę, więc nie ma po niej sortowania. Każdą kolumnę poza nazwą da się
 * ukryć; ukrycie czyści jej filtr i sortowanie.
 */
const COLUMNS: {
  key: ColumnKey
  label: string
  sort?: CatalogSortKey
  /** Tekstowe pole filtra nad nagłówkiem. */
  text?: { placeholder: string; title?: string }
  /** Przedział od-do nad nagłówkiem. */
  range?: ['purchaseFrom' | 'saleFrom', 'purchaseTo' | 'saleTo']
  align?: 'right'
  className?: string
}[] = [
  { key: 'itm8', label: 'ITM8', sort: 'itm8', text: { placeholder: 'ITM8' }, className: 'w-24' },
  { key: 'ean', label: 'EAN', sort: 'ean', text: { placeholder: 'EAN' }, className: 'w-34' },
  {
    key: 'name',
    label: 'Nazwa',
    sort: 'name',
    text: {
      placeholder: 'Szukaj: nazwa, marka, EAN, ITM8',
      title:
        'Każde słowo, w dowolnej kolejności, trafia w nazwę, markę, EAN albo ITM8 (kab ex 19 znajdzie KABANOSY EXCLUSIVE 190G); gwiazdka to dowolny ciąg znaków',
    },
    className: 'min-w-60',
  },
  { key: 'brand', label: 'Marka', sort: 'brand', text: { placeholder: 'Marka' }, className: 'w-28' },
  {
    key: 'supplier',
    label: 'Ostatnia dostawa',
    text: {
      placeholder: 'Dostawca (6 mies.)',
      title: 'Kod albo nazwa dostawcy: artykuły, które przyjechały od niego w przyjęciach PZ z ostatnich 6 miesięcy',
    },
    className: 'w-56',
  },
  {
    key: 'nomenclature',
    label: 'Nomenklatura',
    sort: 'nomenclature',
    text: { placeholder: 'kod albo nazwa' },
    className: 'w-44',
  },
  { key: 'purchase', label: 'Zakup netto', sort: 'purchase', range: ['purchaseFrom', 'purchaseTo'], align: 'right' },
  { key: 'sale', label: 'Cena sprz.', sort: 'sale', range: ['saleFrom', 'saleTo'], align: 'right' },
  { key: 'stock', label: 'Stan', sort: 'stock', align: 'right' },
  { key: 'rotation', label: 'Rotacja', sort: 'rotation', align: 'right' },
]

const COLUMN_LABELS = new Map(COLUMNS.map((column) => [column.key, column.label]))

/** Pole nad nazwą to główna wyszukiwarka listy: szuka też w marce, EAN-ie i ITM8, więc osobne pole nie jest potrzebne. */
const filterOf = (key: TextFilter) => (key === 'name' ? 'query' : key)

const HIDDEN_COLUMNS_KEY = 'intermanage.catalogListHiddenColumns'

function storedHiddenColumns(): ColumnKey[] {
  try {
    const value = JSON.parse(localStorage.getItem(HIDDEN_COLUMNS_KEY) ?? '[]') as unknown
    return Array.isArray(value) ? value.filter((key): key is ColumnKey => COLUMN_LABELS.has(key) && key !== 'name') : []
  } catch {
    return []
  }
}

function storeHiddenColumns(columns: ColumnKey[]) {
  try {
    localStorage.setItem(HIDDEN_COLUMNS_KEY, JSON.stringify(columns))
  } catch {
    // Ukryte kolumny to tylko wygoda; bez pamięci przeglądarki działają do zamknięcia okna.
  }
}

/** Najwięcej artykułów dodawanych naraz przez „Dodaj wszystkie wyfiltrowane”. */
const BULK_LIMIT = 500

const filterInputClass =
  'h-8 w-full min-w-0 rounded-md border border-input bg-background dark:bg-input/30 px-2 text-sm text-foreground transition-[border-color,box-shadow] duration-150 outline-none placeholder:text-muted-foreground/70 focus:border-ring focus:ring-3 focus:ring-ring/30 aria-invalid:border-destructive [&::-webkit-search-cancel-button]:hidden'

const DEFAULT_SORT: SortState<CatalogSortKey> = { key: 'name', direction: 'asc' }

/** Nagłówek z sortowaniem; mniejszy niż w zwykłych tabelach, bo nad nim są pola filtrów. */
const headClass = 'group/head h-auto px-2 py-1 text-xs'

/** Komórka listy: jedna linia, żeby wiersze miały równą wysokość (pełna treść w podpowiedzi); wyjątek to nazwa, która się zawija. */
const cellClass = 'px-2 py-1.5 whitespace-nowrap'

/**
 * ITM8 bez zer wiodących, jak w Mercalys i na wydrukach (13 cyfr zabierało miejsce nazwie); pełny kod w podpowiedzi.
 * Filtr ITM8 szuka fragmentu, więc numer bez zer też trafia.
 */
function Itm8({ value }: { value: string }) {
  return <span title={value}>{value.replace(/^0+(?=\d)/, '')}</span>
}

/** "250401" -> "25 04 01" jak w kartotece. */
const formatCode = (code: string) => code.replace(/(\d{2})(?=\d)/g, '$1 ')

const NO_NOMENCLATURE_FILTER: string[] = []

const withoutZeros = (ean: string) => ean.replace(/^0+/, '')

/** Filtr dostawcy z listy dostawców: kod trafia dokładnie, a dostawca dodany ręcznie (bez kodu) szuka po nazwie. */
const supplierFilterOf = (supplier: Supplier) => supplier.code ?? supplier.name

/** Kwadratowy przycisk przy polu filtra, jak drzewo nomenklatury; włączony niebieski. */
const filterButtonClass = (active: boolean) =>
  cn(
    'grid size-8 shrink-0 place-items-center rounded-md border border-input bg-background text-muted-foreground outline-none transition-colors duration-150 hover:bg-muted hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/30 data-popup-open:bg-muted dark:bg-input/30',
    active && 'border-blue-700 bg-blue-600 text-white hover:bg-blue-700 hover:text-white dark:bg-blue-500',
  )

export type CatalogAddition = { item: DataEntryCatalogListItem; quantity: number; unitNet: number | null }

/** Artykuły do dodania naraz i ile pominięto (już w tabeli albo bez EAN-u). */
type BulkAddition = { items: DataEntryCatalogListItem[]; present: number; withoutEan: number }

/**
 * Lista towarów z kartoteki sklepu: filtr nad każdą kolumną (fragment, `*` = dowolny ciąg znaków, `?` = jeden znak),
 * nomenklatura po kodzie albo nazwie, przedziały cen zakupu i sprzedaży, sortowanie po każdej kolumnie (w bazie). Plus przy wierszu pyta
 * o ilość i cenę zakupu i dopisuje artykuł do tabeli; „Dodaj wszystkie wyfiltrowane” dopisuje naraz wszystkie pasujące
 * do filtrów (ilość 1, cena z kartoteki). Okno zostaje otwarte, żeby dodać kilka artykułów pod rząd. Oczko przy
 * nagłówku chowa kolumnę (zapamiętane w przeglądarce). Ikona wykresu (z dostępem do raportów sprzedaży,
 * {@code lastSaleDate}) otwiera statystyki artykułu jak w raportach.
 */
export function CatalogListDialog({
  storeId,
  open,
  onOpenChange,
  inTable,
  onAdd,
  onPick,
  quickAdd = false,
  initialQuery = '',
  title = 'Lista towarów',
  lastSaleDate,
  deliverySupplier = null,
  deliverySupplierOn = false,
  onDeliverySupplierChange,
}: {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  /** EAN-y (bez zer wiodących) artykułów, które już są w tabeli. */
  inTable: Set<string>
  /** Dodaje artykuły do tabeli: jeden z plusa (z ilością i ceną z okna) albo wszystkie wyfiltrowane. */
  onAdd?: (additions: CatalogAddition[]) => Promise<void>
  /** Zamiast dodawania: plus od razu wybiera artykuł (przypisanie pozycji z faktury). */
  onPick?: (item: DataEntryCatalogArticle) => void
  /** Plus dodaje od razu, bez pytania o ilość i cenę zakupu (tabela ich nie ma). */
  quickAdd?: boolean
  /** Początkowe wyszukiwanie (np. „fil kur” z „FILET Z KURCZAKA” z faktury). */
  initialQuery?: string
  title?: string
  /** Ostatni dzień ze sprzedażą; {@code null} = bez dostępu do raportów sprzedaży, bez statystyk. */
  lastSaleDate: string | null
  /** Dostawca wprowadzanej dostawy: przycisk przy filtrze dostawcy wpisuje go do filtra. */
  deliverySupplier?: Supplier | null
  /** Filtr dostawcy z dostawy włączony; zapamiętuje go dostawa (nowa ma wyłączony). */
  deliverySupplierOn?: boolean
  onDeliverySupplierChange?: (on: boolean) => void
}) {
  const [chartTarget, setChartTarget] = useState<SalesChartTarget | null>(null)
  const [ownFilters, setFilters] = useState(() => ({ ...NO_FILTERS, query: initialQuery }))
  // Włączony dostawca z dostawy jest filtrem dostawcy, także po zmianie dostawcy dokumentu i po ponownym otwarciu.
  const deliveryFilter = deliverySupplier && onDeliverySupplierChange ? supplierFilterOf(deliverySupplier) : null
  const deliveryActive = deliverySupplierOn && deliveryFilter !== null
  const filters = deliveryActive ? { ...ownFilters, supplier: deliveryFilter } : ownFilters
  const [sort, setSort] = useState(DEFAULT_SORT)
  const onSort = (key: CatalogSortKey) => setSort((current) => nextSort(current, key))
  const [hidden, setHidden] = useState(storedHiddenColumns)
  const [adding, setAdding] = useState<DataEntryCatalogListItem | null>(null)
  const [bulk, setBulk] = useState<BulkAddition | null>(null)
  const [collecting, setCollecting] = useState(false)
  const [bulkAdding, setBulkAdding] = useState(false)
  const debounced = useDebouncedValue(filters, 300)
  // Kartoteka wczytuje się dopiero na żądanie: po wpisaniu filtra albo „Pokaż wszystkie”, nie po otwarciu okna.
  const [showAll, setShowAll] = useState(false)
  const filtered = hasFilter(filters)
  const wanted = filtered || showAll
  const list = useCatalogList(storeId, debounced, sort, open && wanted && (showAll || hasFilter(debounced)))
  const items = wanted ? (list.data?.pages.flatMap((page) => page.items) ?? []) : []
  const loadMoreRef = useLoadMore<HTMLTableRowElement>(
    () => list.fetchNextPage(),
    wanted && Boolean(list.hasNextPage) && !list.isFetchingNextPage,
    items.length,
  )
  const setFilter = (key: keyof CatalogListFilters, value: string) => {
    // Wpisany albo wyczyszczony dostawca zastępuje dostawcę z dostawy.
    if (key === 'supplier' && deliveryActive) onDeliverySupplierChange?.(false)
    setFilters((current) => ({ ...current, [key]: value }))
  }
  const clearFilters = () => {
    if (deliveryActive) onDeliverySupplierChange?.(false)
    setFilters(NO_FILTERS)
    setShowAll(false)
  }
  const toggleDeliverySupplier = () => {
    if (deliveryFilter === null) return
    onDeliverySupplierChange?.(!deliveryActive)
    setFilters((current) => ({ ...current, supplier: deliveryActive ? '' : deliveryFilter }))
  }
  const chooseSupplier = (supplier: Supplier) => {
    if (deliverySupplier && supplier.id === deliverySupplier.id && onDeliverySupplierChange) {
      onDeliverySupplierChange(true)
      setFilters((current) => ({ ...current, supplier: supplierFilterOf(supplier) }))
    } else setFilter('supplier', supplierFilterOf(supplier))
  }
  const columns = COLUMNS.filter((column) => !hidden.includes(column.key))

  const changeHidden = (next: ColumnKey[]) => {
    setHidden(next)
    storeHiddenColumns(next)
  }

  const hideColumn = (key: ColumnKey) => {
    const column = COLUMNS.find((candidate) => candidate.key === key)
    // Ukryta kolumna nie może dalej zawężać ani układać listy, bo nie widać, dlaczego.
    if (column?.text) setFilter(column.key as TextFilter, '')
    column?.range?.forEach((filter) => setFilter(filter, ''))
    if (column?.sort && sort.key === column.sort) setSort(DEFAULT_SORT)
    changeHidden([...hidden, key])
  }

  /** Pobiera wszystkie artykuły pasujące do filtrów (strona po stronie) i pyta, czy je dodać. */
  const collectFiltered = async () => {
    setCollecting(true)
    try {
      const found: DataEntryCatalogListItem[] = []
      for (let page = 0; ; page++) {
        const result = await fetchCatalogPage(storeId, filters, sort, page)
        found.push(...result.items)
        if (found.length > BULK_LIMIT) {
          toast.error(`Pasuje ponad ${BULK_LIMIT} artykułów. Zawęź filtry, żeby dodać je naraz.`)
          return
        }
        if (!result.hasMore) break
      }
      const withEan = found.filter((item) => item.ean)
      const toAdd = withEan.filter((item) => !inTable.has(withoutZeros(item.ean)))
      const result = { items: toAdd, present: withEan.length - toAdd.length, withoutEan: found.length - withEan.length }
      if (toAdd.length === 0) {
        toast.info(
          found.length === 0
            ? 'Żaden artykuł nie pasuje do filtrów.'
            : 'Wszystkie wyfiltrowane artykuły z EAN-em są już w tabeli.',
        )
        return
      }
      setBulk(result)
    } catch {
      toast.error('Nie udało się pobrać wyfiltrowanych artykułów.')
    } finally {
      setCollecting(false)
    }
  }

  const addBulk = async () => {
    if (!bulk || !onAdd) return
    setBulkAdding(true)
    try {
      await onAdd(bulk.items.map((item) => ({ item, quantity: 1, unitNet: item.purchasePrice })))
      setBulk(null)
    } catch {
      toast.error('Nie udało się dodać artykułów do tabeli.')
    } finally {
      setBulkAdding(false)
    }
  }

  const hideButton = (key: ColumnKey, label: string) =>
    key === 'name' ? null : (
      <button
        type="button"
        onClick={() => hideColumn(key)}
        aria-label={`Ukryj kolumnę: ${label}`}
        title="Ukryj kolumnę"
        className="ml-0.5 inline-flex size-5 items-center justify-center rounded align-middle text-muted-foreground opacity-0 transition-opacity duration-150 outline-none group-hover/head:opacity-100 hover:bg-background hover:text-foreground focus-visible:opacity-100 focus-visible:ring-3 focus-visible:ring-ring/30"
      >
        <EyeOffIcon className="size-3.5" />
      </button>
    )

  const priceRange = (from: 'purchaseFrom' | 'saleFrom', to: 'purchaseTo' | 'saleTo', label: string) => (
    <div className="flex justify-end gap-1">
      {([from, to] as const).map((key) => (
        <input
          key={key}
          type="search"
          inputMode="decimal"
          value={filters[key]}
          onChange={(event) => setFilter(key, event.target.value)}
          placeholder={key === from ? 'od' : 'do'}
          aria-label={`${label} ${key === from ? 'od' : 'do'}`}
          aria-invalid={parseNumber(filters[key]) === undefined || undefined}
          className={cn(filterInputClass, 'w-12 px-1.5 text-right')}
        />
      ))}
    </div>
  )

  const cell = (key: ColumnKey, item: DataEntryCatalogListItem): ReactNode => {
    const { itm8 } = item
    switch (key) {
      case 'itm8':
        return (
          <td className={cn(cellClass, 'text-muted-foreground')}>
            {item.itm8 !== null ? <Itm8 value={item.itm8} /> : <Missing />}
          </td>
        )
      case 'ean':
        return <td className={cellClass}>{item.ean}</td>
      case 'name':
        return (
          // Nazwa zawija się zamiast ucinać: długie nazwy z kartoteki muszą być widoczne w całości.
          <td className="max-w-0 px-2 py-1.5">
            <span className="flex min-w-0 items-center gap-2">
              <span className="min-w-0 font-medium wrap-break-word" title={item.name ?? undefined}>
                {item.name}
              </span>
              {lastSaleDate && itm8 !== null && (
                <button
                  type="button"
                  onClick={() =>
                    setChartTarget({
                      kind: 'article',
                      itm8,
                      name: item.name ?? itm8,
                      ean: item.ean,
                      brand: item.brand,
                    })
                  }
                  aria-label={`Statystyki: ${item.name ?? itm8}`}
                  title="Sprzedaż, stan i dostawy artykułu"
                  className="flex size-6 shrink-0 items-center justify-center rounded-md text-muted-foreground opacity-60 transition-[opacity,color,background-color,scale] duration-150 ease-snappy outline-none group-hover/row:opacity-100 hover:bg-muted hover:text-foreground focus-visible:opacity-100 focus-visible:ring-3 focus-visible:ring-ring/30 active:scale-90"
                >
                  <ChartColumnIcon className="size-4" />
                </button>
              )}
              {/* Szkic z pliku nowych artykułów: ITM8 jeszcze nie ma, więc plakietka stoi przy nazwie, nie w wąskiej kolumnie ITM8. */}
              {item.itm8 === null && (
                <span
                  title="Artykuł z pliku nowych artykułów. Resztę danych dopisze kolejny raport kartoteki."
                  className="shrink-0 rounded-md bg-violet-200 px-1.5 py-0.5 text-[0.7rem] font-medium text-violet-950 dark:bg-violet-900 dark:text-violet-50"
                >
                  czeka na raport
                </span>
              )}
              {inTable.has(withoutZeros(item.ean)) && (
                <span className="ml-auto inline-flex shrink-0 items-center gap-0.5 rounded-md bg-emerald-200 px-1.5 py-0.5 text-[0.7rem] font-medium text-emerald-950 dark:bg-emerald-800 dark:text-emerald-50">
                  <CheckIcon className="size-3" aria-hidden />w tabeli
                </span>
              )}
            </span>
          </td>
        )
      case 'brand':
        return (
          <td className={cn(cellClass, 'max-w-28 truncate')} title={item.brand ?? undefined}>
            {item.brand}
          </td>
        )
      case 'supplier':
        return (
          <td className={cn(cellClass, 'max-w-40')}>
            {item.lastDelivery && (
              <span
                className="flex items-baseline gap-1.5"
                title={[item.lastDelivery.supplierCode, item.lastDelivery.supplierName].filter(Boolean).join(' · ')}
              >
                <span className="truncate">{item.lastDelivery.supplierName ?? item.lastDelivery.supplierCode}</span>
                <span className="shrink-0 text-xs text-muted-foreground">
                  {formatShortDate(item.lastDelivery.date)}
                </span>
              </span>
            )}
          </td>
        )
      case 'nomenclature': {
        const nomenclature = item.subfamilyCode
          ? `${formatCode(item.subfamilyCode)} ${item.subfamilyName ?? ''}`.trim()
          : undefined
        return (
          <td className={cn(cellClass, 'max-w-36 truncate')} title={nomenclature}>
            {item.subfamilyCode && (
              <>
                <span className="text-muted-foreground">{formatCode(item.subfamilyCode)}</span> {item.subfamilyName}
              </>
            )}
          </td>
        )
      }
      case 'purchase':
        return (
          <td className={cn(cellClass, 'text-right')}>
            {item.purchasePrice !== null ? `${formatPrice(item.purchasePrice)} zł` : <Missing />}
          </td>
        )
      case 'sale':
        return (
          <td className={cn(cellClass, 'text-right font-medium')}>
            {item.salePrice !== null ? `${formatMoney(item.salePrice)} zł` : <Missing />}
          </td>
        )
      case 'stock':
        // Brak towaru szary, stan ujemny czerwony (jak w tabeli wprowadzania danych).
        return (
          <td
            className={cn(
              cellClass,
              'text-right',
              item.stock !== null && item.stock < 0 && 'font-medium text-destructive',
              item.stock === 0 && 'text-muted-foreground',
            )}
          >
            {item.stock !== null ? formatQuantity(item.stock) : <Missing />}
          </td>
        )
      case 'rotation':
        return (
          <td className={cn(cellClass, 'text-right text-muted-foreground')}>
            {item.rotation !== null ? formatQuantity(item.rotation) : <Missing />}
          </td>
        )
    }
  }

  const changeOpen = (next: boolean) => {
    if (!next) setShowAll(false)
    onOpenChange(next)
  }

  return (
    <Dialog open={open} onOpenChange={changeOpen}>
      <DialogContent className="gap-3 p-6 sm:max-w-384">
        {/* Tytuł, ukryte kolumny i „Dodaj wszystkie” w jednym wierszu (pr-10 zostawia miejsce na krzyżyk okna). */}
        <div className="flex min-h-8 flex-wrap items-center gap-x-3 gap-y-1.5 pr-10 text-sm">
          <DialogHeader className="mr-2">
            <DialogTitle className="text-lg">{title}</DialogTitle>
          </DialogHeader>
          {(hidden.length > 0 || (onAdd && !onPick)) && (
            <div className="contents">
              {hidden.length > 0 && (
                <>
                  <span className="text-muted-foreground">Ukryte kolumny:</span>
                  {COLUMNS.filter((column) => hidden.includes(column.key)).map((column) => (
                    <button
                      key={column.key}
                      type="button"
                      onClick={() => changeHidden(hidden.filter((key) => key !== column.key))}
                      title="Pokaż kolumnę"
                      className="inline-flex h-7 items-center gap-1 rounded-md border bg-background px-2 text-xs transition-colors duration-150 outline-none hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/30 dark:bg-input/30"
                    >
                      <EyeIcon className="size-3.5 text-muted-foreground" aria-hidden />
                      {column.label}
                    </button>
                  ))}
                  {hidden.length > 1 && (
                    <Button variant="ghost" size="sm" onClick={() => changeHidden([])}>
                      Pokaż wszystkie
                    </Button>
                  )}
                </>
              )}
              {onAdd && !onPick && (
                <Button
                  variant="outline"
                  size="sm"
                  className="ml-auto"
                  onClick={collectFiltered}
                  loading={collecting}
                  disabled={!filtered || list.isPending || items.length === 0}
                  title={
                    filtered
                      ? 'Dodaj do tabeli wszystkie artykuły pasujące do filtrów (ilość 1, cena z kartoteki)'
                      : 'Najpierw zawęź listę filtrami'
                  }
                >
                  <ListPlusIcon />
                  Dodaj wszystkie wyfiltrowane
                </Button>
              )}
            </div>
          )}
        </div>

        <div
          className={cn(
            'h-[62svh] overflow-auto rounded-xl border transition-opacity duration-150',
            list.isPlaceholderData && 'opacity-60',
          )}
        >
          <table className="w-full text-sm tabular-nums">
            <thead className="sticky top-0 z-10 bg-muted text-xs text-muted-foreground">
              <tr>
                <th className="w-10 px-2 pt-2 align-middle">
                  {filtered && (
                    <Button
                      variant="ghost"
                      size="icon-sm"
                      onClick={clearFilters}
                      aria-label="Wyczyść filtry"
                      title="Wyczyść filtry"
                    >
                      <XIcon />
                    </Button>
                  )}
                </th>
                {columns.map((column) => (
                  <th key={column.key} className={cn('px-1.5 pt-2 font-normal', column.className)}>
                    {column.text && (
                      <div className="flex items-center gap-1">
                        <input
                          type="search"
                          value={filters[filterOf(column.key as TextFilter)]}
                          onChange={(event) => setFilter(filterOf(column.key as TextFilter), event.target.value)}
                          placeholder={column.text.placeholder}
                          title={column.text.title}
                          aria-label={column.text.title ?? `Filtr: ${column.label}`}
                          autoFocus={column.key === 'name'}
                          className={filterInputClass}
                        />
                        {column.key === 'nomenclature' && (
                          <NomenclatureTreePicker
                            storeId={storeId}
                            selected={
                              /^\d{2,6}$/.test(filters.nomenclature.trim()) ? [filters.nomenclature.trim()] : []
                            }
                            onChoose={(code) => setFilter('nomenclature', code)}
                            onClear={() => setFilter('nomenclature', '')}
                            chooseTitle={(item) => `Pokaż tylko artykuły z ${item.name}`}
                          />
                        )}
                        {column.key === 'supplier' && (
                          <>
                            {deliverySupplier && deliveryFilter !== null && (
                              <button
                                type="button"
                                onClick={toggleDeliverySupplier}
                                aria-pressed={deliveryActive}
                                aria-label={`Dostawca tej dostawy: ${deliverySupplier.name}`}
                                title={
                                  deliveryActive
                                    ? `Filtr: dostawca tej dostawy (${deliverySupplier.name}). Kliknij, żeby wyłączyć.`
                                    : `Wpisz dostawcę tej dostawy: ${deliverySupplier.name}. Wybór zapamięta ta dostawa.`
                                }
                                className={filterButtonClass(deliveryActive)}
                              >
                                <TruckIcon className="size-4" />
                              </button>
                            )}
                            <SupplierFilterPicker
                              storeId={storeId}
                              value={filters.supplier}
                              suggested={deliverySupplier}
                              onChoose={chooseSupplier}
                            />
                          </>
                        )}
                      </div>
                    )}
                    {column.range && priceRange(column.range[0], column.range[1], column.label)}
                  </th>
                ))}
              </tr>
              <tr>
                <th className="px-2 py-2" />
                {columns.map((column) =>
                  column.sort ? (
                    <SortableHead
                      key={column.key}
                      column={column.sort}
                      sort={sort}
                      onSort={onSort}
                      align={column.align}
                      className={headClass}
                      actions={hideButton(column.key, column.label)}
                    >
                      {column.label}
                    </SortableHead>
                  ) : (
                    <TableHead key={column.key} className={cn(headClass, 'font-medium text-muted-foreground')}>
                      {column.label}
                      {hideButton(column.key, column.label)}
                    </TableHead>
                  ),
                )}
              </tr>
            </thead>
            <tbody className="divide-y">
              {!wanted ? (
                <MessageRow span={columns.length + 1}>
                  <span className="flex flex-col items-center gap-3">
                    Wpisz nazwę, markę, EAN albo ITM8, żeby znaleźć artykuł.
                    <Button variant="outline" onClick={() => setShowAll(true)}>
                      Pokaż wszystkie artykuły
                    </Button>
                  </span>
                </MessageRow>
              ) : list.isError ? (
                <MessageRow span={columns.length + 1} className="text-destructive">
                  Nie udało się wczytać kartoteki.
                </MessageRow>
              ) : list.isPending ? (
                <MessageRow span={columns.length + 1}>
                  <LoadingPanel className="h-24 rounded-lg" />
                </MessageRow>
              ) : items.length === 0 ? (
                <MessageRow span={columns.length + 1}>Nie znaleziono artykułu.</MessageRow>
              ) : (
                items.map((item) => (
                  <tr
                    key={item.itm8 ?? item.ean}
                    className="group/row transition-colors duration-100 hover:bg-muted/60"
                  >
                    <td className="px-2 py-1">
                      {/* Plus bez ramki: rząd ramek w każdym wierszu był głośniejszy od danych. Pod kursorem pełny. */}
                      <Button
                        variant="ghost"
                        size="icon-sm"
                        className="text-muted-foreground group-hover/row:bg-background group-hover/row:text-foreground group-hover/row:shadow-xs group-hover/row:ring-1 group-hover/row:ring-border active:scale-90 dark:group-hover/row:bg-input/30"
                        onClick={() => {
                          if (quickAdd) void onAdd?.([{ item, quantity: 1, unitNet: item.purchasePrice }])
                          else if (!onPick) setAdding(item)
                          else if (item.itm8 !== null) onPick({ ...item, itm8: item.itm8 })
                        }}
                        disabled={!item.ean || (onPick !== undefined && item.itm8 === null)}
                        aria-label={`${onPick ? 'Wybierz' : 'Dodaj do tabeli'}: ${item.name ?? item.ean}`}
                        title={
                          !item.ean
                            ? 'Artykuł bez EAN-u'
                            : !onPick
                              ? 'Dodaj do tabeli'
                              : item.itm8 === null
                                ? 'Artykuł czeka na raport kartoteki'
                                : 'Wybierz ten artykuł'
                        }
                      >
                        <PlusIcon />
                      </Button>
                    </td>
                    {columns.map((column) => (
                      <Fragment key={column.key}>{cell(column.key, item)}</Fragment>
                    ))}
                  </tr>
                ))
              )}
              <tr ref={loadMoreRef} aria-hidden />
            </tbody>
          </table>
        </div>
      </DialogContent>

      <Dialog open={adding !== null} onOpenChange={(next) => !next && setAdding(null)}>
        <DialogContent className="gap-5 p-6 sm:max-w-sm">
          {adding && (
            <AddForm
              key={adding.itm8}
              item={adding}
              onCancel={() => setAdding(null)}
              onAdd={async (quantity, unitNet) => {
                await onAdd?.([{ item: adding, quantity, unitNet }])
                setAdding(null)
              }}
            />
          )}
        </DialogContent>
      </Dialog>

      <Dialog open={bulk !== null} onOpenChange={(next) => !next && !bulkAdding && setBulk(null)}>
        <DialogContent className="gap-5 p-6 sm:max-w-md">
          {bulk && (
            <>
              <DialogHeader>
                <DialogTitle className="text-lg">
                  Dodać {bulk.items.length} {articlesLabel(bulk.items.length)} do tabeli?
                </DialogTitle>
                <DialogDescription>
                  {quickAdd
                    ? 'Wszystkie artykuły pasujące do filtrów.'
                    : 'Wszystkie artykuły pasujące do filtrów, z ilością 1 i ceną zakupu z kartoteki. Ilości i ceny poprawisz w tabeli.'}
                  {bulk.present > 0 && ` Pominięte, bo już są w tabeli: ${bulk.present}.`}
                  {bulk.withoutEan > 0 && ` Pominięte, bo nie mają EAN-u: ${bulk.withoutEan}.`}
                </DialogDescription>
              </DialogHeader>
              <FormActions>
                <Button variant="outline" size="lg" onClick={() => setBulk(null)} disabled={bulkAdding}>
                  Anuluj
                </Button>
                <Button size="lg" onClick={addBulk} loading={bulkAdding}>
                  Dodaj {bulk.items.length}
                </Button>
              </FormActions>
            </>
          )}
        </DialogContent>
      </Dialog>

      {lastSaleDate && (
        <SalesChartDialog
          storeId={storeId}
          kind="sales"
          target={chartTarget}
          filter={NO_NOMENCLATURE_FILTER}
          basis="gross"
          lastSaleDate={lastSaleDate}
          onClose={() => setChartTarget(null)}
        />
      )}
    </Dialog>
  )
}

/**
 * Wybór dostawcy do filtra z tej samej wyszukiwarki co dostawca dokumentu (nazwa, kod, NIP, miasto), żeby nie pisać.
 * Dostawca tej dostawy stoi na górze listy.
 */
function SupplierFilterPicker({
  storeId,
  value,
  suggested,
  onChoose,
}: {
  storeId: string
  /** Bieżący filtr dostawcy: dostawca o tym kodzie jest zaznaczony. */
  value: string
  suggested: Supplier | null
  onChoose: (supplier: Supplier) => void
}) {
  const [open, setOpen] = useState(false)
  const { data: suppliers } = useSuppliers(storeId)
  const typed = value.trim()
  const selected =
    typed === ''
      ? null
      : (suppliers?.find((supplier) => supplier.code === typed) ??
        suppliers?.find((supplier) => !supplier.code && supplier.name === typed) ??
        null)

  return (
    <Popover.Root open={open} onOpenChange={setOpen}>
      <Popover.Trigger
        aria-label="Wybierz dostawcę z listy"
        title={selected ? `Dostawca: ${selected.name}` : 'Wybierz dostawcę z listy dostawców sklepu'}
        className={filterButtonClass(false)}
      >
        <ListIcon className="size-4" />
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Positioner side="bottom" align="end" sideOffset={4} collisionPadding={12} className="z-50">
          <Popover.Popup className="w-lg max-w-[calc(100vw-2rem)] rounded-xl glass-float p-2 text-sm font-normal text-popover-foreground outline-none">
            {open && (
              <SupplierPicker
                storeId={storeId}
                selectedId={selected?.id ?? null}
                suggested={suggested}
                suggestedLabel="z tej dostawy"
                autoFocus
                onSelect={(id) => {
                  const supplier = suppliers?.find((candidate) => candidate.id === id)
                  if (!supplier) return
                  onChoose(supplier)
                  setOpen(false)
                }}
              />
            )}
          </Popover.Popup>
        </Popover.Positioner>
      </Popover.Portal>
    </Popover.Root>
  )
}

/** "1 artykuł", "3 artykuły", "5 artykułów". */
function articlesLabel(count: number) {
  if (count === 1) return 'artykuł'
  const tens = count % 100
  const ones = count % 10
  return ones >= 2 && ones <= 4 && (tens < 12 || tens > 14) ? 'artykuły' : 'artykułów'
}

/** Brak wartości w kartotece: szara kreska, żeby pusta komórka nie wyglądała jak błąd wczytania. */
function Missing() {
  return <span className="text-muted-foreground/60">–</span>
}

function MessageRow({ span, className, children }: { span: number; className?: string; children: ReactNode }) {
  return (
    <tr>
      <td colSpan={span} className={cn('px-4 py-6 text-center text-sm text-muted-foreground', className)}>
        {children}
      </td>
    </tr>
  )
}

const decimal = (value: number | null) => (value === null ? '' : String(value).replace('.', ','))

/** Ilość i cena zakupu netto artykułu dodawanego z listy; cena domyślnie z kartoteki. */
function AddForm({
  item,
  onCancel,
  onAdd,
}: {
  item: DataEntryCatalogListItem
  onCancel: () => void
  onAdd: (quantity: number, unitNet: number | null) => Promise<void>
}) {
  const [formError, setFormError] = useState<string | null>(null)
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<{ quantity: string; unitNet: string }>({
    defaultValues: { quantity: '1', unitNet: decimal(item.purchasePrice) },
  })

  const onSubmit = handleSubmit(async ({ quantity, unitNet }) => {
    setFormError(null)
    try {
      await onAdd(parseNumber(quantity) ?? 0, parseNumber(unitNet) ?? null)
    } catch {
      setFormError('Nie udało się dodać artykułu do tabeli')
    }
  })

  return (
    <Form onSubmit={onSubmit} error={formError}>
      <DialogHeader>
        <DialogTitle className="text-lg">Dodaj do tabeli</DialogTitle>
        <DialogDescription>
          {item.name} · EAN {item.ean}
        </DialogDescription>
      </DialogHeader>
      <TextField
        label="Ilość"
        inputMode="decimal"
        autoComplete="off"
        autoFocus
        onFocus={(event) => event.currentTarget.select()}
        error={errors.quantity?.message}
        {...register('quantity', {
          validate: (value) => {
            const parsed = parseNumber(value)
            if (parsed === null) return 'Podaj ilość'
            if (parsed === undefined) return 'Ilość to liczba, np. 2 albo 1,5'
            return parsed !== 0 || 'Ilość nie może być 0'
          },
        })}
      />
      <TextField
        label="Cena zakupu netto (zł)"
        inputMode="decimal"
        autoComplete="off"
        onFocus={(event) => event.currentTarget.select()}
        error={errors.unitNet?.message}
        {...register('unitNet', {
          validate: (value) => {
            const parsed = parseNumber(value)
            if (parsed === undefined) return 'Cena to liczba, np. 3,49'
            return parsed === null || parsed >= 0 || 'Cena nie może być ujemna'
          },
        })}
      />
      <FormActions>
        <Button type="button" variant="outline" size="lg" onClick={onCancel}>
          Anuluj
        </Button>
        <Button type="submit" size="lg" loading={isSubmitting}>
          Dodaj
        </Button>
      </FormActions>
    </Form>
  )
}

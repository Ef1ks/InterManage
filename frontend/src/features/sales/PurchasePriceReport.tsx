import { Fragment, useMemo, useState } from 'react'
import {
  ChevronDownIcon,
  FileTextIcon,
  Link2Icon,
  ReceiptTextIcon,
  SquareArrowOutUpRightIcon,
  TagIcon,
} from 'lucide-react'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'

import { MultiComboboxField, NomenclatureTreeField, SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { ReportFreshness } from '@/components/ReportFreshness'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { OpenDeliveryInDataEntry } from '@/features/data-entry/OpenDeliveryInDataEntry'
import { ArticleLinkDialog, type ExistingLink, type LinkStore } from '@/features/article-links/ArticleLinkDialog'
import { shortItm8 } from '@/features/article-links/format'
import { useCan, useMe } from '@/features/auth/api'
import {
  bonNumber,
  documentPaths,
  formatDocumentDate,
  formatPercent,
  formatPrice,
  formatQuantity,
} from '@/features/documents/format'
import { useProtocolReportsOverview, useSalesNomenclatures } from '@/features/sales/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ReportExportButtons } from '@/features/sales/report-export'
import {
  ReportError,
  ReportFilterGrid,
  ReportFilterRow,
  ReportFilters,
  ReportHeader,
  ReportToolbar,
} from '@/features/sales/report-layout'
import { FilterGroup } from '@/features/sales/report-parts'
import { dayCount, daysLabel, formatRange, type PeriodMode } from '@/features/sales/periods'
import {
  openPdfInTab,
  purchasePriceFilePath,
  type PurchasePriceQuery,
  usePurchasePriceLinkCandidates,
  usePurchasePrices,
} from '@/features/sales/purchase-prices-api'
import { MODE_PARAMS, PeriodPicker, useReportParams, useReportPeriod } from '@/features/sales/report-period'
import { ApiError } from '@/lib/api'
import { todayIso } from '@/lib/dates'
import type {
  PurchasePriceCell,
  PurchasePriceDelivery,
  PurchasePricePrice,
  PurchasePriceRow,
  PurchasePriceSort,
  PurchasePriceSuppliers,
  PurchasePriceView,
  PurchasePriceCadencier,
} from '@/lib/types'
import { useLoadMore } from '@/lib/use-load-more'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

type ReportStore = { id: string; number: string; name: string }

const PERIOD_MODES: { value: Exclude<PeriodMode, 'day'>; label: string }[] = [
  { value: 'custom', label: 'Od-do' },
  { value: 'week', label: 'Tydzień' },
  { value: 'month', label: 'Miesiąc' },
]

const CADENCIER: { value: PurchasePriceCadencier; param: string | null; label: string }[] = [
  { value: 'ALL', param: null, label: 'Wszystko' },
  { value: 'IN', param: 'tak', label: 'W cadencier' },
  { value: 'OUT', param: 'nie', label: 'Poza cadencier' },
]

/**
 * Domyślnie bez zakupów w bazie (SCAPR): różnice cen bazy to zwykle wyprzedaże i zmiany cennika, a raport ma pokazać
 * zakupy u lokalnych dostawców. „Bez różnic z bazy”: wszyscy dostawcy, ale pomija towary, przy których każdy sklep
 * kupił najtaniej od bazy (538, 88110), tylko w innym dniu, więc różnica to zmiana ceny bazy w okresie (promocja,
 * cennik), a nie droższy zakup.
 */
const SUPPLIERS: { value: PurchasePriceSuppliers; param: string | null; label: string }[] = [
  { value: 'WITHOUT_SCAPR', param: null, label: 'Bez bazy' },
  { value: 'ALL', param: 'wszyscy', label: 'Wszyscy' },
  { value: 'WITHOUT_BASE_DIFFERENCES', param: 'bez-roznic-bazy', label: 'Bez różnic z bazy' },
]

/**
 * Raport pokazuje domyślnie towary kupione w którymś sklepie drożej niż w innym (bez równych cen i zakupów jednego
 * sklepu). Pozostałe widoki to narzędzia: wagowe bez połączenia (bez niego nie da się ich porównać), inne opakowania
 * i towary kupione tylko w wybranym sklepie.
 */
const VIEWS: { value: PurchasePriceView; param: string | null; label: string }[] = [
  { value: 'DIFFERENT', param: null, label: 'Drożej w którymś sklepie' },
  { value: 'TO_LINK', param: 'do-polaczenia', label: 'Wagowe do połączenia' },
  { value: 'PACK', param: 'opakowanie', label: 'Sprawdź opakowanie' },
  { value: 'ONLY', param: 'tylko-jeden', label: 'Tylko w jednym sklepie' },
]

const SORTS: { value: PurchasePriceSort; param: string | null; label: string }[] = [
  { value: 'NAME', param: null, label: 'Nazwa' },
  { value: 'SPREAD', param: 'roznica', label: 'Różnica cen' },
  { value: 'EAN', param: 'ean', label: 'EAN' },
]

/** Domyślnie ostatni miesiąc: 30 dni do dziś. */
const DEFAULT_DAYS = 30

const priceLabel = (value: number) => `${formatPrice(value)} zł`

/**
 * Artykuły w sklepach: towar w wierszu (EAN z lewej), sklep użytkownika w kolumnie, a w komórce cena sprzedaży
 * (katalogowa i promocja spoza gazetki), pod nią ceny zakupu netto z przyjęć PZ okresu od najniższej, każda z fakturą i bonem. Towar wagowy (rejony 32-35) ma w każdym sklepie inny kod,
 * więc łączy się go ręcznie (ikona łańcucha). Wiersze dociągają się przy przewijaniu, stan raportu jest w adresie.
 */
export function PurchasePriceReport({ storeId }: { storeId: string }) {
  const overview = useProtocolReportsOverview(storeId)
  const nomenclatures = useSalesNomenclatures(storeId)
  const me = useMe()
  // Łączenie artykułów sklepów: jak w raporcie lady i porównaniu cen mięsa.
  const canEditSales = useCan('SALES', 'EDIT')
  const canEditMeat = useCan('MEAT_PURCHASES', 'EDIT')
  const canLink = canEditSales || canEditMeat
  const { params, update } = useReportParams()
  const search = useSearchParamText('szukaj')

  const today = todayIso()
  const period = useReportPeriod({
    params,
    lastDate: today,
    defaultMode: 'custom',
    customDays: DEFAULT_DAYS,
    maxDays: 366,
    modes: PERIOD_MODES.map((mode) => mode.value),
  })
  const stores = useMemo(() => [...new Set(params.getAll('sklep'))].sort(), [params])
  const nomenclatureFilter = useMemo(() => [...new Set(params.getAll('nom'))].sort(), [params])
  const view = VIEWS.find((item) => item.param === params.get('widok'))?.value ?? 'DIFFERENT'
  const sort = SORTS.find((item) => item.param === params.get('sortuj'))?.value ?? 'NAME'
  const cadencier = CADENCIER.find((item) => item.param === params.get('cad'))?.value ?? 'ALL'
  const suppliers = SUPPLIERS.find((item) => item.param === params.get('dostawcy'))?.value ?? 'WITHOUT_SCAPR'
  // Sklepy kolumn raportu (bez wyboru wszystkie), a z nich sklep widoku „Tylko w jednym sklepie”: domyślnie bieżący.
  const reportStores = (me.data?.stores ?? []).filter((store) => stores.length === 0 || stores.includes(store.id))
  const onlyParam = params.get('tylko')
  const onlyStore = reportStores.some((store) => store.id === onlyParam)
    ? onlyParam
    : reportStores.some((store) => store.id === storeId)
      ? storeId
      : (reportStores[0]?.id ?? null)

  const query: PurchasePriceQuery = {
    range: period.range,
    stores,
    query: search.debounced,
    nomenclatures: nomenclatureFilter,
    view,
    onlyStore: view === 'ONLY' ? onlyStore : null,
    cadencier,
    suppliers,
    sort,
  }
  const report = usePurchasePrices(storeId, query, !period.customError && (view !== 'ONLY' || onlyStore != null))
  const pages = report.data?.pages
  const first = pages?.[0]
  const rows = useMemo(() => pages?.flatMap((page) => page.rows) ?? [], [pages])
  const loadMore = useLoadMore<HTMLDivElement>(
    () => void report.fetchNextPage(),
    report.hasNextPage && !report.isFetchingNextPage && !report.isPlaceholderData,
    rows.length,
  )
  const [linking, setLinking] = useState<{ row: PurchasePriceRow; storeId: string } | null>(null)

  const storeOptions = (me.data?.stores ?? []).map((store) => ({
    value: store.id,
    label: `${store.number} ${store.name}`,
  }))

  return (
    <>
      <ReportHeader
        title="Artykuły w sklepach"
        freshness={overview.data && <ReportFreshness generatedAt={overview.data.documentsReportGeneratedAt} />}
      >
        Towary, które jeden z Twoich sklepów kupił drożej niż inny: cena zakupu netto z przyjęć PZ (z bonu, przed
        korektami), a nad nią dzisiejsza cena sprzedaży brutto a obok, na pomarańczowo, cena w promocji, jeśli trwa (bez
        promocji z gazetki). Towary w tych samych cenach są pominięte, a kupione tylko w jednym sklepie pokazuje widok
        „Tylko w jednym sklepie”. Różne ceny z okresu stoją pod sobą od najniższej; kliknij cenę, żeby rozwinąć dostawy
        wszystkich sklepów z fakturą i bonem. Towar na wagę ma w każdym sklepie inny kod, więc połącz go w widoku
        „Wagowe do połączenia”. Zakupy w bazie (SCAPR) są domyślnie pominięte, a pokazuje je wybór „Wszyscy” w
        Dostawcach. „Bez różnic z bazy” pomija towary, które wszystkie sklepy kupiły najtaniej z bazy (538, 88110),
        tylko w dniach z inną ceną bazy.
      </ReportHeader>

      <ReportFilters
        hint={
          !period.customError && (
            <span className="tabular-nums">
              <span className="font-medium text-foreground">{formatRange(period.range)}</span> ·{' '}
              {daysLabel(dayCount(period.range))}
              {first && (
                <>
                  {' '}
                  · {first.total.toLocaleString('pl-PL')} {first.total === 1 ? 'towar' : 'towarów'}
                </>
              )}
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
              value={period.mode}
              onChange={(next) => update({ okres: next === 'custom' ? null : MODE_PARAMS[next] })}
            />
          </FilterGroup>
          <FilterGroup legend="Data">
            <PeriodPicker period={period} update={update} max={today} lastDateLabel="Dziś" />
          </FilterGroup>
        </ReportFilterRow>
        <ReportFilterRow>
          <FilterGroup legend="Pokaż">
            <SegmentedField
              label="Pokaż"
              size="field"
              options={VIEWS}
              value={view}
              onChange={(next) => update({ widok: VIEWS.find((item) => item.value === next)?.param ?? null })}
            />
          </FilterGroup>
          {view === 'ONLY' && onlyStore && reportStores.length > 1 && (
            <FilterGroup legend="Kupione tylko w">
              <SegmentedField
                label="Kupione tylko w"
                size="field"
                options={reportStores.map((store) => ({
                  value: store.id,
                  label: store.id === storeId ? `${store.number} (ten)` : store.number,
                }))}
                value={onlyStore}
                onChange={(next) => update({ tylko: next === storeId ? null : next })}
              />
            </FilterGroup>
          )}
          <FilterGroup legend="Cadencier">
            <SegmentedField
              label="Cadencier"
              size="field"
              options={CADENCIER}
              value={cadencier}
              onChange={(next) => update({ cad: CADENCIER.find((item) => item.value === next)?.param ?? null })}
            />
          </FilterGroup>
          <FilterGroup legend="Dostawcy">
            <SegmentedField
              label="Dostawcy"
              size="field"
              options={SUPPLIERS}
              value={suppliers}
              onChange={(next) => update({ dostawcy: SUPPLIERS.find((item) => item.value === next)?.param ?? null })}
            />
          </FilterGroup>
          <FilterGroup legend="Sortuj">
            <SegmentedField
              label="Sortuj"
              size="field"
              options={SORTS}
              value={sort}
              onChange={(next) => update({ sortuj: SORTS.find((item) => item.value === next)?.param ?? null })}
            />
          </FilterGroup>
        </ReportFilterRow>
        <ReportFilterGrid>
          <FilterGroup legend="Sklepy">
            <MultiComboboxField
              label="Sklepy"
              hideLabel
              description="Kolumny raportu. Puste = wszystkie Twoje sklepy."
              options={storeOptions}
              value={stores}
              onChange={(next) => update({ sklep: next })}
            />
          </FilterGroup>
          <FilterGroup legend="Nomenklatura">
            <NomenclatureTreeField
              label="Nomenklatura"
              hideLabel
              description="Tylko wybrane rejony, rodziny albo podrodziny. Puste = wszystkie."
              options={nomenclatures.data}
              loading={nomenclatures.isPending}
              value={nomenclatureFilter}
              onChange={(codes) => update({ nom: codes })}
            />
          </FilterGroup>
        </ReportFilterGrid>
      </ReportFilters>

      <ReportToolbar
        search={
          <SearchInput
            value={search.text}
            onChange={search.setText}
            placeholder="Szukaj: nazwa, marka, EAN, ITM8 albo dostawca"
          />
        }
      >
        <ReportExportButtons
          storeId={storeId}
          disabled={!first || rows.length === 0}
          table={() => ({
            title: 'Artykuły w sklepach',
            notes: [
              `${formatRange(period.range)} · cena zakupu netto z przyjęć PZ, cena sprzedaży brutto z dziś (promocja bez gazetki)`,
              suppliers === 'WITHOUT_SCAPR'
                ? 'Bez zakupów w bazie (SCAPR)'
                : suppliers === 'WITHOUT_BASE_DIFFERENCES'
                  ? 'Bez różnic wynikających tylko z ceny bazy'
                  : null,
              first && rows.length < first.total
                ? `Wczytane towary: ${rows.length} z ${first.total} (przewiń listę, żeby dołączyć resztę)`
                : null,
            ],
            columns: [
              { header: 'EAN', value: (row) => row.ean, width: 15 },
              { header: 'Nazwa', value: (row) => row.name, width: 34 },
              { header: 'Marka', value: (row) => row.brand, width: 16 },
              { header: 'Nomenklatura', value: (row) => row.nomenclature, width: 12 },
              { header: 'Cadencier', value: (row) => (row.cadencier ? 'tak' : ''), width: 9 },
              { header: 'Różnica %', kind: 'percent', value: (row) => row.spread },
              ...(first?.stores ?? []).flatMap((store, index) => [
                {
                  header: `${store.number} sprzedaż`,
                  kind: 'money' as const,
                  value: (row: PurchasePriceRow) => comparedPrice(row.cells[index], row.cells[index]?.salePrice),
                },
                {
                  header: `${store.number} promocja`,
                  kind: 'money' as const,
                  value: (row: PurchasePriceRow) => comparedPrice(row.cells[index], row.cells[index]?.promo?.price),
                },
                {
                  header: `${store.number} zakup najniższy`,
                  kind: 'money' as const,
                  value: (row: PurchasePriceRow) =>
                    row.cells[index]?.prices.find((price) => !price.outlier)?.price ?? null,
                },
              ]),
              ...(first?.stores ?? []).map((store, index) => ({
                header: `${store.number} ceny zakupu`,
                width: 20,
                value: (row: PurchasePriceRow) =>
                  row.cells[index]?.prices.map((price) => formatPrice(price.price)).join(' / ') || null,
              })),
            ],
            rows,
          })}
        />
      </ReportToolbar>

      {period.customError ? null : report.isError && !first ? (
        <ReportError error={report.error} onRetry={() => report.refetch()} />
      ) : !first ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : rows.length === 0 ? (
        <Card className="items-center px-6 py-10 text-center">
          <p className="font-medium">
            {view === 'DIFFERENT'
              ? 'Brak towarów kupionych drożej'
              : view === 'ONLY'
                ? 'Brak towarów kupionych tylko w tym sklepie'
                : 'Brak przyjęć do pokazania'}
          </p>
          <p className="max-w-sm text-sm text-muted-foreground">
            {view === 'TO_LINK'
              ? 'Wszystkie towary na wagę z tego okresu są połączone albo kupił je tylko jeden sklep.'
              : view === 'PACK'
                ? 'W tym okresie żaden towar nie ma cen różniących się o całe opakowanie.'
                : view === 'ONLY'
                  ? 'Każdy pasujący towar tego sklepu kupił w tym okresie też inny sklep.'
                  : first.stores.length < 2
                    ? 'Wybierz co najmniej dwa sklepy, żeby porównać ceny zakupu.'
                    : 'W tym okresie wszystkie sklepy kupiły pasujące towary w tych samych cenach.'}
          </p>
          {suppliers === 'WITHOUT_SCAPR' && (
            <p className="max-w-sm text-sm text-muted-foreground">
              Zakupy w bazie są pominięte. Pokaże je „Wszyscy” w Dostawcach.
            </p>
          )}
        </Card>
      ) : (
        <div className={cn('transition-opacity duration-150', report.isPlaceholderData && 'opacity-60')}>
          <PriceTable
            storeId={storeId}
            stores={first.stores}
            rows={rows}
            canLink={canLink}
            onLink={(row, target) => setLinking({ row, storeId: target })}
          />
          <div ref={loadMore} aria-hidden />
          {report.isFetchingNextPage && <LoadingPanel className="mt-2 h-24 rounded-xl" />}
        </div>
      )}

      {linking && first && (
        <LinkDialog
          key={`${linking.row.key}:${linking.storeId}`}
          storeId={storeId}
          query={query}
          stores={first.stores}
          row={linking.row}
          targetStoreId={linking.storeId}
          canEdit={canLink}
          onClose={() => setLinking(null)}
        />
      )}
    </>
  )
}

function PriceTable({
  storeId,
  stores,
  rows,
  canLink,
  onLink,
}: {
  storeId: string
  stores: ReportStore[]
  rows: PurchasePriceRow[]
  canLink: boolean
  onLink: (row: PurchasePriceRow, storeId: string) => void
}) {
  const compared = stores.length > 1
  // Rozwinięty wiersz pokazuje dostawy we wszystkich sklepach naraz, żeby porównać je obok siebie.
  const [expanded, setExpanded] = useState<ReadonlySet<string>>(() => new Set())
  const toggle = (key: string) =>
    setExpanded((current) => {
      const next = new Set(current)
      if (next.has(key)) next.delete(key)
      else next.add(key)
      return next
    })
  return (
    <div className="overflow-x-auto rounded-xl border bg-card lg:overflow-x-visible">
      <table className="w-full border-separate border-spacing-0 text-sm">
        <thead>
          <tr className="text-left text-xs font-medium text-muted-foreground">
            <th className="top-(--chrome-top) z-10 lg:sticky rounded-tl-xl border-b bg-muted px-3 py-2">Towar</th>
            {stores.map((store) => (
              <th
                key={store.id}
                className={cn(
                  'top-(--chrome-top) z-10 lg:sticky min-w-36 border-b bg-muted py-2 text-right',
                  isCompact(stores) ? 'px-2' : 'px-3',
                )}
              >
                <span
                  className={cn('block text-sm text-foreground tabular-nums', store.id === storeId && 'font-semibold')}
                >
                  {store.number}
                </span>
                <span className="ml-auto block max-w-40 truncate font-normal" title={store.name}>
                  {store.id === storeId ? 'Ten sklep' : store.name}
                </span>
              </th>
            ))}
            {compared && (
              <th
                className="top-(--chrome-top) z-10 lg:sticky rounded-tr-xl border-b bg-muted px-3 py-2 text-right"
                title="O ile najwyższa z najniższych cen zakupu sklepów jest wyższa od najniższej"
              >
                Różnica
              </th>
            )}
          </tr>
        </thead>
        <tbody>
          {rows.map((row, index) => (
            <PriceRow
              key={row.key}
              striped={index % 2 === 1}
              storeId={storeId}
              stores={stores}
              row={row}
              expanded={expanded.has(row.key)}
              onToggle={() => toggle(row.key)}
              canLink={canLink}
              onLink={(target) => onLink(row, target)}
            />
          ))}
        </tbody>
      </table>
    </div>
  )
}

/** Od czterech kolumn sklepów węższe komórki i krótszy zapis cen, żeby promocja zmieściła się obok ceny sprzedaży. */
const isCompact = (stores: ReportStore[]) => stores.length > 3

/** Najniższa cena sklepu bez dostaw nietypowych; `null` = sklep nie kupił albo kupił tylko nietypowo. */
const cellLowest = (cell: PurchasePriceCell) => cell.prices.find((price) => !price.outlier)?.price ?? null

function PriceRow({
  striped,
  storeId,
  stores,
  row,
  expanded,
  onToggle,
  canLink,
  onLink,
}: {
  striped: boolean
  storeId: string
  stores: ReportStore[]
  row: PurchasePriceRow
  expanded: boolean
  onToggle: () => void
  canLink: boolean
  onLink: (storeId: string) => void
}) {
  const lowestPrices = row.cells.map(cellLowest).filter((price) => price != null)
  // Przy podejrzeniu innego opakowania nie pokazujemy, kto kupuje taniej: ceny są nieporównywalne.
  const lowest = lowestPrices.length > 1 && !row.packSuspect ? Math.min(...lowestPrices) : null
  const linkSource = row.cells.find((cell) => cell.itm8 && !cell.formerCode && cell.prices.length > 0)
  const bought = row.cells.some((cell) => cell.prices.length > 0)
  const showDeliveries = expanded && bought
  // Rozwinięte dostawy są w osobnym wierszu tabeli, żeby we wszystkich sklepach zaczynały się na tej samej wysokości,
  // bez względu na to, ile cen i dopisków ma komórka nad nimi.
  const cellBorder = showDeliveries ? '' : 'border-b'

  return (
    <Fragment>
      <tr className={cn('align-top', striped && 'bg-muted/40')}>
        <td className={cn(cellBorder, 'px-3 py-2')}>
          <div className="flex items-start gap-1.5">
            <div className="min-w-0">
              <p className="font-mono text-xs text-muted-foreground tabular-nums">{row.ean ?? 'bez EAN'}</p>
              <p
                className={cn('flex items-baseline gap-1.5', isCompact(stores) ? 'max-w-52' : 'max-w-80')}
                title={[row.name, row.brand].filter(Boolean).join(' · ') || undefined}
              >
                <span className="min-w-0 truncate font-medium">{row.name ?? 'Brak nazwy w kartotece'}</span>
                {row.brand && <span className="max-w-24 shrink-0 truncate text-muted-foreground">{row.brand}</span>}
              </p>
              {row.weighted && (
                <span className="mt-0.5 inline-block rounded-md bg-sky-200 px-1.5 text-xs font-medium text-sky-950 dark:bg-sky-900 dark:text-sky-100">
                  {row.linked ? 'na wagę · połączony' : 'na wagę'}
                </span>
              )}
            </div>
            <div className="ml-auto flex shrink-0 items-center">
              {row.linked && linkSource && (
                <Button
                  variant="ghost"
                  size="icon-sm"
                  aria-label="Połączenia artykułu"
                  title="Połączone artykuły sklepów"
                  onClick={() => onLink(linkSource.storeId)}
                >
                  <Link2Icon />
                </Button>
              )}
              {bought && (
                <Button
                  variant="ghost"
                  size="icon-sm"
                  aria-expanded={expanded}
                  aria-label={expanded ? 'Zwiń dostawy' : 'Pokaż dostawy we wszystkich sklepach'}
                  title={expanded ? 'Zwiń dostawy' : 'Pokaż dostawy we wszystkich sklepach'}
                  onClick={onToggle}
                >
                  <ChevronDownIcon
                    className={cn('transition-transform duration-150 ease-out', expanded && 'rotate-180')}
                  />
                </Button>
              )}
            </div>
          </div>
        </td>
        {stores.map((store) => {
          const cell = row.cells.find((item) => item.storeId === store.id)!
          return (
            <td key={store.id} className={cn(cellBorder, 'py-2 text-right', isCompact(stores) ? 'px-2' : 'px-3')}>
              <StoreCell
                store={store}
                row={row}
                cell={cell}
                lowest={lowest}
                expanded={expanded}
                onToggle={onToggle}
                compact={isCompact(stores)}
                linkable={canLink && row.weighted && !cell.itm8 && linkSource != null && stores.length > 1}
                onLink={() => onLink(store.id)}
              />
            </td>
          )
        })}
        {stores.length > 1 && (
          <td className={cn(cellBorder, 'px-3 py-2 text-right tabular-nums')}>
            {row.packSuspect ? (
              <span
                className="rounded-md bg-amber-200 px-1.5 py-0.5 text-xs font-medium whitespace-nowrap text-amber-950 dark:bg-amber-900 dark:text-amber-100"
                title="Ceny sklepów różnią się mniej więcej całą wielokrotnością (2, 4, 6, 12…). Najpewniej jeden sklep przyjmuje opakowanie zbiorcze jako sztukę."
              >
                sprawdź opakowanie
              </span>
            ) : (
              <Spread value={row.spread} />
            )}
          </td>
        )}
      </tr>
      {showDeliveries && (
        <tr className={cn('align-top', striped && 'bg-muted/40')}>
          <td className="border-b px-3 pb-2" />
          {stores.map((store) => {
            const cell = row.cells.find((item) => item.storeId === store.id)!
            return (
              <td key={store.id} className={cn('border-b pb-2', isCompact(stores) ? 'px-2' : 'px-3')}>
                {cell.prices.length > 0 && (
                  <DeliveryList storeId={storeId} documentStoreId={store.id} prices={cell.prices} />
                )}
              </td>
            )
          })}
          {stores.length > 1 && <td className="border-b px-3 pb-2" />}
        </tr>
      )}
    </Fragment>
  )
}

function StoreCell({
  store,
  row,
  cell,
  lowest,
  expanded,
  onToggle,
  compact,
  linkable,
  onLink,
}: {
  store: ReportStore
  row: PurchasePriceRow
  cell: PurchasePriceCell
  lowest: number | null
  expanded: boolean
  onToggle: () => void
  /** Wiele kolumn sklepów: krótszy zapis cen. */
  compact: boolean
  linkable: boolean
  onLink: () => void
}) {
  // Statystyki artykułu w sklepie tej kolumny (jego kartoteka, sprzedaż i dostawy). Towar pod dawnym kodem ich nie ma:
  // karta tego ITM8 pokazałaby artykuł, który ma ten kod w kartotece.
  const stats =
    cell.itm8 && !cell.formerCode ? (
      <ArticleStatsButton
        storeId={store.id}
        article={{ itm8: cell.itm8, name: cell.name ?? row.name, ean: row.ean, brand: cell.brand ?? row.brand }}
        label={`Statystyki artykułu w sklepie ${store.number}`}
      />
    ) : null

  if (cell.prices.length === 0) {
    if (linkable) {
      return (
        <Button variant="outline" size="sm" onClick={onLink} title="Ten sam towar ma w tym sklepie inny kod">
          <Link2Icon />
          Połącz
        </Button>
      )
    }
    return (
      <div className="flex flex-col items-end gap-1">
        <SalePrice cell={cell} compact={compact} />
        <div className="flex items-center gap-1 px-1.5">
          {stats}
          <span
            className="text-muted-foreground"
            title={cell.itm8 ? 'Artykuł bez zakupu w tym okresie (albo tylko od pominiętych dostawców)' : undefined}
          >
            {cell.itm8 ? 'brak zakupu' : '—'}
          </span>
        </div>
      </div>
    )
  }
  const cheapest = cellLowest(cell)
  return (
    <div className="flex flex-col items-end gap-0.5">
      <SalePrice cell={cell} compact={compact} />
      <div className="flex items-start gap-1">
        {stats}
        <span className="pt-1 text-xs text-muted-foreground">zakup</span>
        <div className="flex flex-col items-end gap-0.5">
          {cell.prices.map((price) => (
            <PriceButton
              key={price.price}
              price={price}
              best={!price.outlier && lowest != null && price.price === lowest}
              expanded={expanded}
              onToggle={onToggle}
            />
          ))}
        </div>
      </div>
      {lowest != null && cheapest != null && cheapest > lowest && (
        <span className="text-xs text-red-700 tabular-nums dark:text-red-400">
          +{formatPercent(Math.round(((cheapest - lowest) / lowest) * 1000) / 10)}
        </span>
      )}
      <PackNote factor={cell.packFactor} />
      {cell.cadencierPrice != null && (
        <span
          className={cn(
            'text-xs tabular-nums',
            cheapest != null && cheapest > comparedPrice(cell, cell.cadencierPrice)! + 0.005
              ? 'text-red-700 dark:text-red-400'
              : 'text-muted-foreground',
          )}
          title="Cena zakupu z cadencier tego sklepu (za sztukę porównania)"
        >
          cad. {priceLabel(comparedPrice(cell, cell.cadencierPrice)!)}
        </span>
      )}
      {cell.formerCode && cell.itm8 && (
        <span
          className="max-w-40 truncate text-xs text-amber-800 dark:text-amber-300"
          title={`Kod ${shortItm8(cell.itm8)} ma (albo miał) w kartotece inny towar, a przyjęcie jest na ten towar`}
        >
          dawny kod {shortItm8(cell.itm8)}
        </span>
      )}
      {(row.linked || (cell.packFactor ?? 1) !== 1) && cell.name && cell.name !== row.name && (
        <span className="max-w-40 truncate text-xs text-muted-foreground" title={cell.name}>
          {cell.name}
        </span>
      )}
    </div>
  )
}

/** Cena sztuki sklepu (sprzedaż, cadencier) w jednostce porównania (sklep z 4-pakiem jako sztuką: cena 4-paku ÷ 4). */
const comparedPrice = (cell: PurchasePriceCell | undefined, price: number | null | undefined) =>
  cell == null || price == null ? null : price / (cell.packFactor ?? 1)

/**
 * Cena sprzedaży nad cenami zakupu: katalogowa, a obok promocja trwająca dziś (spoza gazetki). Przy promocji klient
 * płaci cenę z plakietki, więc katalogowa schodzi na drugi plan. {@code compact}: wiele kolumn sklepów, bez podpisu,
 * żeby promocja zmieściła się obok ceny.
 */
function SalePrice({ cell, compact }: { cell: PurchasePriceCell; compact: boolean }) {
  const price = comparedPrice(cell, cell.salePrice)
  const promo = comparedPrice(cell, cell.promo?.price)
  if (price == null) return null
  return (
    <div className="relative flex flex-wrap items-center justify-end gap-x-1.5 gap-y-0.5 px-1.5 whitespace-nowrap tabular-nums">
      <span className={cn('text-xs text-muted-foreground', compact && 'sr-only')}>sprz.</span>
      <span
        className={cn(promo != null && 'text-muted-foreground')}
        title="Cena sprzedaży brutto z kartoteki, bez promocji"
      >
        {priceLabel(price)}
      </span>
      {promo != null && (
        <span
          className="inline-flex items-center gap-1 rounded-md bg-orange-200 px-1.5 font-medium text-orange-950 dark:bg-orange-900 dark:text-orange-100"
          title={promoTitle(cell.promo!)}
        >
          <TagIcon aria-label="Promocja" className="size-3" />
          {priceLabel(promo)}
        </span>
      )}
    </div>
  )
}

const promoTitle = ({ from, to }: NonNullable<PurchasePriceCell['promo']>) =>
  ['Promocja spoza gazetki', from && `od ${formatDocumentDate(from)}`, to && `do ${formatDocumentDate(to)}`]
    .filter(Boolean)
    .join(' ')

const factorFormat = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 3 })

/**
 * Sklep przyjmuje towar w innym opakowaniu niż pierwszy sklep wiersza (z multikodów z liczbą sztuk): ceny w komórce
 * są przeliczone na sztukę porównania.
 */
function PackNote({ factor }: { factor: number | null }) {
  if (factor == null || factor === 1) return null
  const label = factor > 1 ? `opak. ${factorFormat.format(factor)} szt.` : `1/${factorFormat.format(1 / factor)} opak.`
  return (
    <span
      className="rounded-md bg-sky-200 px-1.5 text-xs font-medium whitespace-nowrap text-sky-950 dark:bg-sky-900 dark:text-sky-100"
      title={
        factor > 1
          ? `Ten sklep przyjmuje opakowanie ${factorFormat.format(factor)} szt. jako jedną sztukę (multikod z liczbą sztuk). Cena przeliczona na sztukę.`
          : `Ten sklep przyjmuje pojedynczą sztukę, a porównanie jest za opakowanie ${factorFormat.format(1 / factor)} szt. Cena przeliczona na opakowanie.`
      }
    >
      {label} · przeliczone
    </span>
  )
}

const OUTLIER_TITLE =
  'Co najmniej 3 razy taniej niż pozostałe dostawy tego sklepu (gratis rozpisany na bonie, krótki termin albo błąd). Nie liczy się do porównania sklepów.'

/** Cena w komórce: kliknięcie rozwija dostawy całego wiersza (we wszystkich sklepach naraz). */
function PriceButton({
  price,
  best,
  expanded,
  onToggle,
}: {
  price: PurchasePricePrice
  best: boolean
  expanded: boolean
  onToggle: () => void
}) {
  const latest = price.deliveries[0]
  return (
    <button
      type="button"
      aria-expanded={expanded}
      onClick={onToggle}
      className={cn(
        'inline-flex items-center gap-1 rounded-md px-1.5 py-0.5 font-medium whitespace-nowrap tabular-nums hover:bg-foreground/10',
        best && 'bg-emerald-200 text-emerald-950 hover:bg-emerald-300 dark:bg-emerald-900 dark:text-emerald-100',
        price.outlier && 'font-normal text-muted-foreground',
      )}
      title={
        price.outlier
          ? OUTLIER_TITLE
          : `Ostatnio ${formatDocumentDate(latest.date)}, ${latest.supplierName ?? latest.supplierCode ?? 'dostawca nieznany'}`
      }
    >
      {price.outlier && (
        <span className="rounded bg-amber-200 px-1 text-[0.7rem] font-medium text-amber-950 dark:bg-amber-900 dark:text-amber-100">
          nietypowa
        </span>
      )}
      {priceLabel(price.price)}
      {price.deliveries.length > 1 && (
        <span className="text-xs font-normal opacity-70">×{price.deliveries.length}</span>
      )}
      <ChevronDownIcon
        className={cn('size-3 opacity-60 transition-transform duration-150 ease-out', expanded && 'rotate-180')}
      />
    </button>
  )
}

/** Dostawy sklepu z rozwiniętego wiersza, od najnowszej: faktura, bon, a w bieżącym sklepie samo przyjęcie. */
function DeliveryList({
  storeId,
  documentStoreId,
  prices,
}: {
  storeId: string
  documentStoreId: string
  prices: PurchasePricePrice[]
}) {
  const navigate = useNavigate()
  const deliveries = prices
    .flatMap((price) => price.deliveries.map((delivery) => ({ delivery, price })))
    .sort(
      (a, b) =>
        b.delivery.date.localeCompare(a.delivery.date) ||
        b.delivery.number.length - a.delivery.number.length ||
        b.delivery.number.localeCompare(a.delivery.number),
    )
  const open = (delivery: PurchasePriceDelivery, kind: 'delivery-note' | 'invoice') =>
    openPdfInTab(purchasePriceFilePath(storeId, documentStoreId, delivery.documentId, kind)).catch((error) =>
      toast.error(
        error instanceof ApiError
          ? error.message
          : kind === 'invoice'
            ? 'Nie udało się otworzyć faktury'
            : 'Nie udało się otworzyć bonu',
      ),
    )
  return (
    <ul className="w-full min-w-52 divide-y border-t text-left text-xs">
      {deliveries.map(({ delivery, price }) => (
        <li
          key={delivery.documentId}
          className={cn('py-1.5', price.outlier && 'text-muted-foreground')}
          title={price.outlier ? OUTLIER_TITLE : undefined}
        >
          <div className="flex items-baseline justify-between gap-2 tabular-nums">
            <span className="font-medium text-foreground">
              {formatDocumentDate(delivery.date)} · bon {bonNumber(delivery.number)}
            </span>
            <span className={cn('font-medium', !price.outlier && 'text-foreground')}>{priceLabel(price.price)}</span>
          </div>
          <div className="truncate text-muted-foreground" title={delivery.supplierName ?? undefined}>
            {delivery.supplierName ?? delivery.supplierCode ?? 'Dostawca nieznany'}
          </div>
          <div className="flex items-center justify-between gap-2 text-muted-foreground tabular-nums">
            <span>
              {formatQuantity(delivery.quantity)} × {priceLabel(delivery.price)}
              {delivery.packFactor !== 1 && ` (opak. ${factorFormat.format(delivery.packFactor)} szt.)`}
            </span>
            <span className="-my-0.5 flex shrink-0">
              <Button
                variant="ghost"
                size="icon-xs"
                disabled={!delivery.invoiceId}
                aria-label={delivery.invoiceId ? `Faktura ${delivery.invoiceNumber ?? ''}` : 'Brak faktury KSeF'}
                title={delivery.invoiceId ? `Faktura ${delivery.invoiceNumber ?? ''}` : 'Brak faktury KSeF'}
                onClick={() => void open(delivery, 'invoice')}
              >
                <FileTextIcon />
              </Button>
              <Button
                variant="ghost"
                size="icon-xs"
                aria-label="Bon dostawy"
                title="Bon dostawy"
                onClick={() => void open(delivery, 'delivery-note')}
              >
                <ReceiptTextIcon />
              </Button>
              {documentStoreId === storeId && (
                <Button
                  variant="ghost"
                  size="icon-xs"
                  aria-label="Otwórz przyjęcie"
                  title="Otwórz przyjęcie"
                  onClick={() => navigate(documentPaths.document('PZ', delivery.documentId))}
                >
                  <SquareArrowOutUpRightIcon />
                </Button>
              )}
              {documentStoreId === storeId && (
                <OpenDeliveryInDataEntry documentId={delivery.documentId} label={null} variant="ghost" size="icon-xs" />
              )}
            </span>
          </div>
        </li>
      ))}
    </ul>
  )
}

function Spread({ value }: { value: number | null }) {
  if (value == null) return <span className="text-muted-foreground">—</span>
  if (value === 0) return <span className="text-muted-foreground">równe</span>
  return (
    <span
      className={cn(
        'rounded-md px-1.5 py-0.5 font-medium',
        value >= 10
          ? 'bg-red-200 text-red-950 dark:bg-red-900 dark:text-red-100'
          : value >= 3
            ? 'bg-amber-200 text-amber-950 dark:bg-amber-900 dark:text-amber-100'
            : 'text-muted-foreground',
      )}
    >
      +{formatPercent(value)}
    </span>
  )
}

/** Okno łączenia artykułu wiersza z artykułem innego sklepu; kandydatów podaje serwer, bo raport ma strony. */
function LinkDialog({
  storeId,
  query,
  stores,
  row,
  targetStoreId,
  canEdit,
  onClose,
}: {
  storeId: string
  query: PurchasePriceQuery
  stores: ReportStore[]
  row: PurchasePriceRow
  targetStoreId: string
  canEdit: boolean
  onClose: () => void
}) {
  const storeOf = (id: string): LinkStore => stores.find((store) => store.id === id)!
  // Źródło: artykuł sklepu z zakupem, inny niż sklep, w którym brakuje odpowiednika.
  const source =
    row.cells.find(
      (cell) => cell.itm8 && !cell.formerCode && cell.prices.length > 0 && cell.storeId !== targetStoreId,
    ) ?? row.cells.find((cell) => cell.itm8 && !cell.formerCode)!
  const candidates = usePurchasePriceLinkCandidates(storeId, query, { storeId: source.storeId, itm8: source.itm8! })

  const linked: ExistingLink[] = row.cells
    .filter((cell) => cell.storeId !== source.storeId && cell.itm8 && cell.linkId)
    .map((cell) => ({
      store: storeOf(cell.storeId),
      item: { itm8: cell.itm8!, name: cell.name ?? `ITM8 ${shortItm8(cell.itm8!)}`, brand: cell.brand },
      linkId: cell.linkId!,
    }))
  const targets = (candidates.data ?? [])
    .map((target) => ({ store: storeOf(target.storeId), candidates: target.candidates }))
    // Sklep, przy którym kliknięto „Połącz”, pierwszy.
    .sort((a, b) => Number(b.store.id === targetStoreId) - Number(a.store.id === targetStoreId))

  return (
    <ArticleLinkDialog
      storeId={storeId}
      open
      onOpenChange={(open) => !open && onClose()}
      source={{
        store: storeOf(source.storeId),
        item: {
          itm8: source.itm8!,
          name: source.name ?? row.name,
          brand: source.brand ?? row.brand,
          nomenclature: row.nomenclature ?? '',
        },
      }}
      linked={linked}
      targets={targets}
      canEdit={canEdit}
      loading={candidates.isPending}
    />
  )
}

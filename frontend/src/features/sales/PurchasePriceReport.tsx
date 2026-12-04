import { useMemo, useState } from 'react'
import { ChevronDownIcon, FileTextIcon, Link2Icon, ReceiptTextIcon, SquareArrowOutUpRightIcon } from 'lucide-react'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'

import { BackLink } from '@/components/BackLink'
import { MultiComboboxField, NomenclatureTreeField, SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { ReportFreshness } from '@/components/ReportFreshness'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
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
import { salesPaths } from '@/features/sales/paths'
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
  PurchasePriceRow,
  PurchasePriceSort,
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

const VIEWS: { value: PurchasePriceView; param: string | null; label: string }[] = [
  { value: 'ALL', param: null, label: 'Wszystko' },
  { value: 'COMPARED', param: 'w-kilku', label: 'W kilku sklepach' },
  { value: 'DIFFERENT', param: 'rozne-ceny', label: 'Różne ceny' },
  { value: 'TO_LINK', param: 'do-polaczenia', label: 'Wagowe do połączenia' },
  { value: 'PACK', param: 'opakowanie', label: 'Sprawdź opakowanie' },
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
 * Porównanie cen zakupu: towar w wierszu (EAN z lewej), sklep użytkownika w kolumnie, a w komórce ceny zakupu netto
 * z przyjęć PZ okresu od najniższej, każda z fakturą i bonem. Towar wagowy (rejony 32-35) ma w każdym sklepie inny kod,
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
  const view = VIEWS.find((item) => item.param === params.get('widok'))?.value ?? 'ALL'
  const sort = SORTS.find((item) => item.param === params.get('sortuj'))?.value ?? 'NAME'
  const cadencier = CADENCIER.find((item) => item.param === params.get('cad'))?.value ?? 'ALL'

  const query: PurchasePriceQuery = {
    range: period.range,
    stores,
    query: search.debounced,
    nomenclatures: nomenclatureFilter,
    view,
    cadencier,
    sort,
  }
  const report = usePurchasePrices(storeId, query, !period.customError)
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
      <span data-wide-page hidden />
      <BackLink to={salesPaths.overview}>Wszystkie raporty</BackLink>

      <div className="mb-1 flex flex-wrap items-center gap-x-3 gap-y-1">
        <h2 className="text-xl font-semibold tracking-tight">Ceny zakupu w sklepach</h2>
        {overview.data && <ReportFreshness generatedAt={overview.data.documentsReportGeneratedAt} />}
      </div>
      <p className="mb-4 max-w-3xl text-sm text-muted-foreground">
        Cena zakupu netto z przyjęć PZ (z bonu, przed korektami) w każdym Twoim sklepie. Różne ceny z okresu stoją pod
        sobą od najniższej; kliknij cenę, żeby otworzyć fakturę albo bon. Towar na wagę ma w każdym sklepie inny kod,
        więc połącz go ikoną łańcucha.
      </p>

      <Card className="mb-4 gap-4 p-4">
        <div className="grid gap-3 lg:grid-cols-3">
          <SearchInput
            value={search.text}
            onChange={search.setText}
            placeholder="Szukaj: nazwa, EAN, ITM8 albo dostawca"
            className="lg:col-span-3"
          />
          <MultiComboboxField
            label="Sklepy"
            description="Kolumny raportu. Puste = wszystkie Twoje sklepy."
            options={storeOptions}
            value={stores}
            onChange={(next) => update({ sklep: next })}
          />
          <NomenclatureTreeField
            label="Nomenklatura"
            description="Tylko wybrane rejony, rodziny albo podrodziny. Puste = wszystkie."
            options={nomenclatures.data}
            loading={nomenclatures.isPending}
            value={nomenclatureFilter}
            onChange={(codes) => update({ nom: codes })}
          />
        </div>

        <div className="flex flex-wrap items-start gap-x-6 gap-y-3">
          <SegmentedField
            label="Pokaż"
            options={VIEWS}
            value={view}
            onChange={(next) => update({ widok: VIEWS.find((item) => item.value === next)?.param ?? null })}
          />
          <SegmentedField
            label="Cadencier"
            options={CADENCIER}
            value={cadencier}
            onChange={(next) => update({ cad: CADENCIER.find((item) => item.value === next)?.param ?? null })}
          />
          <SegmentedField
            label="Sortuj"
            options={SORTS}
            value={sort}
            onChange={(next) => update({ sortuj: SORTS.find((item) => item.value === next)?.param ?? null })}
          />
        </div>

        <div className="flex flex-wrap items-start gap-x-6 gap-y-3">
          <SegmentedField
            label="Okres"
            options={PERIOD_MODES}
            value={period.mode}
            onChange={(next) => update({ okres: next === 'custom' ? null : MODE_PARAMS[next] })}
          />
          <PeriodPicker period={period} update={update} max={today} lastDateLabel="Dziś" />
        </div>

        {!period.customError && (
          <p className="border-t pt-4 text-sm tabular-nums">
            <span className="font-medium">{formatRange(period.range)}</span>
            <span className="text-muted-foreground"> · {daysLabel(dayCount(period.range))}</span>
            {first && (
              <span className="text-muted-foreground">
                {' '}
                · {first.total.toLocaleString('pl-PL')} {first.total === 1 ? 'towar' : 'towarów'}
              </span>
            )}
          </p>
        )}
      </Card>

      {period.customError ? null : report.isError && !first ? (
        <Card className="items-center px-6 py-10 text-center">
          <p className="font-medium">Nie udało się policzyć raportu</p>
          <Button variant="outline" onClick={() => report.refetch()}>
            Spróbuj ponownie
          </Button>
        </Card>
      ) : !first ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : rows.length === 0 ? (
        <Card className="items-center px-6 py-10 text-center">
          <p className="font-medium">Brak przyjęć do pokazania</p>
          <p className="max-w-sm text-sm text-muted-foreground">
            {view === 'TO_LINK'
              ? 'Wszystkie towary na wagę z tego okresu są połączone albo kupił je tylko jeden sklep.'
              : 'W tym okresie nie ma przyjęć PZ pasujących do filtrów.'}
          </p>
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
  return (
    <div className="overflow-x-auto rounded-xl border bg-card lg:overflow-x-visible">
      <table className="w-full border-separate border-spacing-0 text-sm">
        <thead>
          <tr className="text-left text-xs font-medium text-muted-foreground">
            <th className="sticky top-(--chrome-top) z-10 rounded-tl-xl border-b bg-muted px-3 py-2">Towar</th>
            {stores.map((store) => (
              <th
                key={store.id}
                className="sticky top-(--chrome-top) z-10 min-w-36 border-b bg-muted px-3 py-2 text-right"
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
                className="sticky top-(--chrome-top) z-10 rounded-tr-xl border-b bg-muted px-3 py-2 text-right"
                title="O ile najwyższa z najniższych cen sklepów jest wyższa od najniższej"
              >
                Różnica
              </th>
            )}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <PriceRow
              key={row.key}
              storeId={storeId}
              stores={stores}
              row={row}
              canLink={canLink}
              onLink={(target) => onLink(row, target)}
            />
          ))}
        </tbody>
      </table>
    </div>
  )
}

function PriceRow({
  storeId,
  stores,
  row,
  canLink,
  onLink,
}: {
  storeId: string
  stores: ReportStore[]
  row: PurchasePriceRow
  canLink: boolean
  onLink: (storeId: string) => void
}) {
  const bought = row.cells.filter((cell) => cell.prices.length > 0)
  // Przy podejrzeniu innego opakowania nie pokazujemy, kto kupuje taniej: ceny są nieporównywalne.
  const lowest = bought.length > 1 && !row.packSuspect ? Math.min(...bought.map((cell) => cell.prices[0].price)) : null
  const own = row.cells.find((cell) => cell.storeId === storeId && cell.itm8)
  const statsArticle = own ?? row.cells.find((cell) => cell.itm8)
  const linkSource = row.cells.find((cell) => cell.itm8 && cell.prices.length > 0)

  return (
    <tr className="align-top even:bg-muted/40">
      <td className="border-b px-3 py-2">
        <div className="flex items-start gap-1.5">
          <div className="min-w-0">
            <p className="font-mono text-xs text-muted-foreground tabular-nums">{row.ean ?? 'bez EAN'}</p>
            <p className="max-w-80 truncate font-medium" title={row.name ?? undefined}>
              {row.name ?? 'Brak nazwy w kartotece'}
            </p>
            {row.weighted && (
              <span className="mt-0.5 inline-block rounded-md bg-sky-200 px-1.5 text-xs font-medium text-sky-950 dark:bg-sky-900 dark:text-sky-100">
                {row.linked ? 'na wagę · połączony' : 'na wagę'}
              </span>
            )}
          </div>
          <div className="ml-auto flex shrink-0 items-center">
            {statsArticle?.itm8 && (
              <ArticleStatsButton
                article={{ itm8: statsArticle.itm8, name: statsArticle.name ?? row.name, ean: row.ean }}
                foreign={statsArticle.storeId !== storeId}
              />
            )}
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
          </div>
        </div>
      </td>
      {stores.map((store) => {
        const cell = row.cells.find((item) => item.storeId === store.id)!
        return (
          <td key={store.id} className="border-b px-3 py-2 text-right">
            <StoreCell
              storeId={storeId}
              documentStoreId={store.id}
              row={row}
              cell={cell}
              lowest={lowest}
              linkable={canLink && row.weighted && !cell.itm8 && linkSource != null && stores.length > 1}
              onLink={() => onLink(store.id)}
            />
          </td>
        )
      })}
      {stores.length > 1 && (
        <td className="border-b px-3 py-2 text-right tabular-nums">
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
  )
}

function StoreCell({
  storeId,
  documentStoreId,
  row,
  cell,
  lowest,
  linkable,
  onLink,
}: {
  storeId: string
  documentStoreId: string
  row: PurchasePriceRow
  cell: PurchasePriceCell
  lowest: number | null
  linkable: boolean
  onLink: () => void
}) {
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
      <span
        className="text-muted-foreground"
        title={cell.itm8 ? 'Połączony artykuł bez zakupu w tym okresie' : undefined}
      >
        {cell.itm8 ? 'brak zakupu' : '—'}
      </span>
    )
  }
  const cheapest = cell.prices[0].price
  return (
    <div className="flex flex-col items-end gap-0.5">
      {cell.prices.map((price, index) => (
        <PriceButton
          key={price.price}
          storeId={storeId}
          documentStoreId={documentStoreId}
          price={price.price}
          deliveries={price.deliveries}
          best={index === 0 && lowest != null && price.price === lowest}
        />
      ))}
      {lowest != null && cheapest > lowest && (
        <span className="text-xs text-red-700 tabular-nums dark:text-red-400">
          +{formatPercent(Math.round(((cheapest - lowest) / lowest) * 1000) / 10)}
        </span>
      )}
      <PackNote factor={cell.packFactor} />
      {cell.cadencierPrice != null && (
        <span
          className={cn(
            'text-xs tabular-nums',
            cheapest > comparedCadencier(cell) + 0.005 ? 'text-red-700 dark:text-red-400' : 'text-muted-foreground',
          )}
          title="Cena zakupu z cadencier tego sklepu (za sztukę porównania)"
        >
          cad. {priceLabel(comparedCadencier(cell))}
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

/** Cena z cadencier w jednostce porównania (sklep z 4-pakiem jako sztuką: cena 4-paku ÷ 4). */
const comparedCadencier = (cell: PurchasePriceCell) => cell.cadencierPrice! / (cell.packFactor ?? 1)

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

/** Cena z menu przyjęć: faktura i bon każdego przyjęcia z tą ceną, a w bieżącym sklepie też samo przyjęcie. */
function PriceButton({
  storeId,
  documentStoreId,
  price,
  deliveries,
  best,
}: {
  storeId: string
  documentStoreId: string
  price: number
  deliveries: PurchasePriceDelivery[]
  best: boolean
}) {
  const navigate = useNavigate()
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
  const latest = deliveries[0]
  return (
    <DropdownMenu>
      <DropdownMenuTrigger
        render={
          <button
            type="button"
            className={cn(
              'inline-flex items-center gap-1 rounded-md px-1.5 py-0.5 font-medium tabular-nums hover:bg-foreground/10',
              best && 'bg-emerald-200 text-emerald-950 hover:bg-emerald-300 dark:bg-emerald-900 dark:text-emerald-100',
            )}
            title={`Ostatnio ${formatDocumentDate(latest.date)}, ${latest.supplierName ?? latest.supplierCode ?? 'dostawca nieznany'}`}
          />
        }
      >
        {priceLabel(price)}
        {deliveries.length > 1 && <span className="text-xs font-normal opacity-70">×{deliveries.length}</span>}
        <ChevronDownIcon className="size-3 opacity-60" />
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="max-h-96 min-w-72">
        {deliveries.map((delivery, index) => (
          <DropdownMenuGroup key={delivery.documentId}>
            {index > 0 && <DropdownMenuSeparator />}
            <DropdownMenuLabel className="font-normal">
              <span className="block font-medium text-foreground tabular-nums">
                {formatDocumentDate(delivery.date)} · bon {bonNumber(delivery.number)}
              </span>
              <span className="block text-xs tabular-nums">
                {delivery.supplierName ?? delivery.supplierCode ?? 'Dostawca nieznany'} ·{' '}
                {formatQuantity(delivery.quantity)} × {priceLabel(delivery.price)}
                {delivery.packFactor !== 1 && ` (opak. ${factorFormat.format(delivery.packFactor)} szt.)`}
              </span>
            </DropdownMenuLabel>
            <DropdownMenuItem disabled={!delivery.invoiceId} onClick={() => void open(delivery, 'invoice')}>
              <FileTextIcon />
              {delivery.invoiceId ? `Faktura ${delivery.invoiceNumber ?? ''}` : 'Brak faktury KSeF'}
            </DropdownMenuItem>
            <DropdownMenuItem onClick={() => void open(delivery, 'delivery-note')}>
              <ReceiptTextIcon />
              Bon dostawy
            </DropdownMenuItem>
            {documentStoreId === storeId && (
              <DropdownMenuItem onClick={() => navigate(documentPaths.document('PZ', delivery.documentId))}>
                <SquareArrowOutUpRightIcon />
                Otwórz przyjęcie
              </DropdownMenuItem>
            )}
          </DropdownMenuGroup>
        ))}
      </DropdownMenuContent>
    </DropdownMenu>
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
    row.cells.find((cell) => cell.itm8 && cell.prices.length > 0 && cell.storeId !== targetStoreId) ??
    row.cells.find((cell) => cell.itm8)!
  const candidates = usePurchasePriceLinkCandidates(storeId, query, { storeId: source.storeId, itm8: source.itm8! })

  const linked: ExistingLink[] = row.cells
    .filter((cell) => cell.storeId !== source.storeId && cell.itm8 && cell.linkId)
    .map((cell) => ({
      store: storeOf(cell.storeId),
      item: { itm8: cell.itm8!, name: cell.name ?? `ITM8 ${shortItm8(cell.itm8!)}` },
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
      source={{ store: storeOf(source.storeId), item: { itm8: source.itm8!, name: source.name ?? row.name } }}
      linked={linked}
      targets={targets}
      canEdit={canEdit}
      loading={candidates.isPending}
    />
  )
}

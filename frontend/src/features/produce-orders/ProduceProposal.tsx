import { Fragment, useMemo, useState } from 'react'
import { ChevronRightIcon } from 'lucide-react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { DateField, SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { SortableHead } from '@/components/SortableHead'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { formatDocumentDate, formatMoney, formatQuantity } from '@/features/documents/format'
import {
  produceOrderPaths,
  type ProduceOrderDates,
  useChangeProduceOrderSettings,
  useDeliveryDays,
  useProduceProposal,
} from '@/features/produce-orders/api'
import {
  amount,
  CATEGORIES,
  CATEGORY_LABELS,
  errorText,
  FLAGS,
  nextDeliveryDay,
  nextDeliveryDays,
  unit,
} from '@/features/produce-orders/format'
import { DeliveryDaysDialog } from '@/features/produce-orders/DeliveryDaysDialog'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ReportExportButtons } from '@/features/sales/report-export'
import {
  FilterSwitch,
  ReportEmpty,
  ReportError,
  ReportFilterRow,
  ReportFilters,
  ReportStats,
  ReportToolbar,
} from '@/features/sales/report-layout'
import { FilterGroup, formatPercent, StatTile } from '@/features/sales/report-parts'
import { useReportParams } from '@/features/sales/report-period'
import { addDays, formatShortDate, todayIso } from '@/lib/dates'
import { matchesSearch } from '@/lib/search'
import { nextSort, type SortAccessors, sortRows, type SortState } from '@/lib/table-sort'
import type { ProduceDeliveryDay, ProduceOrderItem, ProduceOrderProposal } from '@/lib/types'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

const ALL = 'ALL'
const MAX_DAYS = 14
const MAX_PAST_DAYS = 180
/** Tyle dni przed zamówieniem może się kończyć sprzedaż (święto i dzień bez raportu); starsza dostaje ostrzeżenie. */
const MAX_SALES_AGE = 3

type SortKey = 'name' | 'quantity' | 'forecast' | 'season' | 'loss' | 'value'

const ACCESSORS: SortAccessors<ProduceOrderItem, SortKey> = {
  name: (item) => item.name,
  quantity: (item) => item.quantity,
  forecast: (item) => item.forecast,
  season: (item) => item.seasonFactor,
  loss: (item) => item.lossValue,
  value: (item) => item.value,
}

const rowKey = (item: ProduceOrderItem) => `${item.kindId}:${item.kilograms}`
const factor = (value: number) => `× ${formatQuantity(value)}`

/**
 * Daty z adresu. Zmiana zamówienia albo dostawy zdejmuje późniejsze daty, więc wracają one do domyślnych: dostawa
 * w najbliższy dzień dostaw po zamówieniu i następna dostawa po niej.
 */
function useOrderDates(exceptions: ProduceDeliveryDay[]) {
  const { params, update } = useReportParams()
  const orderDate = params.get('zamowienie') ?? todayIso()
  const deliveryDate = params.get('dostawa') ?? nextDeliveryDay(addDays(orderDate, 1), exceptions)
  const nextDeliveryDate = params.get('nastepna') ?? nextDeliveryDay(addDays(deliveryDate, 1), exceptions)
  const dates: ProduceOrderDates = { orderDate, deliveryDate, nextDeliveryDate }
  return {
    dates,
    setOrder: (value: string) => update({ zamowienie: value || null, dostawa: null, nastepna: null }),
    setDelivery: (value: string) => update({ dostawa: value || null, nastepna: null }),
    setNext: (value: string) => update({ nastepna: value || null }),
  }
}

export function ProduceProposal({ storeId }: { storeId: string }) {
  const deliveryDays = useDeliveryDays(storeId)
  const exceptions = deliveryDays.data?.exceptions ?? []
  const { dates, setOrder, setDelivery, setNext } = useOrderDates(exceptions)
  const { orderDate, deliveryDate, nextDeliveryDate } = dates
  const canEdit = useCan('ORDERS', 'EDIT')
  const proposal = useProduceProposal(storeId, dates, !deliveryDays.isPending)
  const settings = useChangeProduceOrderSettings(storeId)
  const today = todayIso()
  const data = proposal.data

  return (
    <>
      <ReportFilters
        hint={
          data?.calendarReady &&
          data.lastSaleDate && (
            <>
              Ma starczyć na {data.coverDays.map(formatShortDate).join(', ')}. Liczone ze sprzedaży do{' '}
              {formatDocumentDate(data.lastSaleDate)}. Zamówienie kuchni dołóż osobno.
              {orderDate < today && ' Data z przeszłości: obok propozycji zobaczysz, ile naprawdę się sprzedało.'}
            </>
          )
        }
      >
        <ReportFilterRow>
          <FilterGroup legend="Zamawiam w dniu">
            <DateField
              label="Zamówienie"
              value={orderDate}
              onChange={setOrder}
              min={addDays(today, -MAX_PAST_DAYS)}
              max={addDays(today, MAX_DAYS)}
              className="w-full sm:w-52"
            />
          </FilterGroup>
          <FilterGroup legend="Na dzień">
            <DateField
              label="Dostawa"
              value={deliveryDate}
              onChange={setDelivery}
              min={orderDate}
              max={addDays(orderDate, MAX_DAYS)}
              shortcuts={nextDeliveryDays(addDays(orderDate, 1), exceptions, 3).map((value) => ({
                label: formatShortDate(value),
                value,
              }))}
              className="w-full sm:w-52"
            />
          </FilterGroup>
          <FilterGroup legend="Ma starczyć do">
            <DateField
              label="Następna dostawa"
              value={nextDeliveryDate}
              onChange={setNext}
              min={addDays(deliveryDate, 1)}
              max={addDays(deliveryDate, MAX_DAYS)}
              shortcuts={nextDeliveryDays(addDays(deliveryDate, 1), exceptions, 3).map((value) => ({
                label: formatShortDate(value),
                value,
              }))}
              className="w-full sm:w-52"
            />
          </FilterGroup>
        </ReportFilterRow>
        <DeliveryDaysDialog storeId={storeId} exceptions={exceptions} canEdit={canEdit} />
        {data && canEdit && (
          <div className="border-t pt-4">
            <FilterSwitch
              label="Odejmuj stan magazynowy"
              description="Ustawienie całego sklepu. Włącz dopiero, gdy stany warzyw się zgadzają. Propozycja odejmie wtedy towar, który doczeka dostawy, i doliczy zapas, żeby nie zabrakło: większy przed świętami, w promocji i przy towarze trwałym, mniejszy przy tym, co szybko się psuje."
              checked={settings.isPending ? settings.variables : data.useStock}
              onCheckedChange={(checked) =>
                settings.mutate(checked, {
                  onError: (error) => toast.error(errorText(error, 'Nie udało się zmienić ustawienia')),
                })
              }
            />
          </div>
        )}
      </ReportFilters>

      {proposal.isError ? (
        <ReportError error={proposal.error} onRetry={() => proposal.refetch()} />
      ) : !data ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : !data.calendarReady ? (
        <Card className="items-center px-6 py-10 text-center">
          <p className="font-medium">Najpierw potrzebny jest kalendarz sezonowości</p>
          <p className="max-w-prose text-sm text-pretty text-muted-foreground">
            Łączy artykuły wszystkich sklepów w rodzaje (np. borówka 125 g i 250 g) i mówi, kiedy każdy ma sezon. Buduje
            się raz, potem dochodzą tylko nowe artykuły.
          </p>
          <Button nativeButton={false} render={<Link to={produceOrderPaths.calendar} />}>
            Przejdź do kalendarza
          </Button>
        </Card>
      ) : !data.lastSaleDate ? (
        <ReportEmpty>Brak wgranej sprzedaży tego sklepu, nie ma z czego liczyć.</ReportEmpty>
      ) : (
        <div
          className={cn(
            'transition-opacity duration-150',
            (proposal.isPlaceholderData || settings.isPending) && 'opacity-60',
          )}
        >
          <Results storeId={storeId} data={data} />
        </div>
      )}
    </>
  )
}

function Results({ storeId, data }: { storeId: string; data: ProduceOrderProposal }) {
  const searchField = useSearchParamText('szukaj')
  const [category, setCategory] = useState<string>(ALL)
  const [sort, setSort] = useState<SortState<SortKey> | null>(null)
  const [opened, setOpened] = useState<ReadonlySet<string>>(new Set())

  const items = useMemo(() => {
    const filtered = data.items.filter(
      (item) =>
        (category === ALL || item.category === category) &&
        matchesSearch([item.name, ...item.articles.flatMap((a) => [a.name, a.brand, a.itm8])], searchField.debounced),
    )
    // Bez sortowania zostaje kolejność z serwera: dział, potem nazwa.
    return sort ? sortRows(filtered, ACCESSORS, sort) : filtered
  }, [data.items, category, searchField.debounced, sort])

  const toggle = (key: string) =>
    setOpened((current) => {
      const next = new Set(current)
      if (!next.delete(key)) next.add(key)
      return next
    })

  const value = data.items.reduce((sum, item) => sum + (item.value ?? 0), 0)
  const withoutValue = data.items.filter((item) => item.quantity > 0 && item.value == null).length
  const reduced = data.items.filter((item) => item.flags.includes('HIGH_LOSS'))
  const showStock = data.stockUsed
  // Sklep z krótką historią: jedno zdanie nad tabelą zamiast znacznika w każdym wierszu.
  const noHistory = data.items.length > 0 && data.items.every((item) => item.flags.includes('NO_HISTORY'))
  const staleSince =
    data.lastSaleDate && data.lastSaleDate < addDays(data.orderDate, -MAX_SALES_AGE) ? data.lastSaleDate : null
  const inBothUnits = new Set(data.items.filter((item) => item.kilograms).map((item) => item.kindId))
  const showSold = data.items.some((item) => item.sold != null)
  const categories = CATEGORIES.filter((option) => data.items.some((item) => item.category === option))
  const sorting = {
    sort: sort ?? { key: 'name' as const, direction: 'asc' as const },
    onSort: (column: SortKey) =>
      setSort((current) =>
        current ? nextSort(current, column) : { key: column, direction: column === 'name' ? 'asc' : 'desc' },
      ),
  }
  const columnCount = 7 + (showStock ? 1 : 0) + (showSold ? 1 : 0)

  return (
    <>
      <ReportStats>
        <StatTile
          label="Wartość zamówienia"
          value={`${formatMoney(value)} zł`}
          detail={withoutValue ? `Bez ceny zakupu: ${withoutValue}` : 'Zakup netto'}
          tone="strong"
        />
        <StatTile
          label="Rodzajów do zamówienia"
          value={formatQuantity(data.items.filter((item) => item.quantity > 0).length)}
          detail={`Na ${data.coverDays.length === 1 ? '1 dzień' : `${data.coverDays.length} dni`} sprzedaży`}
        />
        <StatTile
          label={data.lossDays ? `Straty z ${data.lossDays} dni` : 'Straty'}
          value={`${formatMoney(data.departmentLoss)} zł`}
          detail={
            data.departmentLossPercent == null
              ? 'Brak protokołów likwidacji'
              : `${formatPercent(data.departmentLossPercent)} zakupu stoiska`
          }
        />
        <StatTile
          label="Zmniejszone przez straty"
          value={formatQuantity(reduced.length)}
          detail="Rodzaje ze stratami ponad 5%"
        />
      </ReportStats>

      {staleSince && (
        <p className="mb-4 rounded-lg bg-amber-200 px-4 py-3 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100">
          Sprzedaż jest wgrana tylko do {formatDocumentDate(staleSince)}. Wgraj nowszą przed zamówieniem, bo propozycja
          nie widzi ostatnich dni.
        </p>
      )}
      {data.useStock && !data.stockUsed && (
        <p className="mb-4 rounded-lg bg-amber-200 px-4 py-3 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100">
          {data.stockDate
            ? 'Stan nie jest odjęty: przy dacie z przeszłości nie wiemy, ile towaru wtedy leżało.'
            : 'Stan nie jest odjęty, bo sklep nie ma wgranego raportu ze stanami.'}
        </p>
      )}
      {noHistory && (
        <p className="mb-4 max-w-prose text-sm text-pretty text-muted-foreground">
          Nie mamy jeszcze sprzedaży sprzed roku z tych dni, więc sezon pochodzi tylko z kalendarza.
        </p>
      )}
      {data.newNames > 0 && (
        <p className="mb-4 rounded-lg bg-amber-200 px-4 py-3 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100">
          Artykułów, których kalendarz jeszcze nie zna i których tu brakuje: {data.newNames}.{' '}
          <Link to={produceOrderPaths.calendar} className="font-medium underline underline-offset-4">
            Uzupełnij kalendarz
          </Link>
        </p>
      )}

      {categories.length > 1 && (
        <SegmentedField
          label="Dział"
          options={[
            { value: ALL, label: 'Wszystkie' },
            ...categories.map((option) => ({ value: option as string, label: CATEGORY_LABELS[option] })),
          ]}
          value={category}
          onChange={setCategory}
          className="mb-3 overflow-x-auto"
        />
      )}
      <ReportToolbar
        search={
          <SearchInput
            value={searchField.text}
            onChange={searchField.setText}
            placeholder="Szukaj: rodzaj, artykuł, ITM8"
          />
        }
      >
        <ReportExportButtons
          storeId={storeId}
          disabled={items.length === 0}
          table={() => ({
            title: 'Zamówienie warzyw',
            notes: [
              `Zamówienie ${formatDocumentDate(data.orderDate)}, dostawa ${formatDocumentDate(data.deliveryDate)}`,
              `Następna dostawa ${formatDocumentDate(data.nextDeliveryDate)}`,
              showStock ? 'Po odjęciu stanu' : 'Bez odejmowania stanu',
            ],
            columns: [
              { header: 'Dział', value: (item) => CATEGORY_LABELS[item.category], width: 12 },
              { header: 'Rodzaj', value: (item) => item.name, width: 24 },
              { header: 'Zamów', kind: 'number', value: (item) => item.quantity },
              { header: 'J.m.', value: (item) => unit(item.kilograms), width: 6 },
              { header: 'Prognoza', kind: 'number', value: (item) => item.forecast },
              ...(showStock
                ? [
                    {
                      header: 'Stan przy dostawie',
                      kind: 'number' as const,
                      value: (item: ProduceOrderItem) => item.stockAtDelivery,
                    },
                  ]
                : []),
              { header: 'Straty %', kind: 'percent', value: (item) => item.lossPercent },
              { header: 'Wartość netto', kind: 'money', value: (item) => item.value },
              { header: 'Uwagi', value: (item) => item.flags.map((flag) => FLAGS[flag].label).join(', '), width: 28 },
            ],
            rows: items,
          })}
        />
      </ReportToolbar>

      {items.length === 0 ? (
        <ReportEmpty>
          {data.items.length === 0
            ? 'Żadnego warzywa nie trzeba zamawiać na te dni.'
            : 'Nic nie pasuje do wyszukiwania.'}
        </ReportEmpty>
      ) : (
        <Card className="overflow-clip p-0">
          <div className="overflow-x-auto min-[90rem]:overflow-x-visible">
            <table className="w-full caption-bottom text-sm">
              <TableHeader className="bg-card min-[90rem]:sticky min-[90rem]:top-(--chrome-top) min-[90rem]:z-10">
                <TableRow>
                  <SortableHead column="name" {...sorting} className="min-w-64 pl-4">
                    Rodzaj
                  </SortableHead>
                  <SortableHead column="quantity" align="right" {...sorting}>
                    Zamów
                  </SortableHead>
                  <SortableHead column="forecast" align="right" {...sorting}>
                    Prognoza
                  </SortableHead>
                  {showSold && <TableHead className="text-right">Sprzedało się</TableHead>}
                  {showStock && <TableHead className="text-right">Stan przy dostawie</TableHead>}
                  <TableHead className="text-right">Teraz dziennie</TableHead>
                  <SortableHead column="season" align="right" {...sorting}>
                    Sezon
                  </SortableHead>
                  <SortableHead column="loss" align="right" {...sorting}>
                    Straty
                  </SortableHead>
                  <SortableHead column="value" align="right" {...sorting} className="pr-4">
                    Wartość netto
                  </SortableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {items.map((item) => {
                  const key = rowKey(item)
                  const open = opened.has(key)
                  return (
                    <Fragment key={key}>
                      <TableRow className="cursor-pointer" onClick={() => toggle(key)}>
                        <TableCell className="pl-2 whitespace-normal">
                          <div className="flex items-start gap-1">
                            <button
                              type="button"
                              aria-expanded={open}
                              aria-label={`${item.name}: artykuły i wyliczenie`}
                              onClick={(event) => {
                                event.stopPropagation()
                                toggle(key)
                              }}
                              className="rounded-md p-1 text-muted-foreground outline-none hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50"
                            >
                              <ChevronRightIcon className={cn('size-4', open && 'rotate-90')} />
                            </button>
                            <div className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1 pt-0.5">
                              <span className="font-medium">{item.name}</span>
                              {!item.kilograms && inBothUnits.has(item.kindId) && (
                                <span className="text-muted-foreground">na sztuki</span>
                              )}
                              {item.basis !== 'RECENT' && (
                                <span
                                  title={
                                    item.basis === 'OTHER_STORES'
                                      ? `Nie sprzedajemy go teraz. Ilość ze sprzedaży innych sklepów (${item.sellingStores}) po przeliczeniu na nasze stoisko.`
                                      : 'Nie sprzedajemy go teraz. Ilość z naszej sprzedaży rok temu.'
                                  }
                                  className="rounded-md bg-sky-300 px-1.5 text-xs font-medium text-sky-950 dark:bg-sky-500/35 dark:text-sky-50"
                                >
                                  {item.basis === 'OTHER_STORES' ? 'mają inne sklepy' : 'był rok temu'}
                                </span>
                              )}
                              {item.flags
                                .filter((flag) => !noHistory || flag !== 'NO_HISTORY')
                                .map((flag) => (
                                  <span
                                    key={flag}
                                    title={FLAGS[flag].hint}
                                    className={cn('rounded-md px-1.5 text-xs font-medium', FLAGS[flag].className)}
                                  >
                                    {FLAGS[flag].label}
                                  </span>
                                ))}
                            </div>
                          </div>
                        </TableCell>
                        <TableCell className="text-right text-base font-semibold tabular-nums">
                          {item.quantity > 0 ? (
                            amount(item.quantity, item.kilograms)
                          ) : (
                            <span className="text-sm font-normal text-muted-foreground">nie zamawiaj</span>
                          )}
                        </TableCell>
                        <TableCell className="text-right tabular-nums">
                          {amount(item.forecast, item.kilograms)}
                        </TableCell>
                        {showSold && (
                          <TableCell className="text-right tabular-nums">
                            {item.sold == null ? '–' : amount(item.sold, item.kilograms)}
                            {item.used != null && item.used >= 0.1 && (
                              <Issues quantity={item.used} kilograms={item.kilograms} />
                            )}
                          </TableCell>
                        )}
                        {showStock && (
                          <TableCell className="text-right tabular-nums">
                            {item.stockAtDelivery == null ? '–' : amount(item.stockAtDelivery, item.kilograms)}
                          </TableCell>
                        )}
                        <TableCell className="text-right tabular-nums">
                          {item.dailyNow == null ? '–' : amount(item.dailyNow, item.kilograms)}
                        </TableCell>
                        <TableCell className="text-right tabular-nums">{factor(item.seasonFactor)}</TableCell>
                        <TableCell className="text-right tabular-nums">
                          {item.lossPercent == null ? (
                            '–'
                          ) : (
                            <span
                              className={cn(
                                item.flags.includes('HIGH_LOSS') && 'font-medium text-red-700 dark:text-red-300',
                              )}
                            >
                              {formatPercent(item.lossPercent)}
                            </span>
                          )}
                          {item.lossValue > 0 && (
                            <div className="text-xs text-muted-foreground">{formatMoney(item.lossValue)} zł</div>
                          )}
                        </TableCell>
                        <TableCell className="pr-4 text-right tabular-nums">
                          {item.value == null ? '–' : `${formatMoney(item.value)} zł`}
                        </TableCell>
                      </TableRow>
                      {open && (
                        <TableRow className="bg-muted/40 hover:bg-muted/40">
                          <TableCell colSpan={columnCount} className="px-4 py-4 whitespace-normal sm:pl-11">
                            <Details item={item} days={data.coverDays} lossDays={data.lossDays} showStock={showStock} />
                          </TableCell>
                        </TableRow>
                      )}
                    </Fragment>
                  )
                })}
              </TableBody>
            </table>
          </div>
        </Card>
      )}

      {data.missing.length > 0 && (
        <section className="mt-8">
          <h3 className="font-semibold">Sezon jest, a nikt tego nie sprzedaje</h3>
          <p className="mb-3 max-w-prose text-sm text-pretty text-muted-foreground">
            Podstawowe rodzaje z kalendarza, których nie ma w żadnym sklepie. Nie ma z czego policzyć ilości, na
            początek zamów niewiele.
          </p>
          <ul className="grid gap-x-8 sm:grid-cols-2 xl:grid-cols-3">
            {data.missing.map((kind) => (
              <li key={kind.kindId} className="border-b py-2 text-sm">
                <span className="font-medium">{kind.name}</span>{' '}
                <span className="text-muted-foreground">{CATEGORY_LABELS[kind.category].toLowerCase()}</span>
                {kind.note && <p className="text-xs text-pretty text-muted-foreground">{kind.note}</p>}
              </li>
            ))}
          </ul>
        </section>
      )}
    </>
  )
}

/** Prawdziwe wydania na kuchnię pod ilością sprzedaży. */
function Issues({ quantity, kilograms }: { quantity: number; kilograms: boolean }) {
  return (
    <div
      title="Wydane na kuchnię i potrzeby sklepu, z protokołów"
      className="text-xs whitespace-nowrap text-muted-foreground"
    >
      + {amount(quantity, kilograms)} kuchnia
    </div>
  )
}

/** Skąd wzięła się ilość rodzaju i jak rozkłada się na artykuły (gramatury). */
function Details({
  item,
  days,
  lossDays,
  showStock,
}: {
  item: ProduceOrderItem
  days: string[]
  lossDays: number
  showStock: boolean
}) {
  return (
    <div className="grid gap-4">
      <div className="grid gap-1 text-sm">
        <p className="tabular-nums">
          Prognoza {amount(item.forecast, item.kilograms)}
          {item.lossFactor !== 1 && ` ${factor(item.lossFactor)} za straty`}
          {item.buffer != null && item.buffer > 0 && ` + ${amount(item.buffer, item.kilograms)} zapasu`}
          {item.stockAtDelivery != null && ` − ${amount(item.stockAtDelivery, item.kilograms)} na stanie`}
          {' = '}
          <span className="font-semibold">{amount(item.quantity, item.kilograms)}</span>
        </p>
        <p className="text-muted-foreground tabular-nums">
          {days
            .map((day, index) => `${formatShortDate(day)}: ${amount(item.days[index] ?? 0, item.kilograms)}`)
            .join(' · ')}
          {item.promoFactor > 1 && ` · promocja ${factor(item.promoFactor)}`}
          {item.shelfLifeDays != null && ` · trwałość ok. ${item.shelfLifeDays} dni`}
        </p>
        {item.promotions.map((promotion) => (
          <p key={`${promotion.name}:${promotion.dateFrom}`} className="tabular-nums">
            Gazetka {formatShortDate(promotion.dateFrom)} – {formatShortDate(promotion.dateTo)}: {promotion.name}
            {promotion.cardPrice != null
              ? `, ${formatMoney(promotion.cardPrice)} zł z kartą`
              : promotion.salePrice != null && `, ${formatMoney(promotion.salePrice)} zł`}
            .
            {promotion.deliveries.length > 0 &&
              ` Formularz w SOWA ma dostawy ${promotion.deliveries.map(formatShortDate).join(', ')}.`}
          </p>
        ))}
        {item.ownUse >= 0.1 && (
          <p className="text-muted-foreground tabular-nums">
            Kuchnia bierze zwykle {amount(item.ownUse, item.kilograms)} na tyle dni. Tego tu nie ma, dołóż jej
            zamówienie.
          </p>
        )}
        {item.note && <p className="max-w-prose text-pretty text-muted-foreground">{item.note}</p>}
      </div>
      {item.articles.length === 0 ? (
        <p className="text-sm text-muted-foreground">Nie mamy teraz żadnego artykułu tego rodzaju.</p>
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full max-w-5xl text-sm">
            <thead>
              <tr className="border-b text-left text-xs text-muted-foreground">
                <th className="py-1.5 pr-3 font-medium">Artykuł</th>
                <th className="px-3 py-1.5 text-right font-medium">Z tego</th>
                <th className="px-3 py-1.5 text-right font-medium">Udział</th>
                <th className="px-3 py-1.5 text-right font-medium">Wyrzucono ({lossDays} dni)</th>
                {showStock && <th className="px-3 py-1.5 text-right font-medium">Stan</th>}
                <th className="py-1.5 pl-3 text-right font-medium">Ostatnia sprzedaż</th>
              </tr>
            </thead>
            <tbody>
              {item.articles.map((article) => (
                <tr key={article.itm8} className="border-b last:border-0">
                  <td className="py-1.5 pr-3">
                    <span className="flex flex-wrap items-center gap-x-1.5">
                      {article.name}
                      {article.brand && <span className="text-muted-foreground">{article.brand}</span>}
                      <ArticleStatsButton article={article} />
                      {article.promotion && (
                        <span className={cn('rounded-md px-1.5 text-xs font-medium', FLAGS.PROMOTION.className)}>
                          promocja
                        </span>
                      )}
                      {article.fresh && (
                        <span
                          title="Pierwsza dostawa, jeszcze bez sprzedaży: dostaje tyle, co przeciętny towar rodzaju."
                          className="rounded-md bg-sky-200 px-1.5 text-xs font-medium text-sky-950 dark:bg-sky-500/35 dark:text-sky-50"
                        >
                          nowy
                        </span>
                      )}
                    </span>
                    <span className="text-xs text-muted-foreground tabular-nums">
                      {article.itm8.replace(/^0+/, '')}
                    </span>
                  </td>
                  <td className="px-3 py-1.5 text-right font-medium whitespace-nowrap tabular-nums">
                    {article.quantity == null ? '–' : amount(article.quantity, article.weighed)}
                  </td>
                  <td className="px-3 py-1.5 text-right tabular-nums">{formatPercent(article.share)}</td>
                  <td className="px-3 py-1.5 text-right whitespace-nowrap tabular-nums">
                    {article.lossQuantity > 0
                      ? `${amount(article.lossQuantity, article.weighed)} (${formatPercent(article.lossPercent)})`
                      : '–'}
                  </td>
                  {showStock && (
                    <td className="px-3 py-1.5 text-right whitespace-nowrap tabular-nums">
                      {article.stock == null ? '–' : amount(article.stock, article.weighed)}
                    </td>
                  )}
                  <td className="py-1.5 pl-3 text-right whitespace-nowrap tabular-nums">
                    {article.lastSale ? formatDocumentDate(article.lastSale) : article.fresh ? 'jeszcze nie' : 'dawno'}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  )
}

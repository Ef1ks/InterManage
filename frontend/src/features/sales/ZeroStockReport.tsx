import { useMemo, useState } from 'react'
import { ChevronRightIcon, DownloadIcon, PrinterIcon, ShoppingCartIcon, TriangleAlertIcon } from 'lucide-react'
import { Link, useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form'
import { SearchInput } from '@/components/SearchInput'
import { ReportFreshness } from '@/components/ReportFreshness'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Switch } from '@/components/ui/switch'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { formatQuantity } from '@/features/documents/format'
import { usePlacedOrders, useSalesNomenclatures, useZeroStock, useZeroStockPdf } from '@/features/sales/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { nomenclatureName, StatTile } from '@/features/sales/report-parts'
import { ReportExportButtons } from '@/features/sales/report-export'
import { ReportEmpty, ReportError, ReportHeader, ReportStats, ReportToolbar } from '@/features/sales/report-layout'
import { matchesSearch } from '@/lib/search'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { ExclusionButtons, ReportExcludedDialog, useArticleExclusion } from '@/features/sales/ReportExcludedArticles'
import { ZeroStockOrderDialog } from '@/features/sales/ZeroStockOrderDialog'
import { PlacedOrdersCard } from '@/features/sales/ZeroStockPlacedOrders'
import { ZeroStockPrintDialog } from '@/features/sales/ZeroStockPrintDialog'
import { AssignTaskButton } from '@/features/tasks/AssignTaskButton'
import { taskNumber, useTaskSource } from '@/features/tasks/task-helpers'
import {
  markOf,
  matchesOrderFilter,
  type NomenclatureTree,
  nomenclatureTree,
  ORDER_FILTERS,
  withMark,
} from '@/features/sales/zero-stock-selection'
import { storeSettingsPaths } from '@/features/store-settings/paths'
import { ApiError } from '@/lib/api'
import type {
  NomenclatureOption,
  ZeroStockOrderFilter,
  ZeroStockReport as Report,
  ZeroStockReportItem,
} from '@/lib/types'
import { cn } from '@/lib/utils'
import { LoadingPanel } from '@/components/LoadingPanel'

const SUMMARY_LIMIT = 6

/** Filtr zamówień w adresie ({@code ?zamowienia=}). */
const ORDER_PARAMS: Record<ZeroStockOrderFilter, string | null> = {
  ALL: null,
  NOT_ORDERED: 'bez',
  ORDERED: 'zamowione',
}

const STAT_LABELS: Record<ZeroStockOrderFilter, string> = {
  ALL: 'Artykułów ze stanem 0',
  NOT_ORDERED: 'Zerówek bez zamówienia',
  ORDERED: 'Zerówek już zamówionych',
}

/**
 * Raport zerówek: artykuły aktywne w cadencier ze stanem 0. Najpierw wybór nomenklatury (przełącznik przy rejonie,
 * ptaszki przy rodzinach i podrodzinach), po potwierdzeniu lista, jej wydruk z kodami kreskowymi i plik zamówienia.
 * Potwierdzony wybór jest w adresie ({@code ?nom=}), szkic wyboru tylko na ekranie.
 */
export function ZeroStockReport({ storeId }: { storeId: string }) {
  const [params, setParams] = useSearchParams()
  const confirmed = params.getAll('nom')
  const [draft, setDraft] = useState(confirmed)
  const [picking, setPicking] = useState(confirmed.length === 0)
  const [printing, setPrinting] = useState(false)
  const report = useZeroStock(storeId, confirmed)

  const confirm = () => {
    setParams(
      (current) => {
        const next = new URLSearchParams(current)
        next.delete('nom')
        draft.forEach((code) => next.append('nom', code))
        return next
      },
      { replace: true },
    )
    setPicking(false)
  }

  return (
    <>
      <ReportHeader
        title="Raport zerówek"
        freshness={
          confirmed.length > 0 && report.data && <ReportFreshness generatedAt={report.data.stockReportGeneratedAt} />
        }
        actions={
          <Button variant="outline" size="lg" onClick={() => setPrinting(true)}>
            <PrinterIcon />
            Wydruk działów
          </Button>
        }
      >
        Artykuły aktywne w cadencier, których stan w kartotece to 0, w wybranych rejonach, rodzinach i podrodzinach.
      </ReportHeader>

      <PlacedOrdersCard storeId={storeId} />
      <ZeroStockPrintDialog storeId={storeId} open={printing} onOpenChange={setPrinting} />

      {picking ? (
        <NomenclaturePicker storeId={storeId} value={draft} onChange={setDraft} onConfirm={confirm} />
      ) : (
        <SelectionSummary report={report.data} count={confirmed.length} onChange={() => setPicking(true)} />
      )}

      {confirmed.length > 0 &&
        (report.isError ? (
          <ReportError onRetry={() => report.refetch()} />
        ) : !report.data ? (
          <LoadingPanel className="h-72 rounded-xl" />
        ) : (
          <div className={cn('transition-opacity duration-150', report.isPlaceholderData && 'opacity-60')}>
            <Results storeId={storeId} codes={confirmed} report={report.data} />
          </div>
        ))}
    </>
  )
}

function NomenclaturePicker({
  storeId,
  value,
  onChange,
  onConfirm,
}: {
  storeId: string
  value: string[]
  onChange: (value: string[]) => void
  onConfirm: () => void
}) {
  const nomenclatures = useSalesNomenclatures(storeId)
  const tree = useMemo(() => nomenclatureTree(nomenclatures.data ?? []), [nomenclatures.data])
  const regions = tree.get('') ?? []
  const toggle = (code: string, on: boolean) => onChange(withMark(tree, value, code, on))

  return (
    <Card className="mb-4 gap-4 p-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-sm text-muted-foreground">
          Włącz cały rejon albo rozwiń go i zaznacz rodziny lub podrodziny.
        </p>
        <div className="flex gap-1">
          <Button variant="ghost" size="sm" onClick={() => onChange(regions.map((region) => region.code))}>
            Zaznacz wszystkie
          </Button>
          <Button variant="ghost" size="sm" disabled={value.length === 0} onClick={() => onChange([])}>
            Wyczyść
          </Button>
        </div>
      </div>

      {nomenclatures.isError ? (
        <p className="text-sm text-destructive">Nie udało się wczytać nomenklatury.</p>
      ) : !nomenclatures.data ? (
        <LoadingPanel className="h-48 rounded-lg" />
      ) : regions.length === 0 ? (
        <p className="rounded-lg border border-dashed px-4 py-5 text-center text-sm text-muted-foreground">
          Wgraj nomenklaturę w Imporcie danych.
        </p>
      ) : (
        <div className="grid items-start gap-2 sm:grid-cols-2 xl:grid-cols-3">
          {regions.map((region) => (
            <RegionRow key={region.code} region={region} tree={tree} selection={value} onToggle={toggle} />
          ))}
        </div>
      )}

      <div className="flex justify-end">
        <Button size="lg" disabled={value.length === 0} onClick={onConfirm}>
          Pokaż zerówki
        </Button>
      </div>
    </Card>
  )
}

function Expander({ open, label, onClick }: { open: boolean; label: string; onClick: () => void }) {
  return (
    <button
      type="button"
      aria-expanded={open}
      aria-label={`${open ? 'Zwiń' : 'Rozwiń'} ${label}`}
      onClick={onClick}
      className="flex size-6 shrink-0 items-center justify-center rounded-md text-muted-foreground transition-colors duration-150 hover:bg-muted hover:text-foreground"
    >
      <ChevronRightIcon aria-hidden className={cn('size-4 transition-transform duration-150', open && 'rotate-90')} />
    </button>
  )
}

type RowProps = {
  tree: NomenclatureTree
  selection: string[]
  onToggle: (code: string, on: boolean) => void
}

function RegionRow({ region, tree, selection, onToggle }: RowProps & { region: NomenclatureOption }) {
  const [open, setOpen] = useState(false)
  const mark = markOf(selection, region.code)
  const families = tree.get(region.code) ?? []
  const name = nomenclatureName(region.name)

  return (
    <div className="rounded-lg border">
      <div className="flex items-center gap-2 px-2 py-1.5 text-sm">
        <Expander open={open} label={name} onClick={() => setOpen(!open)} />
        <span className="text-muted-foreground tabular-nums">{region.code}</span>
        <span className="min-w-0 flex-1 truncate" title={name}>
          {name}
        </span>
        {mark === 'some' && <span className="text-xs text-muted-foreground">częściowo</span>}
        <Switch
          checked={mark === 'on'}
          onCheckedChange={(on) => onToggle(region.code, on)}
          aria-label={`${region.code} ${name}`}
        />
      </div>
      {open && (
        <ul className="border-t px-2 py-1">
          {families.map((family) => (
            <TickRow key={family.code} option={family} tree={tree} selection={selection} onToggle={onToggle} />
          ))}
        </ul>
      )}
    </div>
  )
}

/** Rodzina albo podrodzina z ptaszkiem; kreska w polu = zaznaczona tylko część pozycji pod spodem. */
function TickRow({ option, tree, selection, onToggle }: RowProps & { option: NomenclatureOption }) {
  const [open, setOpen] = useState(false)
  const mark = markOf(selection, option.code)
  const children = tree.get(option.code) ?? []

  return (
    <li>
      <div className="flex items-center gap-1 text-sm">
        {children.length > 0 ? (
          <Expander open={open} label={option.name} onClick={() => setOpen(!open)} />
        ) : (
          <span aria-hidden className="size-6 shrink-0" />
        )}
        <label className="flex min-w-0 flex-1 cursor-pointer items-center gap-2 rounded-md px-1 py-1 hover:bg-muted">
          <input
            type="checkbox"
            className="size-4 shrink-0 accent-primary"
            checked={mark === 'on'}
            ref={(input) => {
              if (input) input.indeterminate = mark === 'some'
            }}
            onChange={(event) => onToggle(option.code, event.target.checked)}
          />
          <span className="text-muted-foreground tabular-nums">{option.code.slice(-2)}</span>
          <span className="min-w-0 truncate" title={option.name}>
            {option.name}
          </span>
        </label>
      </div>
      {open && (
        <ul className="pl-5">
          {children.map((child) => (
            <TickRow key={child.code} option={child} tree={tree} selection={selection} onToggle={onToggle} />
          ))}
        </ul>
      )}
    </li>
  )
}

function SelectionSummary({
  report,
  count,
  onChange,
}: {
  report: Report | undefined
  count: number
  onChange: () => void
}) {
  const selection = report?.selection ?? []
  const hidden = count - Math.min(selection.length, SUMMARY_LIMIT)
  return (
    <Card className="mb-4 flex-row flex-wrap items-center justify-between gap-3 p-4">
      <ul className="flex min-w-0 flex-wrap gap-1.5" aria-label="Wybrana nomenklatura">
        {selection.slice(0, SUMMARY_LIMIT).map((option) => (
          <li key={option.code} className="rounded-md bg-muted px-2 py-0.5 text-sm">
            <span className="text-muted-foreground tabular-nums">{option.code}</span> {nomenclatureName(option.name)}
          </li>
        ))}
        {hidden > 0 && <li className="px-1 py-0.5 text-sm text-muted-foreground">i jeszcze {hidden}</li>}
      </ul>
      <Button variant="outline" size="lg" onClick={onChange}>
        Zmień wybór
      </Button>
    </Card>
  )
}

function Results({ storeId, codes, report }: { storeId: string; codes: string[]; report: Report }) {
  const pdf = useZeroStockPdf(storeId)
  const [ordering, setOrdering] = useState(false)
  const placedOrders = usePlacedOrders(storeId)
  const [params, setParams] = useSearchParams()
  // Filtr bez wgranych zamówień nie ma sensu (np. stary adres po usunięciu pliku): wtedy widać wszystko.
  const orders: ZeroStockOrderFilter = placedOrders.data
    ? (ORDER_FILTERS.find((option) => ORDER_PARAMS[option.value] === params.get('zamowienia'))?.value ?? 'ALL')
    : 'ALL'
  const setOrders = (value: ZeroStockOrderFilter) =>
    setParams(
      (current) => {
        const next = new URLSearchParams(current)
        const param = ORDER_PARAMS[value]
        if (param) next.set('zamowienia', param)
        else next.delete('zamowienia')
        return next
      },
      { replace: true },
    )
  const exclusion = useArticleExclusion(storeId, 'ZERO_STOCK')
  // Zablokowane przed chwilą znikają od razu, zanim raport policzy się od nowa.
  const allGroups = useMemo(
    () =>
      report.groups
        .map((group) => ({ ...group, items: group.items.filter((item) => !exclusion.hidden.has(item.itm8)) }))
        .filter((group) => group.items.length > 0),
    [report.groups, exclusion.hidden],
  )
  const groups = useMemo(
    () =>
      allGroups
        .map((group) => ({ ...group, items: group.items.filter((item) => matchesOrderFilter(item, orders)) }))
        .filter((group) => group.items.length > 0),
    [allGroups, orders],
  )
  const countOf = (filter: ZeroStockOrderFilter) =>
    allGroups.reduce((sum, group) => sum + group.items.filter((item) => matchesOrderFilter(item, filter)).length, 0)
  const searchField = useSearchParamText('szukaj')
  const shownGroups = groups
    .map((group) => ({
      ...group,
      items: group.items.filter((item) =>
        matchesSearch([item.name, item.brand, item.ean, item.itm8], searchField.debounced),
      ),
    }))
    .filter((group) => group.items.length > 0)
  const items = useMemo(() => groups.flatMap((group) => group.items), [groups])
  const shownItems = shownGroups.flatMap((group) => group.items)
  const onPdfError = (error: unknown) =>
    toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować wydruku')
  const empty = items.length === 0
  const taskSource = useTaskSource('ZERO_STOCK', 'Zerówki')

  return (
    <>
      {!report.cadencierGeneratedAt && (
        <p className="mb-4 flex items-start gap-2 text-sm text-amber-700 dark:text-amber-400">
          <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
          <span>
            Sklep nie ma wgranej listy cadencier, więc raport nie ma z czego się policzyć. Wgrasz ją w{' '}
            <Link to={storeSettingsPaths.priceCheck} className="underline underline-offset-4">
              Ustawieniach sklepu
            </Link>
            .
          </span>
        </p>
      )}

      <ReportStats>
        <StatTile label={STAT_LABELS[orders]} value={formatQuantity(items.length)} tone="strong" />
      </ReportStats>

      {placedOrders.data && (
        <SegmentedField
          label="Zamówienia"
          size="field"
          className="mb-3"
          options={ORDER_FILTERS.map((option) => ({
            ...option,
            label: `${option.label} (${formatQuantity(countOf(option.value))})`,
          }))}
          value={orders}
          onChange={setOrders}
        />
      )}

      <ReportToolbar
        search={
          <SearchInput
            value={searchField.text}
            onChange={searchField.setText}
            placeholder="Szukaj: nazwa, marka, EAN, ITM8"
          />
        }
      >
        <ReportExcludedDialog
          storeId={storeId}
          report="ZERO_STOCK"
          title="Zablokowane"
          description="Zablokowane artykuły nie trafiają do raportu zerówek ani na wydruk, nawet przy stanie 0. Lista jest wspólna dla całego sklepu."
        />
        {!empty && (
          <AssignTaskButton
            size="lg"
            title={`Zerówki: sprawdź ${items.length} art.`}
            items={() =>
              items.map((item) => ({
                itm8: item.itm8,
                ean: item.ean,
                name: [item.name, item.brand].filter(Boolean).join(' · ') || item.itm8,
                details: `stan ${taskNumber(item.stock, 3)}`,
              }))
            }
            source={taskSource}
          >
            Zleć wszystkie ({items.length})
          </AssignTaskButton>
        )}
        <Button
          variant="outline"
          size="lg"
          loading={pdf.download.isPending}
          disabled={empty}
          onClick={() => pdf.download.mutate({ codes, orders }, { onError: onPdfError })}
        >
          <DownloadIcon />
          Pobierz PDF
        </Button>
        <Button
          variant="outline"
          size="lg"
          loading={pdf.print.isPending}
          disabled={empty}
          onClick={() => pdf.print.mutate({ codes, orders }, { onError: onPdfError })}
        >
          <PrinterIcon />
          Drukuj
        </Button>
        <ReportExportButtons
          storeId={storeId}
          print={false}
          disabled={shownItems.length === 0}
          table={() => ({
            title: 'Raport zerówek',
            notes: [
              `Nomenklatura: ${report.selection.map((option) => option.code).join(', ')}`,
              orders !== 'ALL' && STAT_LABELS[orders],
            ],
            columns: [
              { header: 'Nomenklatura', value: (row) => row.group, width: 28 },
              { header: 'ITM8', value: (row) => row.item.itm8.replace(/^0+/, ''), width: 10 },
              { header: 'EAN', value: (row) => row.item.ean, width: 15 },
              { header: 'Nazwa', value: (row) => row.item.name, width: 36 },
              { header: 'Marka', value: (row) => row.item.brand, width: 14 },
              { header: 'Stan', kind: 'number', value: (row) => row.item.stock ?? 0 },
              ...(placedOrders.data
                ? [
                    {
                      header: 'Zamówione',
                      kind: 'number' as const,
                      value: (row: { item: ZeroStockReportItem }) => row.item.orderedQuantity,
                    },
                  ]
                : []),
            ],
            rows: shownGroups.flatMap((group) =>
              group.items.map((item) => ({ group: `${group.code} ${group.name ?? ''}`, item })),
            ),
          })}
        />
        <Button size="lg" disabled={empty} onClick={() => setOrdering(true)}>
          <ShoppingCartIcon />
          Stwórz zamówienie
        </Button>
      </ReportToolbar>

      {empty ? (
        <ReportEmpty>
          {orders === 'NOT_ORDERED' && allGroups.length > 0
            ? 'Wszystkie zerówki z wybranych nomenklatur są już zamówione.'
            : orders === 'ORDERED' && allGroups.length > 0
              ? 'Żadna zerówka z wybranych nomenklatur nie jest zamówiona.'
              : 'W wybranych nomenklaturach nie ma artykułów z cadencier ze stanem 0.'}
        </ReportEmpty>
      ) : shownItems.length === 0 ? (
        <ReportEmpty>Żaden artykuł nie pasuje do wyszukiwania.</ReportEmpty>
      ) : (
        <Card className="overflow-clip p-0">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>ITM8</TableHead>
                <TableHead>EAN</TableHead>
                <TableHead>Nazwa</TableHead>
                <TableHead>Marka</TableHead>
                <TableHead className="text-right">Stan</TableHead>
                {placedOrders.data && <TableHead className="text-right">Zamówione</TableHead>}
                {exclusion.canEdit && <TableHead className="w-0" />}
              </TableRow>
            </TableHeader>
            <TableBody>
              {shownGroups.flatMap((group) => [
                <TableRow key={group.code} className="bg-muted hover:bg-muted">
                  <TableCell
                    colSpan={5 + (placedOrders.data ? 1 : 0) + (exclusion.canEdit ? 1 : 0)}
                    className="font-medium"
                  >
                    <span className="text-muted-foreground tabular-nums">{group.code}</span> {group.name}
                    <span className="ml-2 text-muted-foreground tabular-nums">{group.items.length}</span>
                  </TableCell>
                </TableRow>,
                ...group.items.map((item) => (
                  <TableRow key={item.itm8}>
                    <TableCell className="tabular-nums">{item.itm8.replace(/^0+/, '')}</TableCell>
                    <TableCell className="tabular-nums">{item.ean}</TableCell>
                    <TableCell>
                      <span className="flex items-center gap-1">
                        {item.name}
                        <ArticleStatsButton article={item} />
                      </span>
                    </TableCell>
                    <TableCell className="text-muted-foreground">{item.brand}</TableCell>
                    <TableCell className="text-right tabular-nums">{formatQuantity(item.stock ?? 0)}</TableCell>
                    {placedOrders.data && (
                      <TableCell className="text-right tabular-nums">
                        {item.orderedQuantity == null ? '–' : formatQuantity(item.orderedQuantity)}
                      </TableCell>
                    )}
                    {exclusion.canEdit && (
                      <TableCell className="px-2">
                        <ExclusionButtons article={item} reasons={['BLOCKED']} onMark={exclusion.mark} />
                      </TableCell>
                    )}
                  </TableRow>
                )),
              ])}
            </TableBody>
          </Table>
        </Card>
      )}

      <ZeroStockOrderDialog storeId={storeId} items={items} open={ordering} onOpenChange={setOrdering} />
    </>
  )
}

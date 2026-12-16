import { useMemo, useState } from 'react'
import {
  ChevronLeftIcon,
  ChevronRightIcon,
  DownloadIcon,
  FileSpreadsheetIcon,
  Link2Icon,
  PrinterIcon,
} from 'lucide-react'
import { useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { DateField, MultiComboboxField, SegmentedField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { TableSkeletonRows } from '@/components/TableSkeleton'
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { ArticleLinkDialog, type LinkItem } from '@/features/article-links/ArticleLinkDialog'
import { shortItm8 } from '@/features/article-links/format'
import { useCan, useMe } from '@/features/auth/api'
import { exportMeatReport, type MeatReportParams, useMeatReport } from '@/features/meat/api'
import { formatPercent, formatPrice, margin } from '@/features/meat/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { addDays, formatShortDate, todayIso } from '@/lib/dates'
import { ApiError } from '@/lib/api'
import type { MeatReport, MeatReportCell, MeatReportMode, MeatReportRow, StoreSummary } from '@/lib/types'
import { cn } from '@/lib/utils'

const MODES: { value: MeatReportMode; label: string }[] = [
  { value: 'SPLIT', label: 'Po dniach dostaw' },
  { value: 'AVERAGE', label: 'Średnia z okresu' },
]

/**
 * Porównanie sklepów jak w arkuszu: cena zakupu netto za kg z WZ, cena sprzedaży brutto za kg z dnia dostawy i marża
 * (od sprzedaży brutto). Stan w adresie: `od`, `do`, `tryb=srednia`, `sklep` (powtarzany).
 */
export function MeatReportView({ store }: { store: StoreSummary }) {
  const { data: me } = useMe()
  const [params, setParams] = useSearchParams()
  const today = todayIso()
  // Sprzedaż jest wgrywana do wczoraj, więc domyślnie porównujemy wczorajszy dzień.
  const yesterday = addDays(today, -1)
  const from = params.get('od') ?? yesterday
  const to = params.get('do') ?? yesterday
  const mode: MeatReportMode = params.get('tryb') === 'srednia' ? 'AVERAGE' : 'SPLIT'
  const accessible = me?.stores ?? []
  const chosen = params.getAll('sklep').filter((id) => accessible.some((item) => item.id === id))
  const stores = chosen.length > 0 ? chosen : accessible.map((item) => item.id)
  const reportParams = { from, to, mode, stores }
  const report = useMeatReport(store.id, reportParams)

  const update = (change: Record<string, string | string[] | null>) =>
    setParams(
      (current) => {
        const next = new URLSearchParams(current)
        Object.entries(change).forEach(([key, value]) => {
          next.delete(key)
          if (Array.isArray(value)) value.forEach((item) => next.append(key, item))
          else if (value != null) next.set(key, value)
        })
        return next
      },
      { replace: true },
    )

  // Każdy skrót kończy się wczoraj: dzień = wczoraj, tydzień = 7 dni, miesiąc = 30 dni.
  const shortcuts = [
    { label: 'Dzień', from: yesterday, to: yesterday },
    { label: 'Tydzień', from: addDays(yesterday, -6), to: yesterday },
    { label: 'Miesiąc', from: addDays(yesterday, -29), to: yesterday },
  ]
  // Strzałki przesuwają okres o jego długość (dzień o dzień, tydzień o tydzień), nie dalej niż do dziś.
  const length = daysBetween(from, to) + 1
  const shift = (direction: -1 | 1) =>
    update({ od: addDays(from, direction * length), do: addDays(to, direction * length) })
  const canGoForward = addDays(to, length) <= today

  return (
    <div data-wide-page className="space-y-5">
      <div className="flex flex-wrap items-center gap-x-3 gap-y-3">
        <div className="flex items-center gap-1">
          <Button variant="ghost" size="icon" aria-label="Poprzedni okres" onClick={() => shift(-1)}>
            <ChevronLeftIcon />
          </Button>
          <SegmentedField
            label="Okres"
            options={shortcuts.map((shortcut) => ({ value: shortcut.label, label: shortcut.label }))}
            value={shortcuts.find((shortcut) => shortcut.from === from && shortcut.to === to)?.label ?? ''}
            onChange={(label) => {
              const shortcut = shortcuts.find((item) => item.label === label)
              if (shortcut) update({ od: shortcut.from, do: shortcut.to })
            }}
          />
          <Button
            variant="ghost"
            size="icon"
            aria-label="Następny okres"
            onClick={() => shift(1)}
            disabled={!canGoForward}
          >
            <ChevronRightIcon />
          </Button>
        </div>
        <div className="grid w-full gap-2 sm:flex sm:w-auto">
          <DateField label="Od" value={from} onChange={(value) => update({ od: value })} max={to} className="sm:w-64" />
          <DateField label="Do" value={to} onChange={(value) => update({ do: value })} min={from} className="sm:w-64" />
        </div>
        <SegmentedField
          label="Sposób liczenia"
          options={MODES}
          value={mode}
          onChange={(value) => update({ tryb: value === 'AVERAGE' ? 'srednia' : null })}
          className="lg:ml-auto"
        />
        <ExportButtons
          storeId={store.id}
          params={reportParams}
          disabled={!report.data || report.data.rows.length === 0}
        />
      </div>
      {accessible.length > 1 && (
        <MultiComboboxField
          label="Sklepy w porównaniu"
          options={accessible.map((item) => ({ value: item.id, label: `${item.number} ${item.name}` }))}
          value={stores}
          onChange={(value) => update({ sklep: value.length === accessible.length ? null : value })}
          className="max-w-2xl"
        />
      )}

      {report.isError && <p className="text-sm text-destructive">{report.error.message}</p>}
      {report.isPending && stores.length > 0 && <ReportSkeleton />}
      {report.data && report.data.rows.length === 0 && (
        <p className="rounded-xl border bg-card px-4 py-10 text-center text-sm text-muted-foreground">
          W tym okresie żaden sklep nie wprowadził dokumentu WZ.
        </p>
      )}
      {report.data && report.data.rows.length > 0 && <ReportTables storeId={store.id} report={report.data} />}
    </div>
  )
}

const EXPORTS = [
  { kind: 'print', label: 'Drukuj', icon: PrinterIcon },
  { kind: 'pdf', label: 'PDF', icon: DownloadIcon },
  { kind: 'xlsx', label: 'Excel', icon: FileSpreadsheetIcon },
] as const

/** Drukuj (od razu okno drukowania, bez zapisu na dysk), Pobierz PDF i Excel z tymi samymi ustawieniami co ekran. */
function ExportButtons({
  storeId,
  params,
  disabled,
}: {
  storeId: string
  params: MeatReportParams
  disabled: boolean
}) {
  const [busy, setBusy] = useState<(typeof EXPORTS)[number]['kind'] | null>(null)
  const run = async (kind: (typeof EXPORTS)[number]['kind']) => {
    setBusy(kind)
    try {
      await exportMeatReport(storeId, params, kind)
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować pliku')
    } finally {
      setBusy(null)
    }
  }
  return (
    <div className="flex flex-wrap gap-2">
      {EXPORTS.map(({ kind, label, icon: Icon }) => (
        <Button
          key={kind}
          variant="outline"
          loading={busy === kind}
          disabled={disabled || (busy != null && busy !== kind)}
          onClick={() => run(kind)}
        >
          <Icon />
          {label}
        </Button>
      ))}
    </div>
  )
}

/** Liczba dni od `from` do `to` (RRRR-MM-DD); daty bez godziny, więc liczymy w UTC, bez zmiany czasu. */
function daysBetween(from: string, to: string) {
  return Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000)
}

function ReportSkeleton() {
  return (
    <div className="overflow-hidden rounded-xl border bg-card">
      <Table>
        <TableBody>
          <TableSkeletonRows columns={5} rows={6} />
        </TableBody>
      </Table>
    </div>
  )
}

type Kind = 'purchase' | 'sale' | 'margin'

type Value = { value: number | null; fallback: boolean; title?: string }

function valueOf(kind: Kind, row: MeatReportRow, cell: MeatReportCell): Value {
  if (kind === 'purchase') return { value: cell.purchasePrice, fallback: false }
  const fallback = cell.saleFallback
  const title =
    fallback && cell.saleDate
      ? `Ostatnia znana cena sprzedaży z ${formatShortDate(cell.saleDate)}`
      : fallback
        ? undefined
        : 'Cena sprzedaży z dnia dostawy'
  if (kind === 'sale') return { value: cell.salePrice, fallback, title }
  return {
    value: cell.purchasePrice == null ? null : margin(cell.purchasePrice, cell.salePrice, row.vatPercent),
    fallback,
    title: fallback ? 'Marża z ostatniej znanej ceny sprzedaży' : undefined,
  }
}

const TABLES: { kind: Kind; title: string; legend: [string, string]; note: string }[] = [
  {
    kind: 'purchase',
    title: 'Cena zakupu netto za kg',
    legend: ['najtańszy zakup', 'najdroższy zakup'],
    note: 'Puste pole: sklep w tym okresie nie kupił.',
  },
  {
    kind: 'sale',
    title: 'Cena sprzedaży brutto za kg',
    legend: ['najtaniej', 'najdrożej'],
    note: 'Pogrubione: sprzedaż z dnia dostawy. Szare: ostatnia znana cena (sprzedaż z dnia dostawy jeszcze niewgrana albo brak zakupu).',
  },
  {
    kind: 'margin',
    title: 'Marża',
    legend: ['najniższa marża', 'najwyższa marża'],
    note: 'Marża od sprzedaży brutto: (sprzedaż bez VAT − zakup) ÷ sprzedaż z VAT.',
  },
]

function ReportTables({ storeId, report }: { storeId: string; report: MeatReport }) {
  const canLink = useCan('MEAT_PURCHASES', 'EDIT')
  const [linking, setLinking] = useState<MeatReportRow | null>(null)
  return (
    <div className="space-y-8">
      {TABLES.map((table) => (
        <ReportTable key={table.kind} report={report} canLink={canLink} onLink={setLinking} {...table} />
      ))}
      {linking && (
        <MeatLinkDialog
          storeId={storeId}
          report={report}
          row={linking}
          canEdit={canLink}
          onClose={() => setLinking(null)}
        />
      )}
    </div>
  )
}

/** Sklep kupił artykuł w okresie (tylko wtedy jego komórka mówi, który to artykuł). */
const purchased = (cell: MeatReportCell) => cell.purchasePrice != null

/** Wiersz można połączyć, gdy któryś sklep go nie kupił, a połączony ma zawsze widoczną ikonę. */
function linkState(report: MeatReport, row: MeatReportRow) {
  const linked = row.cells.some((cell) => cell.linkId != null)
  const missing = report.stores.length > 1 && row.cells.some((cell) => !purchased(cell))
  return { linked, missing }
}

/** Okno łączenia dla wiersza porównania: źródłem jest artykuł pierwszego sklepu, który go kupił. */
function MeatLinkDialog({
  storeId,
  report,
  row,
  canEdit,
  onClose,
}: {
  storeId: string
  report: MeatReport
  row: MeatReportRow
  canEdit: boolean
  onClose: () => void
}) {
  const from = Math.max(0, row.cells.findIndex(purchased))
  const source = row.cells[from]
  const targets = report.stores.flatMap((store, index) => {
    if (index === from || purchased(row.cells[index])) return []
    const seen = new Set<string>()
    const candidates: LinkItem[] = []
    for (const other of report.rows) {
      const cell = other.cells[index]
      if (other.itm8 == null || !purchased(cell) || purchased(other.cells[from]) || !cell.itm8) continue
      if (seen.has(cell.itm8)) continue
      seen.add(cell.itm8)
      candidates.push({ itm8: cell.itm8, name: cell.name ?? other.name, brand: other.brand, nomenclature: '24' })
    }
    return [{ store, candidates }]
  })
  return (
    <ArticleLinkDialog
      storeId={storeId}
      open
      onOpenChange={(open) => !open && onClose()}
      canEdit={canEdit}
      source={{
        store: report.stores[from],
        item: { itm8: source.itm8 ?? row.itm8!, name: source.name ?? row.name, brand: row.brand, nomenclature: '24' },
      }}
      linked={row.cells.flatMap((cell, index) =>
        index !== from && cell.linkId && cell.itm8
          ? [{ store: report.stores[index], item: { itm8: cell.itm8, name: cell.name }, linkId: cell.linkId }]
          : [],
      )}
      targets={targets}
    />
  )
}

const LOW = 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100'
const HIGH = 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100'

function ReportTable({
  report,
  kind,
  title,
  legend,
  note,
  canLink,
  onLink,
}: {
  report: MeatReport
  canLink: boolean
  onLink: (row: MeatReportRow) => void
  kind: Kind
  title: string
  legend: [string, string]
  note: string
}) {
  const split = report.mode === 'SPLIT'
  const format = kind === 'margin' ? formatPercent : formatPrice
  const summary = useMemo(() => summarize(kind, report), [kind, report])

  return (
    <section className="space-y-2">
      <div className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1">
        <h2 className="text-lg font-semibold tracking-tight">{title}</h2>
        <div className="flex flex-wrap items-center gap-2 text-xs">
          <span className={cn('rounded-md px-1.5 py-0.5 font-medium', LOW)}>{legend[0]}</span>
          <span className={cn('rounded-md px-1.5 py-0.5 font-medium', HIGH)}>{legend[1]}</span>
        </div>
      </div>
      <p className="text-xs text-muted-foreground">{note}</p>
      <div className="overflow-x-auto rounded-xl border bg-card">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead className="min-w-48">Nazwa</TableHead>
              <TableHead>Gatunek</TableHead>
              {split && <TableHead>Data</TableHead>}
              {report.stores.map((item) => (
                <TableHead key={item.id} className="text-right" title={`${item.number} ${item.name}`}>
                  {item.name}
                </TableHead>
              ))}
            </TableRow>
          </TableHeader>
          <TableBody>
            {report.rows.map((row) => {
              const values = row.cells.map((cell) => valueOf(kind, row, cell))
              const compared = values.filter(
                (item, index) => item.value != null && !item.fallback && row.cells[index].purchasePrice != null,
              )
              const numbers = compared.map((item) => item.value!)
              const min = numbers.length > 1 ? Math.min(...numbers) : null
              const max = numbers.length > 1 ? Math.max(...numbers) : null
              return (
                <TableRow key={row.key} className="group">
                  <TableCell className="font-medium">
                    {row.name ?? '–'}
                    {row.itm8 == null ? (
                      <span className="ml-2 text-xs font-normal text-muted-foreground">bez artykułu</span>
                    ) : (
                      <ArticleStatsButton
                        article={{ itm8: row.itm8, name: row.name, brand: row.brand }}
                        className="ml-1"
                      />
                    )}
                    {row.itm8 != null && <LinkButton report={report} row={row} canLink={canLink} onLink={onLink} />}
                  </TableCell>
                  <TableCell className="text-muted-foreground">{row.brand ?? '–'}</TableCell>
                  {split && (
                    <TableCell className="whitespace-nowrap text-muted-foreground tabular-nums">
                      {row.date ? formatShortDate(row.date) : ''}
                    </TableCell>
                  )}
                  {values.map((item, index) => {
                    const purchased = row.cells[index].purchasePrice != null
                    const extreme =
                      min != null && max != null && max > min && item.value != null && !item.fallback && purchased
                        ? item.value === min
                          ? LOW
                          : item.value === max
                            ? HIGH
                            : null
                        : null
                    return (
                      <TableCell
                        key={row.cells[index].storeId}
                        title={item.value != null ? item.title : undefined}
                        className={cn(
                          'text-right whitespace-nowrap tabular-nums',
                          item.value != null && !item.fallback && purchased && 'font-semibold',
                          item.fallback && 'text-muted-foreground',
                          extreme,
                        )}
                      >
                        {item.value == null ? '' : format(item.value)}
                      </TableCell>
                    )
                  })}
                </TableRow>
              )
            })}
          </TableBody>
          <TableFooter>
            <TableRow>
              <TableCell colSpan={split ? 3 : 2} className="font-semibold">
                {kind === 'purchase' ? 'Średni zakup' : kind === 'sale' ? 'Średnia sprzedaż' : 'Średnia marża'}
              </TableCell>
              {summary.map((value, index) => (
                <TableCell key={report.stores[index].id} className="text-right font-semibold tabular-nums">
                  {value == null ? '' : format(value)}
                </TableCell>
              ))}
            </TableRow>
          </TableFooter>
        </Table>
      </div>
    </section>
  )
}

function LinkButton({
  report,
  row,
  canLink,
  onLink,
}: {
  report: MeatReport
  row: MeatReportRow
  canLink: boolean
  onLink: (row: MeatReportRow) => void
}) {
  const { linked, missing } = linkState(report, row)
  if (!linked && !(canLink && missing)) return null
  const others = row.cells
    .map((cell, index) =>
      cell.linkId && cell.itm8
        ? `${report.stores[index].name}: ${cell.name ?? shortItm8(cell.itm8)} (${shortItm8(cell.itm8)})`
        : null,
    )
    .filter(Boolean)
  return (
    <Button
      variant="ghost"
      size="icon-xs"
      aria-label={linked ? 'Połączony z artykułem innego sklepu' : 'Połącz z artykułem innego sklepu'}
      title={linked ? `Połączony:\n${others.join('\n')}` : 'Połącz z tym samym towarem w innym sklepie'}
      onClick={() => onLink(row)}
      className={cn(
        'ml-1',
        linked
          ? 'text-sky-700 dark:text-sky-300'
          : 'text-muted-foreground opacity-0 group-hover:opacity-100 focus-visible:opacity-100',
      )}
    >
      <Link2Icon />
    </Button>
  )
}

/**
 * Wiersz średnich jak w arkuszu: średnia cen zakupu, średnia cen sprzedaży z dni dostaw (bez cen zastępczych)
 * i marża z sum: (sprzedaż netto − zakup) ÷ sprzedaż netto po pozycjach z obiema cenami.
 */
function summarize(kind: Kind, report: MeatReport): (number | null)[] {
  return report.stores.map((_, index) => {
    const cells = report.rows.map((row) => ({ row, cell: row.cells[index] }))
    if (kind === 'purchase') {
      return average(cells.map(({ cell }) => cell.purchasePrice))
    }
    const sold = cells.filter(({ cell }) => cell.purchasePrice != null && cell.salePrice != null && !cell.saleFallback)
    if (kind === 'sale') {
      return average(sold.map(({ cell }) => cell.salePrice))
    }
    let net = 0
    let gross = 0
    let cost = 0
    sold.forEach(({ row, cell }) => {
      net += cell.salePrice! / (1 + row.vatPercent / 100)
      gross += cell.salePrice!
      cost += cell.purchasePrice!
    })
    return gross > 0 ? (net - cost) / gross : null
  })
}

function average(values: (number | null)[]): number | null {
  const present = values.filter((value): value is number => value != null)
  return present.length === 0 ? null : present.reduce((sum, value) => sum + value, 0) / present.length
}

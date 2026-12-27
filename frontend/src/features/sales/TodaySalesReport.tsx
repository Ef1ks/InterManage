import { ChevronRightIcon, RefreshCwIcon } from 'lucide-react'
import { useState } from 'react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { formatDocumentDate, formatMoney } from '@/features/documents/format'
import { useRunTodaySales, useTodaySales, useTodaySalesArticles } from '@/features/market/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { displayCode } from '@/features/sales/nomenclature-levels'
import { ReportExportButtons } from '@/features/sales/report-export'
import { ReportEmpty, ReportError, ReportHeader, ReportStats, ReportToolbar } from '@/features/sales/report-layout'
import { formatPercent, nomenclatureName, StatTile } from '@/features/sales/report-parts'
import { ApiError } from '@/lib/api'
import { todayIso } from '@/lib/dates'
import type { TodaySales, TodaySalesLine } from '@/lib/types'
import { cn } from '@/lib/utils'

const quantityFormat = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 1 })
const pointsFormat = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 1, signDisplay: 'exceptZero' })
const weekday = new Intl.DateTimeFormat('pl-PL', { weekday: 'long' })
const COLUMNS = 8

const lineName = (line: TodaySalesLine) =>
  line.code === '' ? 'Bez nomenklatury' : line.name ? nomenclatureName(line.name) : 'Brak nazwy w nomenklaturze'

/** O ile punktów procentowych zmienił się udział w obrocie. */
const points = (row: { share: number | null; previousShare: number | null }) =>
  row.previousShare == null ? null : (row.share ?? 0) - row.previousShare

/**
 * Sprzedaż trwającego dnia z Mercalys po nomenklaturze. Mercalys nie podaje godzin, więc z tym samym dniem tydzień temu
 * porównuje się udział działu w obrocie, a nie kwoty: ta z całego dnia zawsze byłaby wyższa.
 */
export function TodaySalesReport({ storeId }: { storeId: string }) {
  const report = useTodaySales(storeId)
  const run = useRunTodaySales(storeId)
  const canRun = useCan('STORE_AGENT', 'EDIT')

  return (
    <>
      <ReportHeader
        title="Sprzedaż dzisiaj"
        actions={
          canRun && (
            <Button
              variant="outline"
              size="lg"
              loading={run.isPending}
              onClick={() =>
                run.mutate(undefined, {
                  onSuccess: () => toast.success('Komputer sklepu pobierze sprzedaż z Mercalys'),
                  onError: (error) =>
                    toast.error(error instanceof ApiError ? error.message : 'Nie udało się zlecić pobrania'),
                })
              }
            >
              <RefreshCwIcon />
              Pobierz teraz
            </Button>
          )
        }
      >
        Które działy sprzedają w trakcie dnia. Raport dochodzi z Mercalys co godzinę, a pełny dzień trafia do
        pozostałych raportów następnego dnia rano.
      </ReportHeader>
      {report.isError ? (
        <ReportError onRetry={() => report.refetch()} error={report.error} />
      ) : !report.data ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : !report.data.day || !report.data.total ? (
        <ReportEmpty>
          Nie ma jeszcze żadnego odczytu. Włącz „Sprzedaż za dziś” w Ustawieniach sklepu → Agent sklepu.
        </ReportEmpty>
      ) : (
        <Results storeId={storeId} report={report.data} day={report.data.day} total={report.data.total} />
      )}
    </>
  )
}

function Results({
  storeId,
  report,
  day,
  total,
}: {
  storeId: string
  report: TodaySales
  day: string
  total: TodaySalesLine
}) {
  const at = report.generatedAt?.slice(11, 16).replace(/^0/, '')
  const before = report.previousDay
    ? `${weekday.format(new Date(`${report.previousDay}T12:00`))} ${formatDocumentDate(report.previousDay)}`
    : ''
  return (
    <>
      <ReportStats>
        <StatTile label="Sprzedaż brutto" value={formatMoney(total.gross)} detail={`stan z ${at}`} tone="strong" />
        <StatTile
          label="Marża"
          value={formatMoney(total.marginValue)}
          detail={`${formatPercent(total.marginPercent)} sprzedaży brutto`}
        />
        {report.previousAvailable && (
          <StatTile label="Cały dzień tydzień temu" value={formatMoney(total.previousGross)} detail={before} />
        )}
      </ReportStats>
      {day !== todayIso() && (
        <p className="mb-4 rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100">
          To ostatni odczyt z {formatDocumentDate(day)}. Dzisiejszej sprzedaży jeszcze nie pobrano.
        </p>
      )}
      <p className="mb-4 text-sm text-pretty text-muted-foreground">
        {report.previousAvailable
          ? `Udział w obrocie porównujemy z całym dniem tydzień temu (${before}). „Zmiana” to różnica w punktach procentowych.`
          : `Bez porównania, bo ${before} nie ma sprzedaży.`}
      </p>
      <ReportToolbar search={<h3 className="text-base font-semibold">Działy</h3>}>
        <ReportExportButtons
          storeId={storeId}
          table={() => ({
            title: 'Sprzedaż dzisiaj',
            notes: [
              `${formatDocumentDate(day)}, stan z ${at}`,
              report.previousAvailable && `Tydzień temu: cały dzień ${before}`,
            ],
            columns: [
              { header: 'Kod', width: 9, value: (line) => (line.code ? displayCode(line.code) : null) },
              { header: 'Nomenklatura', width: 32, value: lineName },
              { header: 'Sprzedaż', kind: 'money', value: (line) => line.gross },
              { header: 'Udział', kind: 'percent', value: (line) => line.share },
              { header: 'Udział tydz. temu', kind: 'percent', value: (line) => line.previousShare },
              { header: 'Ilość', kind: 'number', value: (line) => line.quantity },
              { header: 'Marża zł', kind: 'money', value: (line) => line.marginValue },
              { header: 'Marża %', kind: 'percent', value: (line) => line.marginPercent },
            ],
            rows: report.regions.flatMap((region) => [region, ...region.children]),
          })}
        />
      </ReportToolbar>
      <Card className="py-0">
        <Table className="tabular-nums">
          <TableHeader>
            <TableRow>
              <TableHead>Nomenklatura</TableHead>
              <TableHead className="text-right">Sprzedaż</TableHead>
              <TableHead className="text-right">Udział</TableHead>
              <TableHead className="text-right">Udział tydzień temu</TableHead>
              <TableHead className="text-right">Zmiana</TableHead>
              <TableHead className="text-right">Ilość</TableHead>
              <TableHead className="text-right">Marża zł</TableHead>
              <TableHead className="text-right">Marża %</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {report.regions.map((region) => (
              <LineRows key={region.code} storeId={storeId} line={region} depth={0} />
            ))}
          </TableBody>
          <TableFooter>
            <TableRow>
              <TableCell>Razem</TableCell>
              <TableCell className="text-right">{formatMoney(total.gross)}</TableCell>
              <TableCell colSpan={3} />
              <TableCell className="text-right">{quantityFormat.format(total.quantity)}</TableCell>
              <TableCell className="text-right">{formatMoney(total.marginValue)}</TableCell>
              <TableCell className="text-right">{formatPercent(total.marginPercent)}</TableCell>
            </TableRow>
          </TableFooter>
        </Table>
      </Card>
    </>
  )
}

const INDENT = ['pl-2', 'pl-8', 'pl-14', 'pl-20']

/** Dział z rozwijaniem: podpoziomy nomenklatury, a pod ostatnim jego artykuły. */
function LineRows({ storeId, line, depth }: { storeId: string; line: TodaySalesLine; depth: number }) {
  const [open, setOpen] = useState(false)
  return (
    <>
      <TableRow className={cn(depth === 0 && 'font-medium')}>
        <TableCell className={INDENT[depth]}>
          <button
            type="button"
            aria-expanded={open}
            onClick={() => setOpen(!open)}
            className="flex min-h-8 items-center gap-2 rounded-md text-left focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
          >
            <ChevronRightIcon
              className={cn('size-4 shrink-0 text-muted-foreground transition-transform', open && 'rotate-90')}
            />
            {line.code !== '' && (
              <span className="text-xs font-normal text-muted-foreground">{displayCode(line.code)}</span>
            )}
            {lineName(line)}
          </button>
        </TableCell>
        <Figures row={line} />
      </TableRow>
      {open &&
        (line.children.length > 0 ? (
          line.children.map((child) => <LineRows key={child.code} storeId={storeId} line={child} depth={depth + 1} />)
        ) : (
          <ArticleRows storeId={storeId} code={line.code} depth={depth + 1} />
        ))}
    </>
  )
}

function ArticleRows({ storeId, code, depth }: { storeId: string; code: string; depth: number }) {
  const articles = useTodaySalesArticles(storeId, code)
  if (!articles.data || articles.data.length === 0) {
    return (
      <TableRow>
        <TableCell colSpan={COLUMNS} className={cn('text-muted-foreground', INDENT[depth])}>
          {articles.isError
            ? 'Nie udało się wczytać artykułów.'
            : articles.isPending
              ? 'Wczytuję artykuły…'
              : 'Dziś nic się nie sprzedało.'}
        </TableCell>
      </TableRow>
    )
  }
  return articles.data.map((article) => (
    <TableRow key={article.itm8}>
      <TableCell className={INDENT[depth]}>
        <span className="flex items-center gap-1">
          {article.name ?? article.itm8}
          <ArticleStatsButton article={article} />
        </span>
      </TableCell>
      <Figures row={article} />
    </TableRow>
  ))
}

function Figures({
  row,
}: {
  row: Pick<TodaySalesLine, 'gross' | 'share' | 'previousShare' | 'quantity' | 'marginValue' | 'marginPercent'>
}) {
  const change = points(row)
  const rounded = change == null ? 0 : Math.round(change * 10)
  return (
    <>
      <TableCell className="text-right">{formatMoney(row.gross)}</TableCell>
      <TableCell className="text-right">{formatPercent(row.share)}</TableCell>
      <TableCell className="text-right text-muted-foreground">{formatPercent(row.previousShare)}</TableCell>
      <TableCell
        className={cn(
          'text-right whitespace-nowrap',
          rounded > 0
            ? 'text-emerald-700 dark:text-emerald-400'
            : rounded < 0
              ? 'text-red-700 dark:text-red-400'
              : 'text-muted-foreground',
        )}
      >
        {change == null ? '–' : `${pointsFormat.format(rounded / 10)} p.p.`}
      </TableCell>
      <TableCell className="text-right">{quantityFormat.format(row.quantity)}</TableCell>
      <TableCell className={cn('text-right', row.marginValue < 0 && 'text-red-700 dark:text-red-400')}>
        {formatMoney(row.marginValue)}
      </TableCell>
      <TableCell className="text-right">{formatPercent(row.marginPercent)}</TableCell>
    </>
  )
}

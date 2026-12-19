import { useState } from 'react'
import { ChartColumnIcon, PanelRightOpenIcon } from 'lucide-react'
import { Link } from 'react-router'

import { Button } from '@/components/ui/button'
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { formatMoney, formatPercent, formatPrice, formatQuantity } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { cn } from '@/lib/utils'

import type { AssistantCell, AssistantColumn, AssistantReport, AssistantTable } from './api'

/** Tyle wierszy widać od razu, resztę po kliknięciu. */
const ROWS = 10

const monthFormat = new Intl.DateTimeFormat('pl-PL', { month: 'long', year: 'numeric' })

/** Raporty przy odpowiedzi: otwierają się obok rozmowy z filtrami, które ustawił asystent. */
export function ReportTiles({
  reports,
  openReport,
  onOpen,
}: {
  reports: AssistantReport[]
  /** Adres raportu otwartego obok (bez filtrów zmienionych przez osobę). */
  openReport: string | null
  onOpen: (path: string) => void
}) {
  return reports.map((report) => {
    const open = openReport === report.path
    return (
      <div
        key={report.path}
        className={cn(
          'flex flex-wrap items-center gap-x-3 gap-y-2 rounded-xl border bg-background p-3 dark:bg-input/20',
          open && 'border-ring/60',
        )}
      >
        <ChartColumnIcon aria-hidden className="size-5 shrink-0 text-muted-foreground" />
        <div className="min-w-40 flex-1">
          {/* Link, żeby raport dało się otworzyć też w nowej karcie (środkowy albo prawy przycisk). */}
          <Link to={report.path} className="font-medium underline-offset-4 hover:underline">
            {report.title}
          </Link>
          <p className="text-sm text-pretty text-muted-foreground">{report.details}</p>
        </div>
        <Button variant={open ? 'secondary' : 'outline'} size="sm" onClick={() => onOpen(report.path)}>
          <PanelRightOpenIcon data-icon="inline-start" />
          {open ? 'Raport otwarty' : 'Otwórz raport'}
        </Button>
      </div>
    )
  })
}

/** Tabela z wyniku narzędzia: liczby policzył serwer, nie model. */
export function AnswerTable({ table }: { table: AssistantTable }) {
  const [all, setAll] = useState(false)
  const rows = all ? table.rows : table.rows.slice(0, ROWS)
  return (
    <section aria-label={table.title} className="overflow-hidden rounded-xl border bg-background dark:bg-input/20">
      <h3 className="border-b px-3 py-2.5 text-sm font-medium text-pretty">{table.title}</h3>
      <Table>
        <TableHeader>
          <TableRow>
            {table.columns.map((column) => (
              <TableHead key={column.label} className={cn('px-3', isNumber(column) && 'text-right')}>
                {column.label}
              </TableHead>
            ))}
          </TableRow>
        </TableHeader>
        <TableBody>
          {rows.map((row, index) => (
            <TableRow key={index}>
              {table.columns.map((column, cell) => (
                <TableCell key={column.label} className={cellClass(column)}>
                  {cell === 0 && row.itm8 ? (
                    <span className="flex items-center gap-1">
                      {formatCell(column, row.cells[cell])}
                      <ArticleStatsButton article={{ itm8: row.itm8 }} />
                    </span>
                  ) : (
                    formatCell(column, row.cells[cell])
                  )}
                </TableCell>
              ))}
            </TableRow>
          ))}
        </TableBody>
        {table.total && (
          <TableFooter>
            <TableRow>
              {table.columns.map((column, cell) => (
                <TableCell key={column.label} className={cn(cellClass(column), 'font-semibold')}>
                  {cell === 0 ? table.total?.[0] : formatCell(column, table.total?.[cell])}
                </TableCell>
              ))}
            </TableRow>
          </TableFooter>
        )}
      </Table>
      {table.rows.length > ROWS && (
        <Button variant="ghost" size="sm" className="m-1.5" onClick={() => setAll((current) => !current)}>
          {all ? 'Zwiń' : `Pokaż wszystkie (${table.rows.length})`}
        </Button>
      )}
    </section>
  )
}

const isNumber = ({ kind }: AssistantColumn) => kind !== 'TEXT' && kind !== 'DATE' && kind !== 'MONTH'

const cellClass = (column: AssistantColumn) =>
  cn(
    'px-3 py-2',
    column.kind === 'TEXT' ? 'min-w-32 whitespace-normal' : 'tabular-nums',
    isNumber(column) && 'text-right',
  )

function formatCell({ kind }: AssistantColumn, value: AssistantCell | undefined): string {
  if (value == null) return ''
  if (typeof value === 'string') {
    if (kind === 'DATE') return value.split('-').reverse().join('.')
    if (kind === 'MONTH') return monthFormat.format(new Date(`${value}T12:00:00`))
    return value
  }
  switch (kind) {
    case 'MONEY':
      return `${formatMoney(value)} zł`
    case 'PRICE':
      return `${formatPrice(value)} zł`
    case 'PERCENT':
      return formatPercent(value)
    default:
      return formatQuantity(value)
  }
}

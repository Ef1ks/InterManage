import { useMutation } from '@tanstack/react-query'
import { FileSpreadsheetIcon, PrinterIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { ApiError, downloadPostedFile, printPostedFile } from '@/lib/api'

/**
 * Excel i wydruk tabeli raportu z tym, co jest na ekranie (po filtrach i wyszukiwaniu), wspólne dla raportów bez
 * własnego pliku: przeglądarka wysyła kolumny i wiersze, serwer składa plik (`/reports/table/xlsx|pdf`).
 */
export type ExportKind = 'text' | 'number' | 'money' | 'percent'

export type ExportColumn<T> = {
  header: string
  /** Liczby trafiają do Excela jako liczby; {@code text} (domyślnie) zostaje tekstem, np. EAN z zerami. */
  kind?: ExportKind
  /** Szerokość w znakach; bez niej zależnie od rodzaju. */
  width?: number
  value: (row: T) => string | number | null | undefined
}

export type ReportTableExport<T> = {
  title: string
  /** Opis filtrów i okresu nad tabelą; puste pozycje odpadają. */
  notes?: (string | null | false | undefined)[]
  columns: ExportColumn<T>[]
  rows: readonly T[]
}

const DEFAULT_WIDTH: Record<ExportKind, number> = { text: 14, number: 10, money: 12, percent: 9 }

function requestBody<T>({ title, notes = [], columns, rows }: ReportTableExport<T>) {
  return {
    title,
    notes: notes.filter((note): note is string => typeof note === 'string' && note.trim() !== ''),
    columns: columns.map((column) => ({
      header: column.header,
      kind: (column.kind ?? 'text').toUpperCase(),
      width: column.width ?? DEFAULT_WIDTH[column.kind ?? 'text'],
    })),
    rows: rows.map((row) =>
      columns.map((column) => {
        const value = column.value(row)
        if (value == null || value === '') return null
        return typeof value === 'number' ? (Number.isFinite(value) ? String(value) : null) : value
      }),
    ),
  }
}

const tablePath = (storeId: string, format: 'xlsx' | 'pdf') => `/stores/${storeId}/reports/table/${format}`

const onError = (error: unknown) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować pliku')

/**
 * Przyciski „Excel” i „Drukuj” do paska nad tabelą ({@code ReportToolbar}). {@code table} to funkcja, żeby wiersze
 * składały się dopiero po kliknięciu.
 */
export function ReportExportButtons<T>({
  storeId,
  table,
  disabled,
  print = true,
}: {
  storeId: string
  table: () => ReportTableExport<T>
  disabled?: boolean
  /** {@code false}, gdy raport ma już własny wydruk. */
  print?: boolean
}) {
  const excel = useMutation({
    mutationFn: () => downloadPostedFile(tablePath(storeId, 'xlsx'), requestBody(table()), 'raport.xlsx'),
    meta: { invalidates: false },
  })
  const printing = useMutation({
    mutationFn: () => printPostedFile(tablePath(storeId, 'pdf'), requestBody(table())),
    meta: { invalidates: false },
  })
  return (
    <>
      <Button
        variant="outline"
        size="lg"
        loading={excel.isPending}
        disabled={disabled}
        onClick={() => excel.mutate(undefined, { onError })}
      >
        <FileSpreadsheetIcon />
        Excel
      </Button>
      {print && (
        <Button
          variant="outline"
          size="lg"
          loading={printing.isPending}
          disabled={disabled}
          onClick={() => printing.mutate(undefined, { onError })}
        >
          <PrinterIcon />
          Drukuj
        </Button>
      )}
    </>
  )
}

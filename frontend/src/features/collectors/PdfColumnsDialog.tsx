import { useState } from 'react'
import { FileTextIcon, PrinterIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { ApiError, downloadFile, printFile } from '@/lib/api'

/** Kolumny wydruku listy z kolektora (nazwy jak `CollectorListPdf.Column` w backendzie), w kolejności na kartce. */
const PDF_COLUMNS = [
  { key: 'ITM8', label: 'ITM8' },
  { key: 'BARCODE', label: 'Kod kreskowy EAN (do zeskanowania)' },
  { key: 'EAN', label: 'EAN (same cyfry)' },
  { key: 'NAME', label: 'Nazwa' },
  { key: 'BRAND', label: 'Marka' },
  { key: 'PURCHASE_PRICE', label: 'Cena zakupu netto' },
  { key: 'PURCHASE_VALUE', label: 'Wartość zakupu' },
  { key: 'SALE_PRICE', label: 'Cena sprzedaży szt.' },
  { key: 'SALE_VALUE', label: 'Wartość sprzedaży' },
  { key: 'MARGIN', label: 'Marża %' },
  { key: 'QUANTITY', label: 'Ilość' },
] as const

type PdfColumn = (typeof PDF_COLUMNS)[number]['key']
type Mode = 'print' | 'download'

const DEFAULT: PdfColumn[] = PDF_COLUMNS.map((column) => column.key).filter((key) => key !== 'EAN')

function readColumns(storageKey: string): PdfColumn[] {
  try {
    const saved = JSON.parse(localStorage.getItem(storageKey) ?? 'null') as unknown
    if (Array.isArray(saved)) {
      const known = PDF_COLUMNS.map((column) => column.key).filter((key) => saved.includes(key))
      if (known.length > 0) return known
    }
  } catch {
    // Zepsuty zapis: domyślne kolumny.
  }
  return DEFAULT
}

/**
 * Wydruk albo PDF listy z kolektora (też zwrotu do dostawcy i pliku z kolektora) z wyborem kolumn. Wybór zostaje
 * w przeglądarce osobno dla każdego rodzaju wydruku (`kind`), więc zwrot może mieć ceny, a lista do liczenia nie.
 */
export function usePdfColumnsDialog(kind: string) {
  const [request, setRequest] = useState<{ path: string; mode: Mode } | null>(null)
  return {
    open: (path: string, mode: Mode) => setRequest({ path, mode }),
    dialog: (
      <PdfColumnsDialog
        storageKey={`intermanage.pdfColumns.${kind}`}
        request={request}
        onClose={() => setRequest(null)}
      />
    ),
  }
}

function PdfColumnsDialog({
  storageKey,
  request,
  onClose,
}: {
  storageKey: string
  request: { path: string; mode: Mode } | null
  onClose: () => void
}) {
  const [columns, setColumns] = useState<PdfColumn[]>(() => readColumns(storageKey))
  const [busy, setBusy] = useState(false)

  const toggle = (key: PdfColumn) =>
    setColumns((current) =>
      PDF_COLUMNS.map((column) => column.key).filter((item) => (item === key) !== current.includes(item)),
    )

  const run = async () => {
    if (!request) return
    localStorage.setItem(storageKey, JSON.stringify(columns))
    const path = `${request.path}${request.path.includes('?') ? '&' : '?'}columns=${columns.join(',')}`
    setBusy(true)
    try {
      await (request.mode === 'print' ? printFile(path) : downloadFile(path))
      onClose()
    } catch (error) {
      toast.error(
        error instanceof ApiError
          ? error.message
          : request.mode === 'print'
            ? 'Nie udało się wydrukować.'
            : 'Nie udało się pobrać PDF-a.',
      )
    } finally {
      setBusy(false)
    }
  }

  return (
    <Dialog open={request !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-md">
        <DialogHeader>
          <DialogTitle>{request?.mode === 'download' ? 'Pobierz PDF' : 'Drukuj listę'}</DialogTitle>
          <DialogDescription>Zaznacz, co ma być na kartce. Wybór zostaje na następny raz.</DialogDescription>
        </DialogHeader>
        <ul className="grid gap-px overflow-hidden rounded-lg border bg-border">
          {PDF_COLUMNS.map((column) => (
            <li key={column.key}>
              <label className="flex cursor-pointer items-center gap-2 bg-card px-3 py-2 text-sm hover:bg-muted has-checked:bg-blue-200 has-checked:hover:bg-blue-300 dark:has-checked:bg-blue-950 dark:has-checked:hover:bg-blue-900">
                <input
                  type="checkbox"
                  checked={columns.includes(column.key)}
                  onChange={() => toggle(column.key)}
                  className="size-4 shrink-0 accent-blue-600"
                />
                {column.label}
              </label>
            </li>
          ))}
        </ul>
        <DialogFooter>
          <Button variant="outline" onClick={() => setColumns(DEFAULT)}>
            Domyślne
          </Button>
          <Button onClick={() => void run()} loading={busy} disabled={columns.length === 0}>
            {request?.mode === 'download' ? <FileTextIcon aria-hidden /> : <PrinterIcon aria-hidden />}
            {request?.mode === 'download' ? 'Pobierz PDF' : 'Drukuj'}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { DownloadIcon, PrinterIcon } from 'lucide-react'
import { toast } from 'sonner'

import { MultiComboboxField, SegmentedField, SwitchField } from '@/components/form'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import {
  type ComparisonChange,
  type ComparisonPrintRequest,
  printComparison,
  type SalesScope,
  useSalesNomenclatures,
} from '@/features/sales/api'
import { displayCode, LEVEL_STYLES } from '@/features/sales/nomenclature-levels'
import type { Periods } from '@/features/sales/periods'
import { nomenclatureName } from '@/features/sales/report-parts'
import { ApiError } from '@/lib/api'

type Depth = ComparisonPrintRequest['depth']

const DEPTHS: { value: Depth; label: string }[] = [
  { value: 'REGION', label: 'Rejony' },
  { value: 'FAMILY', label: 'Rodziny' },
  { value: 'SUBFAMILY', label: 'Podrodziny' },
  { value: 'ARTICLE', label: 'Artykuły' },
]

export const SCOPE_OPTIONS: { value: SalesScope; label: string }[] = [
  { value: 'ALL', label: 'Całość' },
  { value: 'PROMOTION', label: 'W promocji' },
  { value: 'REGULAR', label: 'Bez promocji' },
]

/**
 * Wydruk porównania sprzedaży: które nomenklatury (na start filtr z ekranu), do jakiego poziomu rozwinąć wszystko
 * i czy dołożyć pozycje otwarte na ekranie, oraz jaka część sprzedaży (całość, w promocji, bez promocji).
 */
export function ComparisonPrintDialog({
  storeId,
  open,
  onOpenChange,
  periods,
  previousLabel,
  filter,
  expanded,
  scope,
  change,
  gross,
}: {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  periods: Periods
  previousLabel: string
  filter: string[]
  expanded: ReadonlySet<string>
  scope: SalesScope
  change: ComparisonChange
  gross: boolean
}) {
  const nomenclatures = useSalesNomenclatures(storeId)
  const [codes, setCodes] = useState(filter)
  const [depth, setDepth] = useState<Depth>('REGION')
  const [withExpanded, setWithExpanded] = useState(expanded.size > 0)
  const [printScope, setPrintScope] = useState(scope)
  const print = useMutation({
    mutationFn: (mode: 'print' | 'download') => {
      const request: ComparisonPrintRequest = {
        previousFrom: periods.previous.from,
        previousTo: periods.previous.to,
        currentFrom: periods.current.from,
        currentTo: periods.current.to,
        previousLabel,
        nomenclatures: codes,
        depth,
        expanded: withExpanded ? [...expanded] : [],
        scope: printScope,
        change,
        gross,
      }
      return printComparison(storeId, request, mode)
    },
    meta: { invalidates: false },
    onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować wydruku'),
  })

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-4 p-6 sm:max-w-xl">
        <DialogHeader>
          <DialogTitle>Wydruk porównania sprzedaży</DialogTitle>
          <DialogDescription>
            A4 poziomo, ten sam okres co na ekranie. Na górze podsumowanie: całość, w promocji i bez promocji.
          </DialogDescription>
        </DialogHeader>
        <MultiComboboxField
          label="Nomenklatura"
          options={(nomenclatures.data ?? []).map((item) => ({
            value: item.code,
            label: `${displayCode(item.code)} ${nomenclatureName(item.name)}`,
            hint: LEVEL_STYLES[item.level].label,
          }))}
          value={codes}
          onChange={setCodes}
          placeholder="Cały sklep"
        />
        <div className="grid gap-1.5">
          <span className="text-sm font-medium">Rozwiń wszystko do</span>
          <SegmentedField label="Rozwiń wszystko do" options={DEPTHS} value={depth} onChange={setDepth} />
          {depth === 'ARTICLE' && codes.length === 0 && (
            <p className="text-xs text-amber-700 dark:text-amber-400">
              Cały sklep do artykułów to setki stron. Wybierz nomenklatury albo rozwiń tylko wybrane pozycje.
            </p>
          )}
        </div>
        <SwitchField
          label={`Rozwiń też to, co otwarte na ekranie${expanded.size > 0 ? ` (${expanded.size})` : ''}`}
          description="Pozycje rozwinięte w tabeli wydrukują się z rodzinami, podrodzinami albo artykułami pod spodem."
          checked={withExpanded}
          onCheckedChange={setWithExpanded}
          disabled={expanded.size === 0}
        />
        <div className="grid gap-1.5">
          <span className="text-sm font-medium">Wiersze tabeli</span>
          <SegmentedField label="Wiersze tabeli" options={SCOPE_OPTIONS} value={printScope} onChange={setPrintScope} />
        </div>
        <DialogFooter>
          <Button
            variant="outline"
            size="lg"
            loading={print.isPending && print.variables === 'download'}
            disabled={print.isPending}
            onClick={() => print.mutate('download')}
          >
            <DownloadIcon />
            Pobierz PDF
          </Button>
          <Button
            size="lg"
            loading={print.isPending && print.variables === 'print'}
            disabled={print.isPending}
            onClick={() => print.mutate('print')}
          >
            <PrinterIcon />
            Drukuj
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

import { useMemo, useState } from 'react'
import { DownloadIcon, PrinterIcon } from 'lucide-react'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { usePlacedOrders, useSalesNomenclatures, useZeroStock, useZeroStockPdf } from '@/features/sales/api'
import { nomenclatureName } from '@/features/sales/report-parts'
import { matchesOrderFilter, ORDER_FILTERS } from '@/features/sales/zero-stock-selection'
import { ApiError } from '@/lib/api'
import type { NomenclatureOption, ZeroStockOrderFilter } from '@/lib/types'
import { cn } from '@/lib/utils'

const storageKey = (storeId: string) => `intermanage.zeroStockPrint.${storeId}`

/** Działy z ostatniego wydruku w tej przeglądarce. */
function rememberedRegions(storeId: string): string[] {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(storageKey(storeId)) ?? '[]')
    return Array.isArray(value) ? value.filter((code) => typeof code === 'string') : []
  } catch {
    return []
  }
}

function rememberRegions(storeId: string, codes: string[]) {
  try {
    localStorage.setItem(storageKey(storeId), JSON.stringify(codes))
  } catch {
    // Bez localStorage wybór trzeba powtórzyć przy następnym wydruku.
  }
}

/** Szybki wydruk zerówek: wybrane działy (rejony), każdy od nowej kartki, bez przechodzenia przez raport. */
export function ZeroStockPrintDialog({
  storeId,
  open,
  onOpenChange,
}: {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-4 p-6 sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Wydruk działów</DialogTitle>
          <DialogDescription>
            Każdy zaznaczony dział zaczyna się od nowej kartki. Wybór zostaje na następny raz.
          </DialogDescription>
        </DialogHeader>
        {open && <PrintForm storeId={storeId} onDone={() => onOpenChange(false)} />}
      </DialogContent>
    </Dialog>
  )
}

function PrintForm({ storeId, onDone }: { storeId: string; onDone: () => void }) {
  const nomenclatures = useSalesNomenclatures(storeId)
  const regions = useMemo(
    () => (nomenclatures.data ?? []).filter((option) => option.code.length === 2),
    [nomenclatures.data],
  )
  if (nomenclatures.isError) {
    return <p className="text-sm text-destructive">Nie udało się wczytać nomenklatury.</p>
  }
  if (!nomenclatures.data) return <LoadingPanel className="h-72 rounded-lg" />
  if (regions.length === 0) {
    return <p className="text-sm text-muted-foreground">Wgraj nomenklaturę w Imporcie danych.</p>
  }
  return <RegionList storeId={storeId} regions={regions} onDone={onDone} />
}

function RegionList({
  storeId,
  regions,
  onDone,
}: {
  storeId: string
  regions: NomenclatureOption[]
  onDone: () => void
}) {
  const codes = useMemo(() => regions.map((region) => region.code), [regions])
  const report = useZeroStock(storeId, codes)
  const placedOrders = usePlacedOrders(storeId)
  const pdf = useZeroStockPdf(storeId)
  const [selected, setSelected] = useState(() => new Set(rememberedRegions(storeId)))
  const [wantedOrders, setOrders] = useState<ZeroStockOrderFilter>('ALL')
  const orders = placedOrders.data ? wantedOrders : 'ALL'

  const counts = useMemo(() => {
    const result = new Map<string, number>()
    for (const group of report.data?.groups ?? []) {
      const region = group.code.slice(0, 2)
      const count = group.items.filter((item) => matchesOrderFilter(item, orders)).length
      result.set(region, (result.get(region) ?? 0) + count)
    }
    return result
  }, [report.data, orders])

  if (report.isError) return <p className="text-sm text-destructive">Nie udało się policzyć zerówek.</p>
  if (!report.data) return <LoadingPanel className="h-72 rounded-lg" />

  // Dział bez zerówek nie dostaje kartki, ale zaznaczenie zostaje na dzień, w którym znów będzie je miał.
  const printable = codes.filter((code) => selected.has(code) && (counts.get(code) ?? 0) > 0)
  const available = codes.filter((code) => (counts.get(code) ?? 0) > 0)
  const query = { codes: printable, orders, separateRegions: true }

  const toggle = (code: string, on: boolean) =>
    setSelected((current) => {
      const next = new Set(current)
      if (on) next.add(code)
      else next.delete(code)
      return next
    })

  const options = {
    onError: (error: unknown) =>
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować wydruku'),
    onSuccess: () => {
      rememberRegions(storeId, [...selected])
      onDone()
    },
  }

  return (
    <>
      <div className="flex flex-wrap items-center justify-between gap-3">
        {placedOrders.data ? (
          <SegmentedField label="Zamówienia" options={ORDER_FILTERS} value={orders} onChange={setOrders} />
        ) : (
          <p className="text-sm text-muted-foreground">Wszystkie zerówki (bez wgranych zamówień).</p>
        )}
        <div className="flex gap-1">
          <Button variant="ghost" size="sm" onClick={() => setSelected(new Set([...selected, ...available]))}>
            Zaznacz wszystkie
          </Button>
          <Button variant="ghost" size="sm" disabled={selected.size === 0} onClick={() => setSelected(new Set())}>
            Wyczyść
          </Button>
        </div>
      </div>

      <ul className="grid max-h-[55vh] gap-x-4 overflow-y-auto rounded-lg border p-2 sm:grid-cols-2">
        {regions.map((region) => {
          const count = counts.get(region.code) ?? 0
          return (
            <li key={region.code}>
              <label
                className={cn(
                  'flex items-center gap-2 rounded-md px-2 py-1.5 text-sm',
                  count > 0 ? 'cursor-pointer hover:bg-muted' : 'text-muted-foreground',
                )}
              >
                <input
                  type="checkbox"
                  className="size-4 shrink-0 accent-primary"
                  checked={count > 0 && selected.has(region.code)}
                  disabled={count === 0}
                  onChange={(event) => toggle(region.code, event.target.checked)}
                />
                <span className="text-muted-foreground tabular-nums">{region.code}</span>
                <span className="min-w-0 flex-1 truncate" title={nomenclatureName(region.name)}>
                  {nomenclatureName(region.name)}
                </span>
                <span className="text-muted-foreground tabular-nums">{count}</span>
              </label>
            </li>
          )
        })}
      </ul>

      <div className="flex flex-wrap justify-end gap-2">
        <Button
          variant="outline"
          size="lg"
          loading={pdf.download.isPending}
          disabled={printable.length === 0 || pdf.print.isPending}
          onClick={() => pdf.download.mutate(query, options)}
        >
          <DownloadIcon />
          Pobierz PDF
        </Button>
        <Button
          size="lg"
          loading={pdf.print.isPending}
          disabled={printable.length === 0 || pdf.download.isPending}
          onClick={() => pdf.print.mutate(query, options)}
        >
          <PrinterIcon />
          Drukuj działy ({printable.length})
        </Button>
      </div>
    </>
  )
}

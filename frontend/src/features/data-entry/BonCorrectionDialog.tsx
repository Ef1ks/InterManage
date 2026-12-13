import { ClipboardCopyIcon } from 'lucide-react'
import { useMemo, useState } from 'react'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { formatDocumentDate, formatPrice, formatQuantity } from '@/features/documents/format'
import { todayIso } from '@/lib/dates'
import { cn } from '@/lib/utils'

import { useCorrectionDeliveries, useCorrectionDeliveryLines } from './api'
import {
  bonCorrectionItems,
  bonCorrectionPrice,
  bonLineKey,
  buildCorrectionMacro,
  formatMacroPrice,
  formatMacroQuantity,
  isBaseProtocol,
  mergeBonLines,
  readPrint,
  savePrint,
} from './correction-macro'
import { parseNumber } from './grid-values'
import { RemoteCorrectionButton, RemoteCorrectionStatus, useRemoteCorrection } from './RemoteCorrection'
import type { CorrectionProtocolType } from './mercalys-macro'

const PROTOCOLS: { value: CorrectionProtocolType; label: string }[] = [
  { value: '7', label: '7 · nasz błąd' },
  { value: '8', label: '8 · błąd dostawcy' },
]

const BASE_PROTOCOL = { value: '9' as const, label: '9 · korekta z bazy' }

/**
 * Korekta bonu zwykłej faktury bez korekty z KSeF: pracownik wybiera typ protokołu (7 nasz błąd, 8 błąd dostawcy),
 * a w tabeli z liniami przyjęcia (domyślnie ilości z PZ) zaznacza pozycje, których dotyczy, i wpisuje poprawne ilości.
 * Cena sama się przelicza z wartości bonu (1,2 po 28 zł poprawione na 6: ta sama wartość 33,60 zł, cena 5,60 zł), ale można ją wpisać;
 * puste pole wraca do wyliczonej. Z zaznaczonych powstaje to samo makro co przy korekcie z KSeF.
 */
export function BonCorrectionDialog({
  storeId,
  invoiceId,
  invoiceNumber,
  open,
  onOpenChange,
}: {
  storeId: string
  invoiceId: string
  invoiceNumber: string | null
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  const deliveries = useCorrectionDeliveries(storeId, invoiceId, '', open)
  const bons = useMemo(() => (deliveries.data ?? []).filter((item) => item.matched), [deliveries.data])
  const [bonId, setBonId] = useState<string | null>(null)
  const bon = bons.find((item) => item.id === bonId) ?? bons[0] ?? null
  const lines = useCorrectionDeliveryLines(storeId, open ? invoiceId : null, bon?.id ?? null)
  const merged = useMemo(() => (lines.data ? mergeBonLines(lines.data) : []), [lines.data])

  const base = isBaseProtocol(bon?.supplierCode, null)
  const protocols = base ? [...PROTOCOLS, BASE_PROTOCOL] : PROTOCOLS
  const [protocol, setProtocol] = useState<CorrectionProtocolType | null>(null)
  const type = protocol && protocols.some((item) => item.value === protocol) ? protocol : base ? '9' : '8'
  const [print, setPrint] = useState(readPrint)

  // Wpisane ilości i zaznaczenia dla bonu: inny bon albo ponowne otwarcie zaczyna od ilości z PZ.
  const [texts, setTexts] = useState<Record<string, string>>({})
  // Ceny wpisane ręcznie; bez wpisu cena wychodzi z wartości bonu i poprawnej ilości.
  const [prices, setPrices] = useState<Record<string, string>>({})
  const [checked, setChecked] = useState<Set<string>>(() => new Set())
  const reset = () => {
    setTexts({})
    setPrices({})
    setChecked(new Set())
  }
  const changeOpen = (next: boolean) => {
    if (!next) reset()
    onOpenChange(next)
  }

  const textOf = (id: string, bonQuantity: number | null) => texts[id] ?? formatMacroQuantity(bonQuantity ?? 0)
  const rows = merged.map((line) => {
    const id = bonLineKey(line)
    const text = textOf(id, line.quantity)
    const value = parseNumber(text)
    const wrongQuantity = value === null || value === undefined || value < 0
    const autoPrice = bonCorrectionPrice(line, wrongQuantity ? (line.quantity ?? 0) : value)
    const typed = prices[id]
    const manual = typed !== undefined && typed.trim() !== ''
    const parsedPrice = manual ? parseNumber(typed) : autoPrice
    const wrongPrice = parsedPrice === null || parsedPrice === undefined || parsedPrice < 0
    return {
      line,
      id,
      text,
      value: wrongQuantity ? null : value,
      priceText: typed ?? formatMacroPrice(autoPrice),
      price: wrongPrice ? null : parsedPrice,
      manual,
      invalid: wrongQuantity || wrongPrice,
    }
  })
  const selected = rows.filter((row) => checked.has(row.id))
  const invalid = selected.some((row) => row.invalid)
  const allChecked = rows.length > 0 && selected.length === rows.length

  const toggle = (id: string, on: boolean) =>
    setChecked((current) => {
      const next = new Set(current)
      if (on) next.add(id)
      else next.delete(id)
      return next
    })

  const remote = useRemoteCorrection(storeId, invoiceId, open)

  const pickedItems = () => {
    if (!bon || selected.length === 0 || invalid) return null
    const corrections = new Map(selected.map((row) => [row.id, { quantity: row.value ?? 0, price: row.price ?? 0 }]))
    return bonCorrectionItems(bon.number, merged, corrections)
  }

  const runRemotely = async (agentId?: string) => {
    const items = pickedItems()
    if (!items) return
    const job = await remote.run(items, type, print, agentId)
    if (job?.status === 'DONE') toast.success(`Korekta wprowadzona: ${items.length} poz.`)
  }

  const copy = async () => {
    const items = pickedItems()
    if (!items) return
    try {
      await navigator.clipboard.writeText(buildCorrectionMacro(items, todayIso(), type, print))
    } catch {
      toast.error('Nie udało się skopiować makra do schowka')
      return
    }
    toast.success(`Makro w schowku: ${items.length} poz.`, {
      description: `Protokół typu ${type}. Naciśnij Alt+E, a odtwarzacz sam otworzy Mercalys i zapyta przed zakończeniem.${
        print ? ' Po zakończeniu wydrukuje PDF.' : ''
      }`,
    })
    changeOpen(false)
  }

  return (
    <Dialog open={open} onOpenChange={changeOpen}>
      <DialogContent className="gap-4 p-6 sm:max-w-3xl">
        <DialogHeader>
          <DialogTitle>Korekta bonu{invoiceNumber ? ` faktury ${invoiceNumber}` : ''}</DialogTitle>
          <DialogDescription>
            Zaznacz pozycje, których dotyczy korekta, i wpisz poprawne ilości (domyślnie są z przyjęcia). Cena przelicza
            się sama, żeby wartość z bonu się nie zmieniła, ale możesz wpisać własną. Makro założy w Mercalys protokół
            wybranego typu, wpisze zaznaczone pozycje i zapyta przed zakończeniem; na komputerze sklepu zakończy korektę
            bez pytania.
          </DialogDescription>
        </DialogHeader>

        <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
          <SegmentedField
            label="Typ protokołu"
            options={protocols}
            value={type}
            onChange={(value) => setProtocol(value)}
          />
          {bons.length > 1 && (
            <SegmentedField
              label="Bon"
              options={bons.map((item) => ({ value: item.id, label: `Bon ${item.number}` }))}
              value={bon?.id ?? ''}
              onChange={(value) => {
                reset()
                setBonId(value)
              }}
            />
          )}
          {bon && (
            <p className="text-xs text-muted-foreground">
              Bon <span className="font-semibold text-foreground tabular-nums">{bon.number}</span>
              {' · '}
              {[formatDocumentDate(bon.documentDate), bon.supplierName].filter(Boolean).join(' · ')}
            </p>
          )}
        </div>

        {deliveries.isError || lines.isError ? (
          <p className="text-sm text-destructive">Nie udało się wczytać przyjęcia.</p>
        ) : deliveries.isPending || (bon && lines.isPending) ? (
          <LoadingPanel className="h-48 rounded-xl" />
        ) : !bon ? (
          <p className="rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900 dark:text-amber-50">
            Nie znalazłem przyjęcia tej faktury w raportach dokumentów. Wgraj aktualny raport dokumentów albo przypnij
            fakturę do przyjęcia.
          </p>
        ) : rows.length === 0 ? (
          <p className="text-sm text-muted-foreground">Przyjęcie nie ma pozycji.</p>
        ) : (
          <div className="max-h-[50svh] overflow-y-auto rounded-xl border" data-drag-select-scope>
            <table className="w-full text-left text-sm">
              <thead className="sticky top-0 z-10 bg-popover text-xs text-muted-foreground">
                <tr>
                  <th className="w-0 px-3 py-2">
                    <input
                      type="checkbox"
                      aria-label="Zaznacz wszystkie"
                      checked={allChecked}
                      onChange={(event) =>
                        setChecked(event.target.checked ? new Set(rows.map((row) => row.id)) : new Set())
                      }
                      className="size-4 accent-blue-600"
                    />
                  </th>
                  <th className="w-full px-3 py-2 font-medium">Artykuł</th>
                  <th className="px-3 py-2 text-right font-medium">Na bonie</th>
                  <th className="px-3 py-2 text-right font-medium">Ilość poprawna</th>
                  <th className="px-3 py-2 text-right font-medium">Cena na bonie</th>
                  <th className="px-3 py-2 text-right font-medium">Cena poprawna</th>
                </tr>
              </thead>
              <tbody className="divide-y">
                {rows.map(({ line, id, text, value, priceText, price, manual, invalid: wrong }) => {
                  const on = checked.has(id)
                  const changed = value !== null && line.quantity !== null && Math.abs(value - line.quantity) > 0.0005
                  const priceChanged =
                    price !== null && line.purchasePrice !== null && Math.abs(price - line.purchasePrice) > 0.005
                  const wrongQuantity = value === null
                  const wrongPrice = price === null
                  return (
                    <tr key={id} className={cn(on && 'bg-sky-100 dark:bg-sky-950/50')}>
                      <td className="px-3 py-1.5">
                        <input
                          type="checkbox"
                          aria-label={`Koryguj ${line.name ?? line.itm8}`}
                          checked={on}
                          onChange={(event) => toggle(id, event.target.checked)}
                          className="size-4 accent-blue-600"
                        />
                      </td>
                      <td className="max-w-0 px-3 py-1.5">
                        <span className="block truncate font-medium">{line.name ?? '—'}</span>
                        <span className="block text-xs text-muted-foreground tabular-nums">
                          ITM8 {line.itm8.replace(/^0+/, '')}
                          {line.ean && ` · EAN ${line.ean}`}
                        </span>
                      </td>
                      <td className="px-3 py-1.5 text-right whitespace-nowrap tabular-nums">
                        {line.quantity === null ? '–' : formatQuantity(line.quantity)}
                      </td>
                      <td className="px-3 py-1.5 text-right">
                        <input
                          inputMode="decimal"
                          value={text}
                          aria-label={`Ilość poprawna ${line.name ?? line.itm8}`}
                          aria-invalid={on && wrongQuantity}
                          onFocus={(event) => event.target.select()}
                          onChange={(event) => {
                            setTexts((current) => ({ ...current, [id]: event.target.value }))
                            toggle(id, true)
                          }}
                          className={cn(
                            'h-8 w-24 rounded-md border border-input bg-background px-2 text-right tabular-nums outline-none focus-visible:ring-3 focus-visible:ring-ring/40 dark:bg-input/30',
                            changed && 'font-semibold',
                            on && wrongQuantity && 'border-destructive ring-3 ring-destructive/20',
                          )}
                        />
                      </td>
                      <td className="px-3 py-1.5 text-right whitespace-nowrap text-muted-foreground tabular-nums">
                        {line.purchasePrice === null ? '–' : `${formatPrice(line.purchasePrice)} zł`}
                      </td>
                      <td className="px-3 py-1.5 text-right">
                        <input
                          inputMode="decimal"
                          value={priceText}
                          aria-label={`Cena poprawna ${line.name ?? line.itm8}`}
                          aria-invalid={on && wrong && wrongPrice}
                          title={
                            manual
                              ? 'Cena wpisana ręcznie; wyczyść pole, żeby wróciła wyliczona'
                              : 'Cena wyliczona z wartości bonu'
                          }
                          onFocus={(event) => event.target.select()}
                          onChange={(event) => {
                            setPrices((current) => ({ ...current, [id]: event.target.value }))
                            toggle(id, true)
                          }}
                          onBlur={(event) => {
                            if (event.target.value.trim() !== '') return
                            setPrices((current) => {
                              const next = { ...current }
                              delete next[id]
                              return next
                            })
                          }}
                          className={cn(
                            'h-8 w-24 rounded-md border border-input bg-background px-2 text-right tabular-nums outline-none focus-visible:ring-3 focus-visible:ring-ring/40 dark:bg-input/30',
                            priceChanged && 'font-semibold',
                            !manual && 'text-muted-foreground',
                            priceChanged && !manual && 'text-foreground',
                            on && wrong && wrongPrice && 'border-destructive ring-3 ring-destructive/20',
                          )}
                        />
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
        )}

        {invalid && (
          <p className="text-sm text-destructive">Popraw ilości i ceny zaznaczonych pozycji (liczba, najmniej 0).</p>
        )}

        <RemoteCorrectionStatus remote={remote} />

        <DialogFooter className="items-center">
          <label className="mr-auto flex cursor-pointer items-center gap-2 text-xs">
            <input
              type="checkbox"
              checked={print}
              onChange={(event) => {
                setPrint(event.target.checked)
                savePrint(event.target.checked)
              }}
              className="size-4 accent-blue-600"
            />
            Drukuj po zakończeniu
          </label>
          <Button variant="outline" onClick={() => changeOpen(false)}>
            Anuluj
          </Button>
          <Button
            variant={remote.ready ? 'outline' : 'default'}
            disabled={!bon || selected.length === 0 || invalid}
            onClick={() => void copy()}
          >
            <ClipboardCopyIcon />
            {selected.length > 0 ? `Generuj makro (${selected.length} poz.)` : 'Generuj makro'}
          </Button>
          <RemoteCorrectionButton
            remote={remote}
            disabled={!bon || selected.length === 0 || invalid}
            onRun={(agentId) => void runRemotely(agentId)}
          />
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

import { useState } from 'react'

import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { MACRO_REPORTS, REPORT_TITLES, type MacroReport } from '@/features/imports/import-sources'

type Props = {
  open: boolean
  onOpenChange: (open: boolean) => void
  /** Chwila ostatniego wgrania każdego raportu (ms, 0 = nigdy): na start zaznaczone są te bez wgrania z dzisiaj. */
  lastImported: Record<MacroReport, number>
  onConfirm: (kinds: MacroReport[]) => void
}

/** „Wybrane raporty” w aktualizacji na komputerze sklepu: które raporty makro ma zapisać z Mercalys. */
export function DataUpdateReportsDialog({ open, onOpenChange, lastImported, onConfirm }: Props) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-5 p-6 sm:max-w-md">
        {open && (
          <ReportChoice lastImported={lastImported} onCancel={() => onOpenChange(false)} onConfirm={onConfirm} />
        )}
      </DialogContent>
    </Dialog>
  )
}

const timeFormat = new Intl.DateTimeFormat('pl-PL', { hour: '2-digit', minute: '2-digit' })
const dateFormat = new Intl.DateTimeFormat('pl-PL', { day: 'numeric', month: 'numeric' })

const importedToday = (at: number) => at > 0 && new Date(at).toDateString() === new Date().toDateString()

function lastImportLabel(at: number) {
  if (at === 0) return 'jeszcze nie wgrany'
  return importedToday(at) ? `dziś o ${timeFormat.format(at)}` : `ostatnio ${dateFormat.format(at)}`
}

function ReportChoice({
  lastImported,
  onCancel,
  onConfirm,
}: {
  lastImported: Record<MacroReport, number>
  onCancel: () => void
  onConfirm: (kinds: MacroReport[]) => void
}) {
  const [chosen, setChosen] = useState(
    () => new Set<MacroReport>(MACRO_REPORTS.filter((kind) => !importedToday(lastImported[kind]))),
  )
  const all = chosen.size === MACRO_REPORTS.length
  const toggle = (kind: MacroReport) =>
    setChosen((current) => {
      const next = new Set(current)
      if (next.has(kind)) next.delete(kind)
      else next.add(kind)
      return next
    })

  return (
    <>
      <DialogHeader>
        <DialogTitle>Wybrane raporty</DialogTitle>
        <DialogDescription>
          Makro na komputerze sklepu zapisze z Mercalys tylko zaznaczone raporty, a agent sam je wgra.
        </DialogDescription>
      </DialogHeader>

      <ul className="grid gap-1.5">
        <li>
          <label className="flex cursor-pointer items-center gap-3 rounded-lg px-2 py-1.5 text-sm font-medium hover:bg-accent">
            <input
              type="checkbox"
              checked={all}
              onChange={() => setChosen(all ? new Set() : new Set(MACRO_REPORTS))}
              className="size-4 accent-blue-600"
            />
            Zaznacz wszystkie
          </label>
        </li>
        {MACRO_REPORTS.map((kind) => (
          <li key={kind}>
            <label className="flex cursor-pointer items-center gap-3 rounded-lg border px-3 py-2 text-sm hover:bg-accent has-checked:border-blue-600 has-checked:bg-blue-100 dark:has-checked:bg-blue-950/60">
              <input
                type="checkbox"
                checked={chosen.has(kind)}
                onChange={() => toggle(kind)}
                className="size-4 accent-blue-600"
              />
              <span className="font-medium">{REPORT_TITLES[kind]}</span>
              <span className="ml-auto text-xs text-muted-foreground">{lastImportLabel(lastImported[kind])}</span>
            </label>
          </li>
        ))}
      </ul>

      <DialogFooter>
        <Button variant="ghost" onClick={onCancel}>
          Anuluj
        </Button>
        <Button
          disabled={chosen.size === 0}
          onClick={() => onConfirm(MACRO_REPORTS.filter((kind) => chosen.has(kind)))}
        >
          Aktualizuj ({chosen.size})
        </Button>
      </DialogFooter>
    </>
  )
}

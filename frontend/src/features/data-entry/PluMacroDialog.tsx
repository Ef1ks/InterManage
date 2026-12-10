import { useState } from 'react'
import { ClipboardCopyIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { useAgentComputers } from '@/features/agent-macros/api'
import { RemoteMacroButton, RemoteMacroStatus, useRemoteMacro } from '@/features/agent-macros/RemoteMacro'
import { useCan } from '@/features/auth/api'
import { cn } from '@/lib/utils'

import { useDepositKinds } from './api'
import { DepositSelect } from './DepositSelect'
import { buildPluMacro, type PluSection, type PluType } from './mercalys-macro'
import type { PluItem } from './plu-macro'

const PLU_TYPES: { value: PluType; label: string }[] = [
  { value: '2', label: 'Na wagę (kg)' },
  { value: '1', label: 'Na sztuki' },
]

/** Szybki wybór terminu spożycia; pusty = makro go nie wpisuje. */
const SHELF_LIFE_PRESETS: { days: string; label: string }[] = [
  { days: '', label: 'Brak' },
  { days: '10', label: 'Wędliny · 10 dni' },
  { days: '4', label: 'Sery · 4 dni' },
]

/** Wybrana sekcja wagi i format etykiety każdej sekcji: ustawienie stanowiska, zapamiętane w przeglądarce. */
const SETTINGS_KEY = 'intermanage.pluMacro'
const SECTIONS: PluSection[] = ['1', '2']

type Settings = { section: PluSection; formats: Record<PluSection, string> }

const DEFAULT_SETTINGS: Settings = { section: '1', formats: { '1': '83', '2': '' } }

function readSettings(): Settings {
  try {
    const saved = JSON.parse(localStorage.getItem(SETTINGS_KEY) ?? 'null') as Partial<Settings> | null
    if (saved) {
      return {
        section: saved.section === '2' ? '2' : '1',
        formats: { ...DEFAULT_SETTINGS.formats, ...saved.formats },
      }
    }
  } catch {
    // brak dostępu do localStorage: domyślne ustawienia
  }
  return DEFAULT_SETTINGS
}

function writeSettings(settings: Settings) {
  try {
    localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings))
  } catch {
    // ustawienie zostaje tylko do zamknięcia okna
  }
}

type Props = {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  items: PluItem[]
}

/**
 * Makro kodów PLU: każdy nowy kod 24 musi mieć w Mercalys kod PLU z sekcji wagi, komentarz „KOD: <PLU>” i format etykiety.
 * Lista to tylko nowe artykuły (z kartoteki mają już kod PLU), na start wszystkie zaznaczone; makro przechodzi je po
 * kolei w jednej pętli.
 */
export function PluMacroDialog({ storeId, open, onOpenChange, items }: Props) {
  const depositKinds = useDepositKinds(storeId, open).data ?? []
  const [deposits, setDeposits] = useState<Record<string, number>>({})
  const [settings, setSettings] = useState(readSettings)
  const [excluded, setExcluded] = useState<Set<string>>(new Set())
  const [pluType, setPluType] = useState<PluType>('2')
  const [shelfLife, setShelfLife] = useState('')
  const [wasOpen, setWasOpen] = useState(false)
  const canRunRemotely = useCan('DATA_ENTRY', 'EDIT')
  const { data: computers = [] } = useAgentComputers(storeId, canRunRemotely && open)
  const remote = useRemoteMacro(storeId, { matches: (job) => job.kind === 'PLU_CODES' })

  // Każde otwarcie: wszystkie zaznaczone, na wagę, bez terminu spożycia (zależą od towaru, nie od stanowiska).
  if (open !== wasOpen) {
    setWasOpen(open)
    if (open) {
      setExcluded(new Set())
      setPluType('2')
      setShelfLife('')
      setDeposits({})
    }
  }

  const chosen = items.filter((item) => !excluded.has(item.ean))
  const withDeposit = chosen.filter((item) => item.ean in deposits).length
  const format = settings.formats[settings.section].trim()
  const shelfLifeDays = shelfLife === '' ? null : Number(shelfLife)
  const formatError = /^\d{1,2}$/.test(format)
    ? shelfLifeDays === 0
      ? 'Termin spożycia: co najmniej 1 dzień albo „Brak”'
      : null
    : 'Wpisz format etykiety tej sekcji (1-2 cyfry)'

  const update = (next: Settings) => {
    setSettings(next)
    writeSettings(next)
  }

  const toggle = (ean: string) =>
    setExcluded((current) => {
      const next = new Set(current)
      if (next.has(ean)) next.delete(ean)
      else next.add(ean)
      return next
    })

  /** Na komputerze sklepu: ten sam przebieg składa serwer; wynik zostaje w oknie. */
  const runRemotely = async (agentId?: string) => {
    const result = await remote.run({
      macro: 'plu-codes',
      items: chosen.map((item) => ({ ean: item.ean, deposit: deposits[item.ean] ?? null })),
      section: settings.section,
      labelFormat: format,
      pluType,
      shelfLifeDays,
      agentId,
    })
    if (result?.status === 'DONE') toast.success(`Kody PLU są w Mercalys: ${chosen.length}`)
    else if (result?.status === 'FAILED') toast.error('Makro nie nadało wszystkich kodów PLU')
  }

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(
        buildPluMacro({
          eans: chosen.map((item) => item.ean),
          section: settings.section,
          labelFormat: format,
          pluType,
          shelfLifeDays,
          deposits: Object.fromEntries(
            chosen.flatMap((item) => (item.ean in deposits ? [[item.ean, deposits[item.ean]]] : [])),
          ),
        }),
      )
    } catch {
      toast.error('Nie udało się skopiować makra do schowka')
      return
    }
    toast.success(`Makro w schowku: ${chosen.length} kod${chosen.length === 1 ? '' : 'ów'} PLU`, {
      description:
        `Naciśnij Alt+E. Sekcja wagi ${settings.section}, format etykiety ${format}, ` +
        `${pluType === '2' ? 'na wagę' : 'na sztuki'}` +
        (shelfLifeDays ? `, termin spożycia ${shelfLifeDays} dni` : ', bez terminu spożycia') +
        (withDeposit > 0 ? `, z kaucją: ${withDeposit}.` : '.'),
    })
    onOpenChange(false)
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-4 p-6 sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Kody PLU dla wagi</DialogTitle>
          <DialogDescription>
            Każdy nowy kod 24 musi mieć kod PLU. Makro po kolei otwiera kartę artykułu, ustawia jednostkę kg (i kaucję,
            gdy ją wybierzesz przy artykule) na karcie i jednostkę przy EAN-ie, nadaje kod PLU z sekcji wagi, wpisuje
            termin spożycia na karcie PLU, „KOD: …” w tekście dowolnym i ustawia format etykiety. Najpierw wczytaj w
            Mercalys plik nowych artykułów.
          </DialogDescription>
        </DialogHeader>

        <div className="flex flex-wrap items-end gap-4">
          <div className="grid gap-1 text-sm">
            <span className="text-muted-foreground">Sekcja wagi</span>
            <div className="flex gap-1">
              {SECTIONS.map((section) => (
                <Button
                  key={section}
                  variant={settings.section === section ? 'default' : 'outline'}
                  className="w-12"
                  onClick={() => update({ ...settings, section })}
                >
                  {section}
                </Button>
              ))}
            </div>
          </div>
          {SECTIONS.map((section) => (
            <label key={section} className="grid gap-1 text-sm">
              <span
                className={cn('text-muted-foreground', settings.section === section && 'font-medium text-foreground')}
              >
                Format etykiety, sekcja {section}
              </span>
              <Input
                inputMode="numeric"
                maxLength={2}
                className="w-24 tabular-nums dark:bg-input/30"
                value={settings.formats[section]}
                onChange={(event) =>
                  update({
                    ...settings,
                    formats: { ...settings.formats, [section]: event.target.value.replace(/\D/g, '') },
                  })
                }
              />
            </label>
          ))}
        </div>

        <div className="flex flex-wrap items-end gap-4">
          <div className="grid gap-1 text-sm">
            <span className="text-muted-foreground">Typ PLU</span>
            <div className="flex gap-1">
              {PLU_TYPES.map((type) => (
                <Button
                  key={type.value}
                  variant={pluType === type.value ? 'default' : 'outline'}
                  onClick={() => setPluType(type.value)}
                >
                  {type.label}
                </Button>
              ))}
            </div>
          </div>
          <div className="grid gap-1 text-sm">
            <span className="text-muted-foreground">Termin spożycia</span>
            <div className="flex flex-wrap items-center gap-1">
              {SHELF_LIFE_PRESETS.map((preset) => (
                <Button
                  key={preset.label}
                  variant={shelfLife === preset.days ? 'default' : 'outline'}
                  onClick={() => setShelfLife(preset.days)}
                >
                  {preset.label}
                </Button>
              ))}
              <Input
                inputMode="numeric"
                maxLength={3}
                aria-label="Termin spożycia w dniach"
                placeholder="dni"
                className="w-16 tabular-nums dark:bg-input/30"
                value={shelfLife}
                onChange={(event) => setShelfLife(event.target.value.replace(/\D/g, '').replace(/^0+(?=\d)/, ''))}
              />
            </div>
          </div>
        </div>

        {items.length === 0 ? (
          <p className="text-sm text-muted-foreground">
            W tabeli nie ma nowych artykułów z kodem 24. Artykuł z kartoteki zaznacz w tabeli.
          </p>
        ) : (
          <div className="grid max-h-[50vh] gap-0.5 overflow-y-auto rounded-lg border p-2">
            {items.map((item) => (
              <div
                key={item.ean}
                className={cn(
                  'flex items-center gap-2 rounded-md pr-1 text-sm hover:bg-muted',
                  !excluded.has(item.ean) && 'bg-primary/10',
                )}
              >
                <label className="flex min-w-0 flex-1 cursor-pointer items-center gap-3 px-2 py-1">
                  <input
                    type="checkbox"
                    className="size-4 accent-primary"
                    checked={!excluded.has(item.ean)}
                    onChange={() => toggle(item.ean)}
                  />
                  <span className="tabular-nums">{item.ean}</span>
                  <span className="min-w-0 flex-1 truncate">{item.name}</span>
                  {item.inCatalog && (
                    <span className="shrink-0 rounded bg-muted px-1.5 py-0.5 text-xs text-muted-foreground">
                      z kartoteki
                    </span>
                  )}
                </label>
                {depositKinds.length > 0 && (
                  <DepositSelect
                    kinds={depositKinds}
                    value={deposits[item.ean] ?? null}
                    noneLabel="Bez kaucji"
                    aria-label={`Kaucja: ${item.name}`}
                    className="w-44 shrink-0"
                    onChange={(code) =>
                      setDeposits((current) => {
                        const next = { ...current }
                        if (code === null) delete next[item.ean]
                        else next[item.ean] = code
                        return next
                      })
                    }
                  />
                )}
              </div>
            ))}
          </div>
        )}

        {remote.job && (
          <RemoteMacroStatus
            job={remote.job}
            onCancel={remote.cancel}
            onClose={remote.close}
            onResume={remote.resume}
          />
        )}

        <div className="flex flex-wrap items-center justify-end gap-3">
          {formatError && <p className="mr-auto text-sm text-destructive">{formatError}</p>}
          {canRunRemotely && computers.length > 0 && (
            <RemoteMacroButton
              variant="outline"
              computers={computers}
              label="Na wolnym komputerze"
              busy={remote.busy}
              disabled={chosen.length === 0 || formatError !== null || remote.busy}
              onRun={(agentId) => void runRemotely(agentId)}
            />
          )}
          <Button onClick={() => void copy()} disabled={chosen.length === 0 || formatError !== null}>
            <ClipboardCopyIcon />
            Skopiuj makro{chosen.length > 0 && ` (${chosen.length})`}
          </Button>
        </div>
      </DialogContent>
    </Dialog>
  )
}

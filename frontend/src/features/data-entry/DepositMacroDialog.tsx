import { useState } from 'react'
import { ClipboardCopyIcon } from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useAgentComputers } from '@/features/agent-macros/api'
import { RemoteMacroButton, RemoteMacroStatus, useRemoteMacro } from '@/features/agent-macros/RemoteMacro'
import { useCan } from '@/features/auth/api'
import { cn } from '@/lib/utils'

import { useDepositKinds } from './api'
import { DepositSelect } from './DepositSelect'
import { guessDeposit, type DepositItem } from './deposit-macro'
import { buildDepositMacro } from './mercalys-macro'

type Props = {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  items: DepositItem[]
}

/**
 * Makro samej kaucji: zaznaczone artykuły dostają w Mercalys kod kaucji na karcie artykułu. Na start zaznaczone są te,
 * które AI uznało za artykuły z kaucją, a kod jest podpowiadany z nazwy (puszka, PET, szkło); oba da się zmienić.
 */
export function DepositMacroDialog({ storeId, open, onOpenChange, items }: Props) {
  const kindsQuery = useDepositKinds(storeId, open)
  const kinds = kindsQuery.data ?? []
  const [chosen, setChosen] = useState<Set<string>>(new Set())
  /** Kod wybrany ręcznie przy artykule; bez wpisu podpowiedź z nazwy albo kod dla wszystkich. */
  const [codes, setCodes] = useState<Record<string, number>>({})
  const [fallback, setFallback] = useState<number | null>(null)
  const [wasOpen, setWasOpen] = useState(false)
  const canRunRemotely = useCan('DATA_ENTRY', 'EDIT')
  const { data: computers = [] } = useAgentComputers(storeId, canRunRemotely && open)
  // Kaucje przyjęcia dostawy mają w `reference` id dostawy: tu tylko zlecone z tego okna.
  const remote = useRemoteMacro(storeId, { matches: (job) => job.kind === 'DEPOSIT' && job.reference === null })

  // Każde otwarcie: zaznaczone artykuły z kaucją od AI, kody z podpowiedzi.
  if (open !== wasOpen) {
    setWasOpen(open)
    if (open) {
      setChosen(new Set(items.filter((item) => item.ai).map((item) => item.ean)))
      setCodes({})
      setFallback(null)
    }
  }

  const codeOf = (item: DepositItem) => codes[item.ean] ?? guessDeposit(item, kinds, fallback)
  const selected = items.filter((item) => chosen.has(item.ean))
  const withoutCode = selected.filter((item) => codeOf(item) === null).length

  const toggle = (ean: string) =>
    setChosen((current) => {
      const next = new Set(current)
      if (next.has(ean)) next.delete(ean)
      else next.add(ean)
      return next
    })

  const setAll = (code: number | null) => {
    setFallback(code)
    // Kod dla wszystkich nadpisuje też wybory przy zaznaczonych artykułach.
    setCodes((current) => {
      const next = { ...current }
      for (const item of selected) {
        if (code === null) delete next[item.ean]
        else next[item.ean] = code
      }
      return next
    })
  }

  /** Na komputerze sklepu: to samo makro składa serwer; wynik zostaje w oknie. */
  const runRemotely = async (agentId?: string) => {
    const items = selected.map((item) => ({ ean: item.ean, deposit: codeOf(item) as number }))
    const result = await remote.run({ macro: 'deposits', items, agentId })
    if (result?.status === 'DONE') toast.success(`Kaucje są w Mercalys: ${items.length}`)
    else if (result?.status === 'FAILED') toast.error('Makro nie ustawiło wszystkich kaucji')
  }

  const copy = async () => {
    const macroItems = selected.map((item) => ({ ean: item.ean, deposit: codeOf(item) as number }))
    try {
      await navigator.clipboard.writeText(buildDepositMacro(macroItems))
    } catch {
      toast.error('Nie udało się skopiować makra do schowka')
      return
    }
    toast.success(
      `Makro w schowku: kaucja dla ${macroItems.length} ${macroItems.length === 1 ? 'artykułu' : 'artykułów'}`,
      {
        description: 'Naciśnij Alt+E. Nowe artykuły muszą już być w Mercalys (wczytany plik nowych artykułów).',
      },
    )
    onOpenChange(false)
  }

  const error =
    kindsQuery.isSuccess && kinds.length === 0
      ? 'Brak listy opakowań zwrotnych: wgraj ją w Imporcie danych'
      : withoutCode > 0
        ? `Wybierz kaucję dla zaznaczonych artykułów (${withoutCode})`
        : null

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-4 p-6 sm:max-w-3xl">
        <DialogHeader>
          <DialogTitle>Kaucje w Mercalys</DialogTitle>
          <DialogDescription>
            Makro po kolei otwiera kartę artykułu, wpisuje kod kaucji i zatwierdza kartę; artykuł, który ma już ten kod,
            pomija. Zaznaczone na start są artykuły, które AI uznało za artykuły z kaucją. Najpierw wczytaj w Mercalys
            plik nowych artykułów.
          </DialogDescription>
        </DialogHeader>

        {kindsQuery.isPending ? (
          <LoadingPanel className="h-72 rounded-xl" />
        ) : items.length === 0 ? (
          <p className="text-sm text-muted-foreground">W tabeli nie ma artykułów z EAN-em.</p>
        ) : (
          <>
            {kinds.length > 0 && (
              <div className="flex flex-wrap items-center gap-3 text-sm">
                <span className="text-muted-foreground">Kaucja dla zaznaczonych</span>
                <DepositSelect
                  kinds={kinds}
                  value={fallback}
                  noneLabel="Z nazwy artykułu"
                  aria-label="Kaucja dla zaznaczonych artykułów"
                  className="w-72"
                  onChange={setAll}
                />
              </div>
            )}
            <div className="grid max-h-[50vh] gap-0.5 overflow-y-auto rounded-lg border p-2">
              {items.map((item) => {
                const isChosen = chosen.has(item.ean)
                return (
                  <div
                    key={item.ean}
                    className={cn(
                      'flex items-center gap-2 rounded-md pr-1 text-sm hover:bg-muted',
                      isChosen && 'bg-primary/10',
                    )}
                  >
                    <label className="flex min-w-0 flex-1 cursor-pointer items-center gap-3 px-2 py-1">
                      <input
                        type="checkbox"
                        className="size-4 accent-primary"
                        checked={isChosen}
                        onChange={() => toggle(item.ean)}
                      />
                      <span className="tabular-nums">{item.ean}</span>
                      <span className="min-w-0 flex-1 truncate" title={item.invoiceName ?? undefined}>
                        {item.name || item.invoiceName}
                      </span>
                      {item.ai && (
                        <span className="shrink-0 rounded bg-amber-200 px-1.5 py-0.5 text-xs font-medium text-amber-950 dark:bg-amber-800/70 dark:text-amber-50">
                          AI: kaucja
                        </span>
                      )}
                      {item.inCatalog && (
                        <span className="shrink-0 rounded bg-muted px-1.5 py-0.5 text-xs text-muted-foreground">
                          z kartoteki
                        </span>
                      )}
                    </label>
                    {isChosen && kinds.length > 0 && (
                      <DepositSelect
                        kinds={kinds}
                        value={codeOf(item)}
                        aria-label={`Kaucja: ${item.name}`}
                        className="w-56 shrink-0"
                        onChange={(code) => code !== null && setCodes((current) => ({ ...current, [item.ean]: code }))}
                      />
                    )}
                  </div>
                )
              })}
            </div>
          </>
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
          {error && <p className="mr-auto text-sm text-destructive">{error}</p>}
          {canRunRemotely && computers.length > 0 && (
            <RemoteMacroButton
              variant="outline"
              computers={computers}
              label="Na wolnym komputerze"
              busy={remote.busy}
              disabled={selected.length === 0 || error !== null || remote.busy}
              onRun={(agentId) => void runRemotely(agentId)}
            />
          )}
          <Button onClick={() => void copy()} disabled={selected.length === 0 || error !== null}>
            <ClipboardCopyIcon />
            Skopiuj makro{selected.length > 0 && ` (${selected.length})`}
          </Button>
        </div>
      </DialogContent>
    </Dialog>
  )
}

import { CircleAlertIcon, ClipboardCopyIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useAgentComputers } from '@/features/agent-macros/api'
import { RemoteMacroButton, RemoteMacroStatus, useRemoteMacro } from '@/features/agent-macros/RemoteMacro'
import { useCan } from '@/features/auth/api'
import { cn } from '@/lib/utils'

import { buildTransferMacro, type TransferMacroItem } from './transfer-macro'

type Props = {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  items: TransferMacroItem[]
  /** Wiersze tabeli bez EAN-u albo ilości: makro ich nie bierze. */
  skipped: number
}

const number = (value: number) => value.toLocaleString('pl-PL', { maximumFractionDigits: 3 })

/**
 * Przeniesienie stanów z tabeli: na komputerze sklepu (wymaga artykułu na minusie i na plusie, bo nikt tam nie patrzy)
 * albo makro do schowka. Ponowienia nie ma: przeniesienie puszczone drugi raz zmieniłoby stan podwójnie.
 */
export function TransferMacroDialog({ storeId, open, onOpenChange, items, skipped }: Props) {
  const canRunRemotely = useCan('DATA_ENTRY', 'EDIT')
  const { data: computers = [] } = useAgentComputers(storeId, canRunRemotely && open)
  // Przeniesienia z asystenta mają w `reference` id zlecenia: tu tylko zlecone z tego okna.
  const remote = useRemoteMacro(storeId, { matches: (job) => job.kind === 'STOCK_TRANSFER' && job.reference === null })

  const minus = items.filter(({ quantity }) => quantity < 0)
  const plus = items.filter(({ quantity }) => quantity > 0)
  const error =
    minus.length === 0
      ? 'Żaden artykuł nie ma ilości na minusie: wpisz ją przy artykule, z którego schodzi stan'
      : plus.length === 0
        ? 'Żaden artykuł nie ma ilości na plusie: wpisz ją przy artykule, który dostaje stan'
        : items.length > 300
          ? 'Naraz można przenieść stan najwyżej 300 artykułów'
          : null

  const runRemotely = async (agentId?: string) => {
    const moved = items.filter(({ quantity }) => quantity !== 0)
    const result = await remote.run({ macro: 'stock-transfer', items: moved, agentId })
    if (result?.status === 'DONE') toast.success('Stany są przeniesione w Mercalys')
    else if (result?.status === 'FAILED') toast.error('Makro stanęło. Sprawdź w Mercalys, czy stan jest przeniesiony')
  }

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(buildTransferMacro(items))
    } catch {
      toast.error('Nie udało się skopiować makra do schowka')
      return
    }
    toast.success(`Makro w schowku: ${items.length} poz.`, {
      description: 'Naciśnij Alt+E, a odtwarzacz sam otworzy Mercalys i przeniesie stany.',
    })
    onOpenChange(false)
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-4 p-6 sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Przeniesienie stanów w Mercalys</DialogTitle>
          <DialogDescription>
            Ilość na minusie schodzi ze stanu, na plusie na niego wchodzi. Wartość zakupu przechodzi razem ze stanem,
            np. 1 karton za 100 zł na 20 sztuk daje 5 zł za sztukę. Na końcu idzie wydruk.
          </DialogDescription>
        </DialogHeader>

        <ul className="max-h-[50vh] divide-y overflow-y-auto rounded-lg border">
          {[...minus, ...plus].map(({ ean, name, quantity }, index) => (
            <li key={`${ean}-${index}`} className="flex items-center gap-3 px-3 py-2 text-sm">
              <span
                className={cn(
                  'min-w-16 shrink-0 rounded-md px-2 py-0.5 text-center font-semibold tabular-nums',
                  quantity < 0
                    ? 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100'
                    : 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
                )}
              >
                {quantity < 0 ? '−' : '+'}
                {number(Math.abs(quantity))}
              </span>
              <span className="min-w-0 flex-1 truncate">{name}</span>
              <span className="shrink-0 text-muted-foreground tabular-nums">{ean}</span>
            </li>
          ))}
        </ul>

        {skipped > 0 && (
          <p className="flex items-start gap-1 text-sm font-medium text-amber-900 dark:text-amber-200">
            <CircleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
            Pominięte bez EAN-u albo ilości: {skipped}
          </p>
        )}

        {remote.job && <RemoteMacroStatus job={remote.job} onCancel={remote.cancel} onClose={remote.close} />}
        {remote.job?.status === 'FAILED' && (
          <p className="text-sm font-medium text-destructive">
            Zanim zlecisz je jeszcze raz, sprawdź w Mercalys, czy stan nie jest już przeniesiony.
          </p>
        )}

        <div className="flex flex-wrap items-center justify-end gap-3">
          {error && <p className="mr-auto basis-64 text-sm text-destructive">{error}</p>}
          <Button variant="outline" onClick={() => void copy()} disabled={items.length === 0}>
            <ClipboardCopyIcon />
            Skopiuj makro
          </Button>
          {canRunRemotely && computers.length > 0 && (
            <RemoteMacroButton
              computers={computers}
              label="Przenieś na komputerze sklepu"
              busy={remote.busy}
              disabled={error !== null || remote.busy}
              onRun={(agentId) => void runRemotely(agentId)}
            />
          )}
        </div>
      </DialogContent>
    </Dialog>
  )
}

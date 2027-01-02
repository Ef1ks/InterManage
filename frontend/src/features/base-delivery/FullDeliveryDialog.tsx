import { CheckIcon, CircleAlertIcon, LoaderCircleIcon, PlayIcon, RotateCcwIcon } from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useAgentComputers } from '@/features/agent-macros/api'
import { RemoteMacroStatus, useRemoteMacro } from '@/features/agent-macros/RemoteMacro'
import { useCan } from '@/features/auth/api'
import { ApiError } from '@/lib/api'
import type { BaseDelivery, BaseDeliveryRun } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useBaseDeliveryRun, useStartBaseDeliveryRun } from './api'
import { CompleteDeliveryButton, CompletedNote } from './CompleteDelivery'
import type { Difference } from './differences'
import { DifferencesView } from './DifferencesView'

type Props = {
  storeId: string
  delivery: BaseDelivery | null
  open: boolean
  onOpenChange: (open: boolean) => void
}

const STAGES: { key: Exclude<BaseDeliveryRun['stage'], 'DONE' | 'NOTE_FILE'>; label: string }[] = [
  { key: 'ARTICLES', label: 'Nowe artykuły (CADBEZP na 538 i 88110)' },
  { key: 'CARDS', label: 'Kaucje z bonu i odblokowanie na kasie (Przejście na kasy 2 albo 4)' },
  { key: 'COLLECT', label: 'Zbieranie brakujących ITM8 (bez bonu w Obsłudze BL bazy: plik dostawy)' },
  { key: 'APPLY', label: 'Uzupełnianie ITM8' },
  { key: 'RECEIVE', label: 'Integracja bonów i zapis różnic' },
  { key: 'CLOSE', label: 'Zakończenie dostawy' },
]
const ORDER = ['ARTICLES', 'CARDS', 'COLLECT', 'APPLY', 'RECEIVE', 'CLOSE', 'DONE']

const time = (value: string) =>
  new Date(value).toLocaleString('pl-PL', { day: 'numeric', month: 'numeric', hour: '2-digit', minute: '2-digit' })

/**
 * „Wprowadź całą dostawę”: serwer ustawia ceny mięsa z BL, przenosi warzywa do Kontroli cen zakupów świeżych i po kolei zleca makra
 * na wolnym komputerze sklepu (ITM8, integracja bonów, zakończenie). Bez różnic dostawa zamyka się sama; przy różnicach
 * przebieg staje i pokazuje je tutaj.
 */
export function FullDeliveryDialog({ storeId, delivery, open, onOpenChange }: Props) {
  const canRun = useCan('BASE_DELIVERY', 'EDIT')
  const { data: computers = [] } = useAgentComputers(storeId, open && canRun)
  const run = useBaseDeliveryRun(storeId, open ? (delivery?.id ?? null) : null)
  const start = useStartBaseDeliveryRun(storeId, delivery?.id ?? '')
  const current = run.data ?? null
  const remote = useRemoteMacro(storeId, { matches: (job) => job.id === current?.jobId })
  const running = current?.status === 'RUNNING'
  const completed = Boolean(delivery?.completedAt)
  const ready = canRun && computers.length > 0

  const begin = () =>
    start.mutate(undefined, {
      onSuccess: (data) =>
        toast.success(data.stage === 'RECEIVE' ? 'Wprowadzanie dostawy wznowione' : 'Wprowadzanie dostawy ruszyło', {
          description: started(data),
        }),
      onError: (error) =>
        toast.error(error instanceof ApiError ? error.message : 'Nie udało się zacząć wprowadzania dostawy'),
    })

  const differences: Difference[] = (current?.differences ?? []).map((item, index) => ({
    key: `${item.kind}:${item.itm8 ?? item.ean ?? item.name}:${index}`,
    kinds: [item.kind],
    itm8: item.itm8,
    articleItm8: item.itm8,
    ean: item.ean,
    name: item.name,
    carriers: item.carriers,
    sheetQuantity: item.sheetQuantity,
    programQuantity: item.programQuantity,
    sheetPrice: item.sheetPrice,
    programPrice: item.programPrice,
  }))

  return (
    <Dialog open={open && delivery !== null} onOpenChange={onOpenChange}>
      <DialogContent className="flex flex-col gap-5 p-6 sm:max-w-6xl">
        <DialogHeader>
          <DialogTitle>Wprowadź całą dostawę · bon {delivery?.number}</DialogTitle>
          <DialogDescription>
            Ceny mięsa ustawią się z ceny BL, warzywa trafią do Kontroli cen zakupów świeżych, a komputer sklepu po
            kolei wczyta nowe artykuły, uzupełni ITM8, zintegruje bony i zapisze różnice. Bez różnic dostawa zakończy
            się sama.
          </DialogDescription>
        </DialogHeader>

        {run.isPending ? (
          <LoadingPanel className="h-48 rounded-xl" />
        ) : (
          <>
            {delivery && <CompletedNote delivery={delivery} />}
            <ol className="grid gap-1.5" aria-label="Etapy">
              {STAGES.map((stage) => (
                <StageRow key={stage.key} label={stage.label} state={stageState(current, stage.key)} />
              ))}
            </ol>

            {current && (
              <div className="grid gap-1 text-sm">
                {current.message && (
                  <p
                    className={cn(
                      'max-h-[30vh] overflow-y-auto rounded-lg px-3 py-2 font-medium wrap-anywhere whitespace-pre-line',
                      current.status === 'DONE' &&
                        'bg-emerald-200 text-emerald-950 dark:bg-emerald-900 dark:text-emerald-50',
                      current.status === 'RUNNING' && 'bg-sky-200 text-sky-950 dark:bg-sky-900 dark:text-sky-50',
                      current.status === 'STOPPED' &&
                        'bg-amber-200 text-amber-950 dark:bg-amber-900 dark:text-amber-50',
                      current.status === 'FAILED' && 'bg-red-200 text-red-950 dark:bg-red-900 dark:text-red-50',
                    )}
                  >
                    {current.message}
                  </p>
                )}
                <p className="text-muted-foreground">
                  {started(current)}
                  {current.startedBy
                    ? ` · zaczął ${current.startedBy}, ${time(current.startedAt)}`
                    : ` · automat po pobraniu bonu, ${time(current.startedAt)}`}
                </p>
              </div>
            )}

            {running && remote.job && (
              <RemoteMacroStatus job={remote.job} onCancel={remote.cancel} onClose={remote.close} />
            )}

            {current?.status === 'STOPPED' && differences.length > 0 && (
              <DifferencesView result={{ differences, compared: 0 }} />
            )}

            {!ready && !completed && current?.status !== 'DONE' && (
              <p className="rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900 dark:text-amber-50">
                {canRun
                  ? 'Sklep nie ma komputera z agentem, więc makr nie ma gdzie uruchomić.'
                  : 'Wprowadzanie może zlecić osoba z prawem zmian we wprowadzaniu danych.'}
              </p>
            )}

            {(completed || current?.status !== 'DONE') && (
              <div className="flex flex-wrap items-center justify-end gap-2">
                {current && !running && !completed && (
                  <span className="mr-auto text-sm text-muted-foreground">
                    Po poprawkach w Mercalys wznów: przebieg ruszy od etapu, na którym stanął.
                  </span>
                )}
                {delivery && (
                  <CompleteDeliveryButton storeId={storeId} delivery={delivery} size="xl" disabled={running} />
                )}
                {!completed && (
                  <Button size="xl" disabled={!ready || running} loading={start.isPending} onClick={begin}>
                    {current ? <RotateCcwIcon /> : <PlayIcon />}
                    {current ? 'Wznów' : 'Wprowadź całą dostawę'}
                  </Button>
                )}
              </div>
            )}
          </>
        )}
      </DialogContent>
    </Dialog>
  )
}

type StageState = 'waiting' | 'running' | 'done' | 'stopped'

function stageState(run: BaseDeliveryRun | null, stage: string): StageState {
  if (!run) return 'waiting'
  // Plik dostawy to część zbierania ITM8 (drugie podejście po zapisie pliku).
  const at = ORDER.indexOf(run.stage === 'NOTE_FILE' ? 'COLLECT' : run.stage)
  const index = ORDER.indexOf(stage)
  if (run.status === 'DONE' || index < at) return 'done'
  if (index > at) return 'waiting'
  return run.status === 'RUNNING' ? 'running' : 'stopped'
}

function StageRow({ label, state }: { label: string; state: StageState }) {
  return (
    <li className="flex items-center gap-2 text-sm">
      <span
        className={cn(
          'flex size-6 shrink-0 items-center justify-center rounded-full',
          state === 'done' && 'bg-emerald-300 text-emerald-950 dark:bg-emerald-800 dark:text-emerald-50',
          state === 'running' && 'bg-sky-300 text-sky-950 dark:bg-sky-800 dark:text-sky-50',
          state === 'stopped' && 'bg-amber-300 text-amber-950 dark:bg-amber-800 dark:text-amber-50',
          state === 'waiting' && 'bg-muted text-muted-foreground',
        )}
        aria-hidden
      >
        {state === 'done' && <CheckIcon className="size-3.5" />}
        {state === 'running' && <LoaderCircleIcon className="size-3.5 animate-spin" />}
        {state === 'stopped' && <CircleAlertIcon className="size-3.5" />}
      </span>
      <span className={cn(state === 'waiting' && 'text-muted-foreground', state === 'running' && 'font-medium')}>
        {label}
      </span>
    </li>
  )
}

function started(run: BaseDeliveryRun) {
  const parts: string[] = []
  if (run.meatPrices > 0) parts.push(`ceny mięsa z BL: ${run.meatPrices}`)
  if (run.meatPromo > 0) parts.push(`mięso w promocji (cena zwykła makrem): ${run.meatPromo}`)
  if (run.vegetables > 0) parts.push(`warzywa w Kontroli cen zakupów świeżych: ${run.vegetables}`)
  return parts.length === 0 ? 'Bez zmian cen mięsa i bez warzyw.' : parts.join(' · ')
}

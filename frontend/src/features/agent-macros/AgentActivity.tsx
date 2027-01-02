import { Popover } from '@base-ui/react/popover'
import { CircleCheckIcon, CircleSlashIcon, MonitorPlayIcon, TriangleAlertIcon } from 'lucide-react'
import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { useCan } from '@/features/auth/api'
import { useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import type { AgentActivity as Activity, AgentMacroJob } from '@/lib/types'
import { Spinner } from '@/components/Spinner'
import { cn } from '@/lib/utils'

import {
  cancelMacro,
  confirmSuppliersRestored,
  isActive,
  markLoadedByHand,
  moveMacro,
  onComputer,
  type RecentMacro,
  requestDataUpdate,
  restoreMacro,
  restoreSuppliers,
  resumeLabel,
  resumeMacro,
  retryMacro,
  runPendingLabels,
  useAgentActivity,
  useAgentComputers,
} from './api'
import { RemoteMacroButton } from './RemoteMacro'

const time = (value: string) => new Date(value).toLocaleTimeString('pl-PL', { hour: '2-digit', minute: '2-digit' })

const LABELS: Record<AgentMacroJob['status'], string> = {
  QUEUED: 'w kolejce',
  OFFERED: 'odliczanie',
  RUNNING: 'trwa',
  DONE: 'zakończone',
  FAILED: 'błąd',
  NO_COMPUTER: 'brak wolnego komputera',
  CANCELLED: 'anulowane',
}

/** `?makra=tak`: wejście z wiadomości o makrze, które stanęło, od razu z otwartą listą („Spróbuj ponownie”). */
const MACROS_PARAM = 'makra'

const failed = (job: AgentMacroJob) => job.status === 'FAILED' || job.status === 'NO_COMPUTER'

/**
 * Co robi teraz komputer sklepu: makro albo aktualizacja danych, a w okienku ostatnie makra z wynikiem. Stan jest
 * z serwera, więc jest widoczny na każdej stronie i po odświeżeniu.
 */
export function AgentActivity() {
  const store = useCurrentStore()
  const canView = useCan('DATA_ENTRY', 'VIEW')
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { data } = useAgentActivity(store?.id, canView)
  const [params, setParams] = useSearchParams()
  const linked = params.get(MACROS_PARAM) === 'tak'
  const [opened, setOpened] = useState(false)
  if (!store || !canView || !data) return null
  if (data.jobs.length === 0 && !data.update && !data.waitingFiles && !data.supplierOrigin) return null

  const active = data.jobs.find((job) => onComputer(job))
  const queued = data.jobs.filter((job) => job.status === 'QUEUED').length + (data.waitingFiles ? 1 : 0)
  const waiting = queued > 0 ? `w kolejce: ${queued}` : null
  const current = active
    ? `${active.title}${active.computer ? ` · ${active.computer}` : ''}`
    : data.update
      ? `Aktualizacja danych · ${data.update.computer}`
      : null
  const held = data.supplierOrigin
  const status = current && waiting ? `${current} · ${waiting}` : (current ?? (waiting && `Makra ${waiting}`))
  const text = held ? `Makra wstrzymane: dostawca ${held.suppliers.join(', ')}` : status
  const problem = !!held || (!text && data.jobs[0]?.fresh && failed(data.jobs[0]))
  return (
    <Popover.Root
      open={opened || linked}
      onOpenChange={(next) => {
        setOpened(next)
        if (linked && !next) {
          params.delete(MACROS_PARAM)
          setParams(params, { replace: true })
        }
      }}
    >
      <Popover.Trigger
        aria-label={text ? `Komputer sklepu: ${text}` : 'Ostatnie makra na komputerach sklepu'}
        title={text ?? 'Ostatnie makra na komputerach sklepu'}
        className={cn(
          'flex h-8 max-w-64 items-center gap-1.5 rounded-full px-2 text-xs font-medium outline-none focus-visible:ring-2 focus-visible:ring-ring',
          problem
            ? 'bg-red-200 text-red-950 dark:bg-red-950 dark:text-red-100'
            : text
              ? 'bg-sky-200 text-sky-950 dark:bg-sky-950 dark:text-sky-100'
              : 'text-foreground hover:bg-muted',
        )}
      >
        {problem ? (
          <TriangleAlertIcon className="size-4 shrink-0" />
        ) : text ? (
          <Spinner className="size-4 shrink-0" />
        ) : (
          <MonitorPlayIcon className="size-4 shrink-0" />
        )}
        {text && <span className="hidden truncate md:block">{text}</span>}
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Positioner side="bottom" align="end" sideOffset={6} collisionPadding={12} className="z-50">
          <Popover.Popup className="grid max-h-[75vh] w-[28rem] max-w-[calc(100vw-2rem)] origin-(--transform-origin) gap-2 overflow-auto rounded-xl glass-float p-3 text-sm text-popover-foreground outline-none transition-[opacity,scale] duration-150 data-ending-style:scale-95 data-ending-style:opacity-0 data-starting-style:scale-95 data-starting-style:opacity-0 motion-reduce:transition-none">
            <Popover.Title className="px-1 font-semibold">Komputery sklepu</Popover.Title>
            {held && <SupplierOriginAlert storeId={store.id} origin={held} canEdit={canEdit} />}
            {data.update && (
              <div className="flex items-start gap-2 rounded-lg bg-sky-200 px-3 py-2 text-sky-950 dark:bg-sky-950 dark:text-sky-100">
                <Spinner className="mt-0.5 size-4 shrink-0" />
                <p>
                  <span className="font-medium">Aktualizacja danych z Mercalys</span>
                  <br />
                  {data.update.computer}, od {time(data.update.startedAt)}
                </p>
              </div>
            )}
            <ul className="grid gap-1">
              {data.waitingFiles && <WaitingFilesRow files={data.waitingFiles} />}
              {data.jobs.map((job, index) => (
                <JobRow
                  key={job.id}
                  storeId={store.id}
                  job={job}
                  canEdit={canEdit}
                  // Ponawia się tylko najnowsze makro swojego rodzaju.
                  newest={data.jobs.findIndex((other) => other.kind === job.kind) === index}
                />
              ))}
            </ul>
          </Popover.Popup>
        </Popover.Positioner>
      </Popover.Portal>
    </Popover.Root>
  )
}

/** Dostawcy z bazy mogą mieć jeszcze Pochodz. 2 po nieudanym makrze: do powrotu na 1 inne makra sklepu czekają. */
function SupplierOriginAlert({
  storeId,
  origin,
  canEdit,
}: {
  storeId: string
  origin: NonNullable<Activity['supplierOrigin']>
  canEdit: boolean
}) {
  const queryClient = useQueryClient()
  const [busy, setBusy] = useState(false)
  const act = async (action: () => Promise<unknown>, done: string) => {
    setBusy(true)
    try {
      await action()
      toast.success(done)
      await queryClient.invalidateQueries({ queryKey: ['stores', storeId, 'agent-macros'] })
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Brak połączenia z serwerem')
    } finally {
      setBusy(false)
    }
  }
  const suppliers = origin.suppliers.join(', ')
  return (
    <div
      role="alert"
      className="grid gap-2 rounded-lg bg-red-200 px-3 py-2 text-red-950 dark:bg-red-950 dark:text-red-100"
    >
      <div className="flex items-start gap-2">
        <TriangleAlertIcon className="mt-0.5 size-4 shrink-0" />
        <div>
          <p className="font-medium">Makra sklepu są wstrzymane</p>
          <p>
            Makro nowych artykułów stanęło o {time(origin.since)} i dostawca {suppliers} może mieć w Mercalys Pochodz. 2
            zamiast 1.{' '}
            {origin.restoring
              ? 'Komputer sklepu właśnie to przywraca.'
              : 'Nie przyjmuj dostaw z bazy, dopóki nie wróci na 1 (Obsługa → Dostawcy).'}
          </p>
        </div>
      </div>
      {canEdit && (
        <div className="flex flex-wrap gap-2 pl-6">
          {!origin.restoring && (
            <Button
              size="sm"
              loading={busy}
              onClick={() => act(() => restoreSuppliers(storeId), 'Komputer sklepu przywraca dostawców')}
            >
              Przywróć na komputerze
            </Button>
          )}
          <Button
            size="sm"
            variant="outline"
            disabled={busy}
            onClick={() => act(() => confirmSuppliersRestored(storeId), 'Makra sklepu znów ruszają')}
          >
            Sprawdzone, mają 1
          </Button>
        </div>
      )}
    </div>
  )
}

/** Pliki nowych artykułów zapisane przez agenta, na które makro jeszcze nie ruszyło (np. trwa inne makro sklepu). */
function WaitingFilesRow({ files }: { files: NonNullable<Activity['waitingFiles']> }) {
  return (
    <li className="grid gap-1 rounded-lg px-1 py-1.5">
      <div className="flex items-start gap-2">
        <Spinner className="mt-0.5 size-4 shrink-0 text-sky-600 dark:text-sky-400" />
        <div className="min-w-0 flex-1">
          <p className="font-medium break-words">
            Wczytanie nowych artykułów{files.count > 1 ? ` (${files.count} pliki)` : ''}
          </p>
          <p className="text-xs text-muted-foreground">
            {time(files.since)} · {LABELS.QUEUED} · {files.requestedBy}
          </p>
          <p className="mt-0.5 text-xs break-words text-muted-foreground">
            Czeka, aż komputer sklepu skończy inne makro. Ruszy samo.
          </p>
        </div>
      </div>
    </li>
  )
}

function JobRow({
  storeId,
  job,
  canEdit,
  newest,
}: {
  storeId: string
  job: RecentMacro
  canEdit: boolean
  newest: boolean
}) {
  const [busy, setBusy] = useState(false)
  const [asking, setAsking] = useState(false)
  const waiting = job.status === 'OFFERED' || job.status === 'QUEUED'
  // Aktualizacja danych po błędzie rusza od miejsca, w którym stanęła: tylko raporty, których sklep dziś nie wgrał.
  const canResumeUpdate = newest && failed(job) && job.kind === 'DATA_UPDATE'
  const { data: computers = [] } = useAgentComputers(storeId, canEdit && (waiting || canResumeUpdate))
  const act = async (action: () => Promise<unknown>) => {
    setBusy(true)
    try {
      await action()
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Brak połączenia z serwerem')
    } finally {
      setBusy(false)
    }
  }
  // Promocje z kolektora: kolektor po wysyłce mógł już usunąć listę, więc ponowienie jest tutaj.
  const canRetry =
    newest &&
    failed(job) &&
    (job.kind === 'PRODUCT_FILES' ||
      job.kind === 'PRICE_CONTROL' ||
      job.kind === 'PROMO_ENTRY' ||
      job.kind === 'PROTOCOL' ||
      job.kind === 'CORRECTION' ||
      job.kind === 'INVENTORY_LOAD' ||
      job.kind === 'SALE_FIX' ||
      job.kind === 'PENDING_LABELS')
  // Makro z krokami (kody MEA, ITM8, karty, pliki nowych artykułów): od kroku, na którym stanęło, zamiast od początku.
  const canResume = failed(job) && job.resumable
  return (
    <li className="grid gap-1 rounded-lg px-1 py-1.5">
      <div className="flex items-start gap-2">
        {isActive(job) ? (
          <Spinner className="mt-0.5 size-4 shrink-0 text-sky-600 dark:text-sky-400" />
        ) : job.status === 'DONE' ? (
          <CircleCheckIcon className="mt-0.5 size-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
        ) : job.status === 'CANCELLED' ? (
          <CircleSlashIcon className="mt-0.5 size-4 shrink-0 text-muted-foreground" />
        ) : (
          <TriangleAlertIcon className="mt-0.5 size-4 shrink-0 text-red-600 dark:text-red-400" />
        )}
        <div className="min-w-0 flex-1">
          <p className="font-medium break-words">{job.title}</p>
          <p className="text-xs text-muted-foreground">
            {time(job.startedAt ?? job.createdAt)} · {LABELS[job.status]}
            {job.status === 'QUEUED' && job.queuePosition && ` (${job.queuePosition}.)`}
            {job.computer && ` · ${job.computer}`} · {job.requestedBy}
          </p>
          {job.status === 'QUEUED' && job.waitReason && (
            <p className="mt-0.5 text-xs break-words text-muted-foreground">Czeka: {job.waitReason}</p>
          )}
          {failed(job) && job.message && (
            <p className="mt-1 text-xs wrap-anywhere whitespace-pre-line">{job.message}</p>
          )}
          {failed(job) && job.stepsDone !== null && job.stepsTotal > 0 && (
            <p className="mt-0.5 text-xs text-muted-foreground">
              Zrobione przed błędem: {job.stepsDone} z {job.stepsTotal}
            </p>
          )}
        </div>
      </div>
      {((canEdit && (job.status === 'OFFERED' || job.status === 'QUEUED')) ||
        canRetry ||
        (canEdit && (canResumeUpdate || canResume))) && (
        <div className="flex flex-wrap gap-2 pl-6">
          {canEdit && (job.status === 'OFFERED' || job.status === 'QUEUED') && (
            <Button
              size="sm"
              variant="outline"
              loading={busy}
              onClick={() =>
                act(async () => {
                  await cancelMacro(storeId, job.id)
                  toast.success('Makro anulowane', {
                    action: {
                      label: 'Przywróć',
                      onClick: () => {
                        restoreMacro(storeId, job.id).catch((error) =>
                          toast.error(error instanceof ApiError ? error.message : 'Nie udało się przywrócić makra'),
                        )
                      },
                    },
                  })
                })
              }
            >
              Anuluj
            </Button>
          )}
          {canEdit && waiting && computers.length > 1 && (
            <DropdownMenu>
              <DropdownMenuTrigger render={<Button size="sm" variant="outline" disabled={busy} />}>
                Przenieś na inny komputer
              </DropdownMenuTrigger>
              <DropdownMenuContent align="start" className="w-80">
                <DropdownMenuGroup>
                  <DropdownMenuLabel>Uruchom na komputerze</DropdownMenuLabel>
                  <DropdownMenuItem
                    onClick={() =>
                      act(async () => {
                        await moveMacro(storeId, job.id, null)
                        toast.success('Komputer wybierze serwer', { description: job.title })
                      })
                    }
                  >
                    Automatycznie (najpierw preferowany)
                  </DropdownMenuItem>
                  {computers.map((computer) => (
                    <DropdownMenuItem
                      key={computer.id}
                      onClick={() =>
                        act(async () => {
                          await moveMacro(storeId, job.id, computer.id)
                          toast.success(`Makro przeniesione na ${computer.name}`, { description: job.title })
                        })
                      }
                      className="flex-col items-start gap-0"
                    >
                      <span className="font-medium">{computer.name}</span>
                      <span className="text-xs text-muted-foreground">
                        {computer.reason ?? (computer.free ? 'wolny' : 'ktoś na nim pracuje')}
                      </span>
                    </DropdownMenuItem>
                  ))}
                </DropdownMenuGroup>
              </DropdownMenuContent>
            </DropdownMenu>
          )}
          {canResume && canEdit && (
            <Button
              size="sm"
              loading={busy}
              onClick={() =>
                act(async () => {
                  await resumeMacro(storeId, job.id)
                  toast.success('Makro wznowione', { description: job.title })
                })
              }
            >
              {resumeLabel(job)}
            </Button>
          )}
          {canRetry && !canResume && canEdit && (
            <Button
              size="sm"
              loading={busy}
              onClick={() => {
                // Korekta idzie od początku w nowym protokole, więc najpierw pytanie o poprzedni.
                if (job.kind === 'CORRECTION' && !asking) return setAsking(true)
                setAsking(false)
                void act(() =>
                  job.kind === 'PENDING_LABELS' ? runPendingLabels(storeId) : retryMacro(storeId, job.id),
                )
              }}
            >
              {asking ? 'Tak, ponów' : 'Spróbuj ponownie'}
            </Button>
          )}
          {asking && canRetry && (
            <>
              <Button size="sm" variant="outline" disabled={busy} onClick={() => setAsking(false)}>
                Anuluj
              </Button>
              <p className="basis-full text-xs">
                Makro wpisze całą korektę od początku, w nowym protokole. Sprawdź w Mercalys, czy nikt jej już nie
                dokończył, a niedokończony protokół usuń.
              </p>
            </>
          )}
          {canResumeUpdate && canEdit && (
            <RemoteMacroButton
              size="sm"
              plain
              computers={computers}
              label="Dokończ brakujące raporty"
              busy={busy}
              onRun={(agentId) =>
                act(async () => {
                  await requestDataUpdate(storeId, 'MISSING', undefined, agentId, job.id)
                  toast.success('Aktualizacja danych wznowiona', {
                    description: 'Tylko raporty, których ta aktualizacja nie pobrała.',
                  })
                })
              }
            />
          )}
          {canRetry && job.kind === 'PRODUCT_FILES' && (
            <Button
              size="sm"
              variant="outline"
              disabled={busy}
              onClick={() => act(() => markLoadedByHand(storeId, job.id))}
            >
              Wczytane ręcznie
            </Button>
          )}
        </div>
      )}
    </li>
  )
}

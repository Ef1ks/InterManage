import { CircleCheckIcon, MonitorPlayIcon, MoreVerticalIcon, TriangleAlertIcon, XIcon } from 'lucide-react'
import { useEffect, useEffectEvent, useState } from 'react'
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
import { ApiError } from '@/lib/api'
import type { AgentComputer, AgentMacroJob } from '@/lib/types'
import { Spinner } from '@/components/Spinner'
import { cn } from '@/lib/utils'

import {
  cancelMacro,
  followMacro,
  isActive,
  type MacroRequest,
  restoreMacro,
  resumeLabel,
  resumeMacro,
  runMacro,
  useAgentActivity,
} from './api'
import { hiddenResults, hideResult } from './hidden-results'

/** Makra, których podsumowanie warto pokazać także po udanym przebiegu. */
const SHOWN_RESULTS: AgentMacroJob['kind'][] = [
  'MEA_CODES',
  'BASE_RECEIVE',
  'BASE_CLOSE',
  'CAD_PRIORITY',
  'PLU_PRIORITY',
  'INVOICE_CLOSE',
  'CORRECTION',
  'PROTOCOL',
  'INVENTORY_LOAD',
]

type Restore = {
  /** Makra tego okna (rodzaj, bon), które mają wrócić po odświeżeniu strony. */
  matches: (job: AgentMacroJob) => boolean
  /** Koniec makra, którego to okno samo nie doczekało (odświeżona strona, inna karta). */
  onFinished?: (job: AgentMacroJob) => void
}

/**
 * Stan zlecenia makra w oknie: jedno naraz, wynik zostaje do następnego zlecenia. Makro zlecone przed odświeżeniem
 * strony wraca z serwera (trwające albo skończone niedawno), póki ktoś nie schowa jego wyniku.
 */
export function useRemoteMacro(storeId: string, { matches, onFinished }: Restore) {
  const [own, setJob] = useState<AgentMacroJob | null>(null)
  const [starting, setStarting] = useState(false)
  const [hidden, setHidden] = useState(hiddenResults)
  const { data: activity } = useAgentActivity(storeId)
  const latest = activity?.jobs.find(matches)
  const restored = !starting && latest?.fresh && !hidden.includes(latest.id) ? latest : null
  const job = own ?? restored

  const finished = !own && restored && !isActive(restored) ? restored.id : null
  const announceFinished = useEffectEvent(() => {
    if (restored) onFinished?.(restored)
  })
  useEffect(() => {
    if (finished) announceFinished()
  }, [finished])

  const close = () => {
    if (!job) return
    setHidden(hideResult(job.id))
    setJob(null)
  }

  /** Zleca makro i zwraca wynik, a przy błędzie żądania (pokazanym w powiadomieniu) `null`. */
  const run = async (request: MacroRequest) => {
    setStarting(true)
    setJob(null)
    try {
      return await runMacro(storeId, request, (next) => {
        setStarting(false)
        setJob(next)
      })
    } catch (error) {
      setJob(null)
      toast.error('Nie udało się zlecić makra', {
        description: error instanceof ApiError ? error.message : 'Brak połączenia z serwerem',
      })
      return null
    } finally {
      setStarting(false)
    }
  }

  const cancel = async () => {
    if (!job) return
    const id = job.id
    try {
      setJob(await cancelMacro(storeId, id))
      toast.success('Makro anulowane', {
        action: {
          label: 'Przywróć',
          onClick: () => {
            restoreMacro(storeId, id)
              // Dalszy stan przychodzi z serwera (lista makr sklepu), tak jak po odświeżeniu strony.
              .then(() => setJob(null))
              .catch((error) =>
                toast.error(error instanceof ApiError ? error.message : 'Nie udało się przywrócić makra'),
              )
          },
        },
      })
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się anulować makra')
    }
  }

  /** Nieudane makro od kroku, na którym stanęło; koniec idzie do `onFinished` jak przy makrze sprzed odświeżenia. */
  const resume = async () => {
    if (!job) return
    setStarting(true)
    try {
      const next = await resumeMacro(storeId, job.id)
      const finished = await followMacro(storeId, next, (update) => {
        setStarting(false)
        setJob(update)
      })
      onFinished?.(finished)
    } catch (error) {
      toast.error('Nie udało się wznowić makra', {
        description: error instanceof ApiError ? error.message : 'Brak połączenia z serwerem',
      })
    } finally {
      setStarting(false)
    }
  }

  return { job, busy: starting || (job !== null && isActive(job)), run, cancel, close, resume }
}

type ButtonProps = {
  computers: AgentComputer[]
  label: string
  disabled?: boolean
  busy: boolean
  size?: 'xs' | 'sm' | 'default' | 'xl'
  variant?: 'default' | 'outline'
  /** Bez ikony komputera (np. przycisk w wierszu listy makr). */
  plain?: boolean
  onRun: (agentId?: string) => void
}

const ICON_SIZES = { xs: 'icon-xs', sm: 'icon-sm', default: 'icon', xl: 'icon' } as const

/**
 * Przycisk zlecenia; wybór konkretnego komputera jest schowany pod kropkami, bo zwykle wybiera serwer (komputer z
 * Ustawień sklepu dla tego rodzaju makra, inaczej najpierw preferowany).
 */
export function RemoteMacroButton({
  computers,
  label,
  disabled,
  busy,
  size = 'default',
  variant = 'default',
  plain,
  onRun,
}: ButtonProps) {
  return (
    <div className="flex items-center gap-1">
      <Button size={size} variant={variant} disabled={disabled} loading={busy} onClick={() => onRun()}>
        {!plain && <MonitorPlayIcon />}
        {label}
      </Button>
      <DropdownMenu>
        <DropdownMenuTrigger
          render={
            <Button
              variant="ghost"
              size={ICON_SIZES[size]}
              disabled={disabled || busy || computers.length === 0}
              aria-label="Wybierz komputer"
              title="Wybierz komputer"
            />
          }
        >
          <MoreVerticalIcon />
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end" className="w-80">
          <DropdownMenuGroup>
            <DropdownMenuLabel>Uruchom na komputerze</DropdownMenuLabel>
            {computers.map((computer) => (
              <DropdownMenuItem
                key={computer.id}
                onClick={() => onRun(computer.id)}
                className="flex-col items-start gap-0"
              >
                <span className="font-medium">
                  {computer.name}
                  {computer.machineName && (
                    <span className="font-normal text-muted-foreground"> · {computer.machineName}</span>
                  )}
                </span>
                <span className="text-xs text-muted-foreground">
                  {computer.reason
                    ? `${computer.reason}, makro poczeka na ten komputer`
                    : computer.free
                      ? 'wolny'
                      : 'ktoś na nim pracuje'}
                </span>
              </DropdownMenuItem>
            ))}
          </DropdownMenuGroup>
        </DropdownMenuContent>
      </DropdownMenu>
    </div>
  )
}

/** Przebieg zlecenia: gdzie czeka na start, gdzie działa, kto odmówił i wynik. */
export function RemoteMacroStatus({
  job,
  onCancel,
  onClose,
  onResume,
}: {
  job: AgentMacroJob
  onCancel: () => void
  onClose: () => void
  /** Wznowienie od kroku, na którym makro stanęło (przycisk tylko przy makrze, które da się wznowić). */
  onResume?: () => void
}) {
  const failed = job.status === 'FAILED' || job.status === 'NO_COMPUTER'
  const done = job.status === 'DONE'
  const texts: Record<AgentMacroJob['status'], string> = {
    QUEUED:
      job.queuePosition && job.queuePosition > 1
        ? `W kolejce, ${job.queuePosition}. miejsce. Ruszy samo, możesz zamknąć stronę.`
        : 'W kolejce, następne. Ruszy samo, możesz zamknąć stronę.',
    OFFERED: `Odliczanie na komputerze ${job.computer ?? ''}…`,
    RUNNING: `Makro działa na komputerze ${job.computer ?? ''}`,
    DONE: `Makro zakończone na komputerze ${job.computer ?? ''}`,
    FAILED: `Makro zatrzymane na komputerze ${job.computer ?? ''}`,
    NO_COMPUTER: 'Żaden komputer nie jest wolny',
    CANCELLED: 'Makro anulowane',
  }
  return (
    <div
      role="status"
      className={cn(
        'flex items-start gap-3 rounded-lg px-3 py-2.5 text-sm',
        failed
          ? 'bg-red-200 text-red-950 dark:bg-red-950 dark:text-red-100'
          : done
            ? 'bg-emerald-200 text-emerald-950 dark:bg-emerald-950 dark:text-emerald-100'
            : job.status === 'CANCELLED'
              ? 'bg-muted'
              : 'bg-sky-200 text-sky-950 dark:bg-sky-950 dark:text-sky-100',
      )}
    >
      {isActive(job) ? (
        <Spinner className="mt-0.5 size-4 shrink-0" />
      ) : done ? (
        <CircleCheckIcon className="mt-0.5 size-4 shrink-0" />
      ) : (
        <TriangleAlertIcon className="mt-0.5 size-4 shrink-0" />
      )}
      <div className="grid min-w-0 flex-1 gap-0.5">
        <p className="font-medium">{texts[job.status]}</p>
        {job.status === 'QUEUED' && job.waitReason && <p>Czeka: {job.waitReason}</p>}
        {isActive(job) && job.declined.length > 0 && (
          <p>Wcześniej anulowane albo bez odpowiedzi: {job.declined.join(', ')}</p>
        )}
        {(failed || (done && SHOWN_RESULTS.includes(job.kind))) && job.message && (
          <p className="max-h-[40vh] overflow-auto wrap-anywhere whitespace-pre-line">{job.message}</p>
        )}
        {failed && job.stepsDone !== null && job.stepsTotal > 0 && (
          <p>
            Zrobione przed błędem: {job.stepsDone} z {job.stepsTotal}
          </p>
        )}
        {failed && job.resumable && onResume && (
          <div className="mt-1.5">
            <Button size="sm" onClick={onResume}>
              {resumeLabel(job)}
            </Button>
          </div>
        )}
      </div>
      {(job.status === 'OFFERED' || job.status === 'QUEUED') && (
        <Button variant="outline" size="sm" onClick={onCancel}>
          Anuluj
        </Button>
      )}
      {!isActive(job) && (
        <Button variant="ghost" size="icon" className="-my-1 size-7" aria-label="Schowaj wynik makra" onClick={onClose}>
          <XIcon />
        </Button>
      )}
    </div>
  )
}

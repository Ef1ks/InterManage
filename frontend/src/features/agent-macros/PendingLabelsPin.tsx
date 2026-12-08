import { PinIcon } from 'lucide-react'
import { useEffect, useState } from 'react'
import { toast } from 'sonner'

import { useAgentComputers, usePendingLabelsStatus, useRunPendingLabels } from '@/features/agent-macros/api'
import { RemoteMacroButton } from '@/features/agent-macros/RemoteMacro'
import { useCan } from '@/features/auth/api'
import { useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'

function untilText(nextAt: string, now: number): string {
  const at = new Date(nextAt)
  const minutes = Math.ceil((at.getTime() - now) / 60_000)
  if (minutes <= 1) return 'za chwilę'
  if (minutes < 60) return `za ${minutes} min`
  const time = at.toLocaleTimeString('pl-PL', { hour: '2-digit', minute: '2-digit' })
  return at.toDateString() === new Date(now).toDateString() ? `o ${time}` : `jutro o ${time}`
}

/**
 * Przypięty wiersz na górze powiadomień: kiedy automat sklepu wydrukuje oczekujące etykiety i wyśle ceny na kasy,
 * i „Wywołaj teraz” (bez zmiany harmonogramu). Tylko gdy funkcja jest włączona w Funkcjach agenta.
 */
export function PendingLabelsPin({ open }: { open: boolean }) {
  const store = useCurrentStore()
  const agentView = useCan('STORE_AGENT')
  const dataEntryView = useCan('DATA_ENTRY')
  const agentEdit = useCan('STORE_AGENT', 'EDIT')
  const dataEntryEdit = useCan('DATA_ENTRY', 'EDIT')
  const canSee = agentView || dataEntryView
  const canRun = agentEdit || dataEntryEdit
  const { data } = usePendingLabelsStatus(store?.id, canSee && open)
  const run = useRunPendingLabels(store?.id)
  const { data: computers = [] } = useAgentComputers(store?.id ?? '', !!store && canRun && open)
  const [now, setNow] = useState(() => Date.now())

  useEffect(() => {
    // Okienko powiadomień montuje wiersz przy otwarciu, więc start bierze świeżą godzinę z useState.
    if (!open) return
    const timer = window.setInterval(() => setNow(Date.now()), 15_000)
    return () => window.clearInterval(timer)
  }, [open])

  if (!data?.enabled) return null

  const state = data.running
    ? 'Trwa na komputerze sklepu'
    : data.pausedToday
      ? 'Wstrzymane do jutra po błędach makra'
      : 'Najpierw oczekujące etykiety, co godzinę od 6:00 do 15:00'

  const runNow = (agentId?: string) =>
    run.mutate(agentId, {
      onSuccess: () =>
        toast.success('Zlecono etykiety i wysłanie cen na kasy', {
          description: 'Godzinny harmonogram zostaje bez zmian.',
        }),
      onError: (error) =>
        toast.error('Nie udało się wywołać makra', {
          description: error instanceof ApiError ? error.message : undefined,
        }),
    })

  return (
    <div className="flex items-center gap-2 rounded-lg border bg-card px-2.5 py-2">
      <PinIcon className="size-4 shrink-0 text-muted-foreground" aria-label="Przypięte" />
      <div className="grid min-w-0 flex-1 gap-0.5">
        <p className="font-medium">
          Wysłanie cen na kasę{' '}
          {!data.running && data.nextAt && <span className="tabular-nums">{untilText(data.nextAt, now)}</span>}
        </p>
        <p className="text-xs text-muted-foreground">{state}</p>
      </div>
      {canRun && (
        <RemoteMacroButton
          size="xs"
          variant="outline"
          plain
          computers={computers}
          label="Wywołaj teraz"
          busy={run.isPending}
          disabled={data.running}
          onRun={runNow}
        />
      )}
    </div>
  )
}

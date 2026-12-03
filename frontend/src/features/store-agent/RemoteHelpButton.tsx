import { useState } from 'react'
import { ScreenShareIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { ApiError } from '@/lib/api'
import type { StoreAgent, StoreAgents } from '@/lib/types'

import { formatAnydeskId, useRemoteHelp } from './api'

/** Tyle czekamy, zanim otworzymy połączenie: AnyDesk na komputerze sklepu musi wystartować i połączyć się z siecią. */
const START_DELAY_MS = 6_000

/**
 * „Połącz zdalnie”: komputer sklepu uruchamia IntermanageDesk (AutoJob), a po chwili ta przeglądarka otwiera AnyDeska
 * na tym komputerze z ID komputera sklepu (adres `anydesk:<id>`). Bez hasła dostępu bez nadzoru ktoś w sklepie musi
 * połączenie przyjąć.
 */
export function RemoteHelpButton({
  storeId,
  agent,
  refetch,
}: {
  storeId: string
  agent: StoreAgent
  refetch: () => Promise<{ data?: StoreAgents }>
}) {
  const help = useRemoteHelp(storeId)
  const [starting, setStarting] = useState(false)

  const connect = () =>
    help.mutate(agent.id, {
      onSuccess: (result) => {
        setStarting(true)
        const toastId = toast.loading(`Uruchamiam IntermanageDesk na komputerze ${agent.name}…`)
        window.setTimeout(async () => {
          let id = result.anydeskId
          if (!id) {
            const fresh = await refetch().catch(() => null)
            id = fresh?.data?.agents.find((item) => item.id === agent.id)?.anydeskId ?? null
          }
          setStarting(false)
          if (!id) {
            toast.error(`Komputer ${agent.name} nie podał ID AnyDeska`, {
              id: toastId,
              description: 'Sprawdź, czy komputer ma w Dokumentach IntermanageDesk (Do pobrania), i spróbuj ponownie.',
            })
            return
          }
          window.location.href = `anydesk:${id}`
          toast.success(`Łączę z ${agent.name}: AnyDesk ${formatAnydeskId(id)}`, {
            id: toastId,
            description: 'Gdy AnyDesk się nie otworzy, wpisz to ID w swoim AnyDesku.',
          })
        }, START_DELAY_MS)
      },
      onError: (error) =>
        toast.error(error instanceof ApiError ? error.message : 'Nie udało się poprosić komputera o połączenie.'),
    })

  return (
    <Button
      variant="outline"
      size="sm"
      className="shrink-0 self-center"
      loading={help.isPending || starting}
      disabled={!agent.remoteHelp}
      title={
        agent.remoteHelp
          ? 'Uruchamia IntermanageDesk na tym komputerze i łączy się z nim'
          : 'Wymaga agenta 1.16.0 i AutoJob 0.91 na tym komputerze'
      }
      onClick={connect}
    >
      <ScreenShareIcon aria-hidden />
      Połącz zdalnie
    </Button>
  )
}

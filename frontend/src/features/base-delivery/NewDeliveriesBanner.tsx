import { CloudDownloadIcon } from 'lucide-react'
import { useState } from 'react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { formatDocumentDate } from '@/features/documents/format'
import { ApiError, api } from '@/lib/api'
import type { BaseDelivery } from '@/lib/types'

import { useUnopenedBaseDeliveries } from './api'
import { CompleteDeliveryButton } from './CompleteDelivery'

type Props = {
  storeId: string
  /** Bon z liniami: strona wczytuje go do tabeli ze wszystkimi nośnikami. */
  onOpen: (delivery: BaseDelivery) => void
}

/**
 * Bony pobrane w tle z portalu, których nikt jeszcze nie wczytał: jeden klik wczytuje bon do tabeli. Bon znika
 * z banera po pierwszym wczytaniu albo oznaczeniu jako zakończony (w każdej przeglądarce sklepu, przez wiadomość na żywo).
 */
export function NewDeliveriesBanner({ storeId, onOpen }: Props) {
  const { data } = useUnopenedBaseDeliveries(storeId)
  const [opening, setOpening] = useState<string | null>(null)
  if (!data || data.length === 0) return null

  const open = async (id: string) => {
    setOpening(id)
    try {
      onOpen(await api<BaseDelivery>(`/stores/${storeId}/base-deliveries/${id}`))
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się wczytać dokumentu')
    } finally {
      setOpening(null)
    }
  }

  return (
    <section
      aria-label="Nowe dokumenty z bazy"
      className="mb-4 flex flex-wrap items-center gap-x-4 gap-y-2 rounded-xl border border-sky-300 bg-sky-100 px-4 py-3 text-sky-950 dark:border-sky-800 dark:bg-sky-950/60 dark:text-sky-100"
    >
      <span className="flex items-center gap-2 font-medium">
        <CloudDownloadIcon className="size-5 shrink-0" />
        {data.length === 1 ? 'Nowy dokument z bazy, pobrany z portalu' : `Nowe dokumenty z bazy: ${data.length}`}
      </span>
      <ul className="flex flex-wrap gap-2">
        {data.map((delivery) => (
          <li key={delivery.id} className="flex items-center gap-1">
            <Button
              size="sm"
              loading={opening === delivery.id}
              disabled={opening !== null}
              onClick={() => void open(delivery.id)}
            >
              Wczytaj bon {delivery.number}
              <span className="font-normal opacity-80">
                {formatDocumentDate(delivery.deliveryDate)} · {delivery.lineCount} linii
              </span>
            </Button>
            <CompleteDeliveryButton
              storeId={storeId}
              delivery={delivery}
              size="sm"
              variant="ghost"
              disabled={opening !== null}
            />
          </li>
        ))}
      </ul>
    </section>
  )
}

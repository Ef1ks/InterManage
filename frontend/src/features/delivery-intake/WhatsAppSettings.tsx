import { useState } from 'react'
import { LoaderCircleIcon } from 'lucide-react'
import { toast } from 'sonner'

import { SearchableSelectField, SwitchField } from '@/components/form'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog'
import { Button } from '@/components/ui/button'
import {
  useSaveWhatsApp,
  useTestWhatsApp,
  useWhatsApp,
  useWhatsAppConnection,
  useWhatsAppGroups,
} from '@/features/delivery-intake/api'
import { ApiError } from '@/lib/api'
import type { WhatsAppStatus } from '@/lib/types'

const showError = (error: Error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać')

/**
 * Przyjęte dostawy na grupę WhatsApp: połączenie konta kodem QR, wybór grupy i przełącznik. Sekcji nie ma na serwerze
 * bez połączenia z WhatsApp (beta).
 */
export function WhatsAppSettings({ storeId }: { storeId: string }) {
  const { data: status } = useWhatsApp(storeId)
  const connection = useWhatsAppConnection(storeId)
  if (!status?.configured) return null

  const pairing = status.state === 'QR' || status.state === 'CONNECTING'
  return (
    <section className="space-y-4 rounded-xl border bg-card p-5">
      <div>
        <h2 className="text-base font-semibold">WhatsApp</h2>
        <p className="text-sm text-muted-foreground">
          Każda dostawa zgłoszona telefonem trafia od razu na grupę: dostawca, dokument, niezgodności, temperatura i
          zdjęcia palety. Zdjęcia faktur i WZ nie są wysyłane.
        </p>
      </div>

      {status.state !== 'CONNECTED' && status.error && <p className="text-sm text-destructive">{status.error}</p>}

      {status.state === 'CONNECTED' ? (
        <Connected storeId={storeId} status={status} />
      ) : pairing ? (
        <div className="space-y-4">
          {status.state === 'QR' && status.qr ? (
            <div className="flex flex-col gap-5 sm:flex-row sm:items-center">
              <img src={status.qr} alt="Kod QR do połączenia WhatsApp" className="size-56 rounded-lg bg-white p-2" />
              <ol className="list-decimal space-y-2 pl-5 text-sm">
                <li>Otwórz WhatsApp na telefonie z numerem sklepu.</li>
                <li>Wejdź w Ustawienia, potem Połączone urządzenia.</li>
                <li>Dotknij „Połącz urządzenie” i zeskanuj ten kod.</li>
              </ol>
            </div>
          ) : (
            <p className="flex items-center gap-2 text-sm text-muted-foreground">
              <LoaderCircleIcon className="size-4 animate-spin" aria-hidden />
              Łączę z WhatsApp…
            </p>
          )}
          <Button
            variant="outline"
            loading={connection.isPending}
            onClick={() => connection.mutate('disconnect', { onError: showError })}
          >
            Przerwij łączenie
          </Button>
        </div>
      ) : (
        <div className="space-y-3">
          <p className="text-sm text-muted-foreground">
            Najlepiej użyć osobnego numeru sklepu, który należy do grupy. To nieoficjalne połączenie i WhatsApp może
            zablokować konto, które z niego korzysta.
          </p>
          <Button loading={connection.isPending} onClick={() => connection.mutate('connect', { onError: showError })}>
            Połącz WhatsApp
          </Button>
        </div>
      )}
    </section>
  )
}

function Connected({ storeId, status }: { storeId: string; status: WhatsAppStatus }) {
  const groups = useWhatsAppGroups(storeId)
  const save = useSaveWhatsApp(storeId)
  const test = useTestWhatsApp(storeId)
  const connection = useWhatsAppConnection(storeId)
  const [disconnecting, setDisconnecting] = useState(false)

  const options = (groups.data ?? []).map((group) => ({ value: group.id, label: group.name }))
  if (status.groupId && !options.some((option) => option.value === status.groupId)) {
    options.push({ value: status.groupId, label: status.groupName ?? 'Wybrana grupa' })
  }

  const pickGroup = (groupId: string) => {
    if (!groupId || groupId === status.groupId) return
    // Pierwszy wybór grupy od razu włącza wysyłkę, zmiana grupy zostawia przełącznik.
    save.mutate(
      { groupId, enabled: status.groupId ? status.enabled : true },
      { onSuccess: (saved) => toast.success(`Grupa WhatsApp: ${saved.groupName}`), onError: showError },
    )
  }

  return (
    <div className="space-y-4">
      <p className="text-sm">
        Połączony numer: <span className="font-medium tabular-nums">+{status.phone}</span>
        {status.name && <span className="text-muted-foreground"> ({status.name})</span>}
      </p>
      <SearchableSelectField
        label="Grupa"
        options={options}
        value={status.groupId ?? ''}
        onChange={pickGroup}
        hint={
          groups.isError
            ? 'Nie udało się pobrać listy grup. Odśwież stronę.'
            : 'Na liście są grupy, do których należy połączony numer.'
        }
        className="sm:max-w-md"
      />
      <SwitchField
        label="Wysyłaj przyjęte dostawy"
        description="Dostawa anulowana przed wysłaniem nie trafi na grupę."
        checked={status.enabled}
        disabled={!status.groupId || save.isPending}
        onCheckedChange={(enabled) => save.mutate({ groupId: status.groupId, enabled }, { onError: showError })}
        className="sm:max-w-md"
      />
      {status.lastError && (
        <p className="text-sm text-destructive">
          Ostatnia dostawa nie wyszła w całości: {status.lastError}
          {status.waiting > 0 && `. Serwer spróbuje ponownie, w kolejce: ${status.waiting}`}
        </p>
      )}
      <p className="text-sm text-muted-foreground">
        Używaj WhatsApp na tym telefonie przynajmniej raz na dwa tygodnie. Inaczej WhatsApp odłączy serwer i trzeba
        będzie zeskanować kod jeszcze raz.
      </p>
      <div className="flex flex-wrap gap-2">
        <Button
          variant="outline"
          disabled={!status.groupId}
          loading={test.isPending}
          onClick={() =>
            test.mutate(undefined, {
              onSuccess: () => toast.success('Wiadomość testowa jest na grupie'),
              onError: showError,
            })
          }
        >
          Wyślij wiadomość testową
        </Button>
        <Button variant="outline" onClick={() => setDisconnecting(true)}>
          Rozłącz
        </Button>
      </div>

      <AlertDialog open={disconnecting} onOpenChange={setDisconnecting}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Rozłączyć WhatsApp?</AlertDialogTitle>
            <AlertDialogDescription>
              Dostawy przestaną trafiać na grupę. Żeby wrócić, trzeba zeskanować kod QR i wybrać grupę jeszcze raz.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Anuluj</AlertDialogCancel>
            <AlertDialogAction
              onClick={() => {
                setDisconnecting(false)
                connection.mutate('disconnect', {
                  onSuccess: () => toast.success('Rozłączono WhatsApp'),
                  onError: showError,
                })
              }}
            >
              Rozłącz
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  )
}

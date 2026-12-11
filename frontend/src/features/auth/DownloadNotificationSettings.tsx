import { toast } from 'sonner'

import { SwitchField } from '@/components/form'
import { Card, CardContent } from '@/components/ui/card'
import { useCurrentUser, useSetDownloadNotifications } from '@/features/auth/api'

/**
 * Powiadomienia o nowych wersjach programów z „Do pobrania” (RetiloDo, ARetilo): pasek u góry aplikacji i licznik
 * w menu. Domyślnie wyłączone, bo dotyczą tylko osób, które instalują programy na komputerach sklepu.
 */
export function DownloadNotificationSettings() {
  const me = useCurrentUser()
  const save = useSetDownloadNotifications()
  const enabled = me.downloadNotifications === true

  const change = (next: boolean) =>
    save.mutate(next, {
      onSuccess: () =>
        toast.success(next ? 'Powiadomienia o nowych wersjach włączone' : 'Powiadomienia o nowych wersjach wyłączone'),
      onError: () => toast.error('Nie udało się zapisać'),
    })

  return (
    <Card className="self-start">
      <CardContent>
        <h2 className="text-base font-semibold">Nowe wersje programów</h2>
        <p className="mt-1 mb-5 text-sm text-muted-foreground">RetiloDo, ARetilo i inne programy z „Do pobrania”.</p>
        <SwitchField
          label="Powiadamiaj o nowych wersjach"
          description={
            enabled
              ? 'U góry aplikacji pojawi się pasek „Nowa wersja”, dopóki jej nie pobierzesz albo nie potwierdzisz, że ją masz.'
              : 'Nowe wersje sprawdzisz sam w Ustawieniach → Do pobrania.'
          }
          checked={enabled}
          onCheckedChange={change}
          disabled={save.isPending}
        />
      </CardContent>
    </Card>
  )
}

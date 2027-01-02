import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { formatDateTime } from '@/features/ksef/format'
import { useLayoutHistory, useUndoLayout } from '@/features/page-layout/api'
import type { LayoutVersion } from '@/features/page-layout/types'
import { ApiError } from '@/lib/api'

/** Kto, kiedy i w których sklepach zmienił wygląd. „Przywróć” wczytuje wersję do szkicu, a zapisuje ją „Zapisz”. */
export function HistoryDialog({
  open,
  onOpenChange,
  onRestore,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  onRestore: (version: LayoutVersion) => void
}) {
  const history = useLayoutHistory(open)
  const undo = useUndoLayout()

  const undoVersion = (version: LayoutVersion) =>
    undo.mutate(version.id, {
      onSuccess: () => toast.success('Cofnięto zapis. Wrócił poprzedni wygląd.'),
      onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się cofnąć zapisu'),
    })

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-4 p-6 sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle className="text-lg">Historia zmian wyglądu</DialogTitle>
          <DialogDescription>
            „Przywróć” wczytuje wersję do edycji i wybierasz, gdzie ją zapisać. „Cofnij” od razu wraca do wyglądu sprzed
            zapisu.
          </DialogDescription>
        </DialogHeader>
        {history.isPending ? (
          <LoadingPanel />
        ) : history.isError ? (
          <p className="text-sm text-destructive">Nie udało się pobrać historii. Zamknij okno i spróbuj jeszcze raz.</p>
        ) : history.data.length === 0 ? (
          <p className="text-sm text-muted-foreground">Nikt jeszcze nie zmieniał wyglądu: wszędzie jest domyślny.</p>
        ) : (
          <ul className="divide-y">
            {history.data.map((version) => (
              <li key={version.id} className="flex flex-wrap items-center gap-x-4 gap-y-2 py-3">
                <div className="min-w-0 flex-1 basis-60">
                  <p className="font-medium tabular-nums">
                    {formatDateTime(version.savedAt)}
                    {version.savedBy && <span className="font-normal"> · {version.savedBy}</span>}
                  </p>
                  <p className="text-sm text-muted-foreground">
                    {version.allStores ? 'Wszystkie sklepy: ' : 'Sklep '}
                    {version.stores.join(', ')}
                  </p>
                </div>
                {version.undone ? (
                  <Badge variant="outline">Cofnięta</Badge>
                ) : (
                  version.activeStores.length > 0 && <Badge variant="secondary">Obowiązuje</Badge>
                )}
                <div className="flex gap-2">
                  {version.activeStores.length > 0 && (
                    <Button variant="ghost" size="sm" disabled={undo.isPending} onClick={() => undoVersion(version)}>
                      Cofnij
                    </Button>
                  )}
                  <Button variant="outline" size="sm" onClick={() => onRestore(version)}>
                    Przywróć
                  </Button>
                </div>
              </li>
            ))}
          </ul>
        )}
      </DialogContent>
    </Dialog>
  )
}

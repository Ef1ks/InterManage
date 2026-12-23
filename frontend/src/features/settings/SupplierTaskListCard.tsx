import { useState } from 'react'
import { ListChecksIcon, Trash2Icon } from 'lucide-react'
import { toast } from 'sonner'

import { FileDropZone } from '@/components/FileDropZone'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import {
  useSupplierTaskAnswerActions,
  useSupplierTaskAnswers,
  useSupplierTaskList,
  useSupplierTaskListActions,
} from '@/features/sales/supplier-tasks-api'
import { ApiError } from '@/lib/api'
import type { SupplierTaskList } from '@/lib/types'

const dateFormat = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'long', timeStyle: 'short' })
const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/** Lista zadań dostawców do „Plików dla dostawców”: nowa zastępuje poprzednią we wszystkich sklepach. */
export function SupplierTaskListCard({ names }: { names: Map<string, string> }) {
  const list = useSupplierTaskList()
  const answers = useSupplierTaskAnswers()
  const { upload, remove, restore } = useSupplierTaskListActions()
  const [showAnswers, setShowAnswers] = useState(false)
  const onError = (error: unknown) => toast.error(errorMessage(error, 'Nie udało się zapisać zmiany'))

  const load = (file: File) =>
    upload.mutate(file, {
      onSuccess: (saved) =>
        toast.success(`Wgrano listę: ${saved.rows.length} pozycji`, {
          description: saved.skipped.length > 0 ? `Pominięto: ${saved.skipped.join('; ')}` : undefined,
          duration: saved.skipped.length > 0 ? 30_000 : 6_000,
        }),
      onError: (error) => toast.error(errorMessage(error, 'Nie udało się wgrać listy'), { duration: 10_000 }),
    })

  const removeList = (current: SupplierTaskList) =>
    remove.mutate(current.id, {
      onSuccess: () =>
        toast.success('Usunięto listę zadań. Obowiązuje poprzednia, jeśli była.', {
          action: { label: 'Przywróć', onClick: () => restore.mutate(current.id, { onError }) },
        }),
      onError,
    })

  return (
    <Card className="mt-4 gap-3 p-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="max-w-3xl">
          <h2 className="font-semibold">Lista zadań dostawców</h2>
          <p className="text-sm text-muted-foreground">
            Z tej listy (rejon, nazwa zadania, numer dostawcy, dostawca, NIP) wszystkie sklepy przygotowują „Pliki dla
            dostawców” w raporcie Obroty z dostawcami. Nowa lista zastępuje poprzednią.
          </p>
        </div>
        {(answers.data?.length ?? 0) > 0 && (
          <Button variant="outline" onClick={() => setShowAnswers(true)}>
            <ListChecksIcon />
            Zapamiętane odpowiedzi ({answers.data?.length})
          </Button>
        )}
      </div>

      {list.isError ? (
        <p className="text-sm text-destructive">Nie udało się wczytać listy zadań.</p>
      ) : list.data === undefined ? (
        <LoadingPanel className="h-16 rounded-lg" />
      ) : (
        list.data && (
          <div className="rounded-lg border">
            <div className="flex items-center gap-3 px-3 py-2.5 text-sm">
              <div className="min-w-0 flex-1">
                <p className="truncate font-medium">{list.data.fileName}</p>
                <p className="text-xs text-muted-foreground">
                  Wgrano {dateFormat.format(new Date(list.data.createdAt))} · dostawcy:{' '}
                  {new Set(list.data.rows.map((row) => row.supplierNumber)).size} · pozycje: {list.data.rows.length}
                </p>
              </div>
              <Button
                variant="ghost"
                size="icon"
                aria-label="Usuń listę zadań"
                disabled={remove.isPending}
                onClick={() => removeList(list.data!)}
              >
                <Trash2Icon />
              </Button>
            </div>
            <details className="border-t px-3 py-2 text-sm">
              <summary className="cursor-pointer font-medium">Pokaż dostawców</summary>
              <ul className="mt-2 max-h-80 divide-y overflow-y-auto">
                {list.data.rows.map((row) => (
                  <li
                    key={`${row.regionCode}|${row.taskName}|${row.supplierNumber}|${row.nip}`}
                    className="grid gap-x-3 py-1.5 sm:grid-cols-[16rem_6rem_1fr_7rem]"
                  >
                    <span>
                      <span className="tabular-nums">{row.regionCode}</span> {row.taskName}
                    </span>
                    <span className="tabular-nums">{row.supplierNumber}</span>
                    <span className="min-w-0 truncate">{row.supplierName}</span>
                    <span className="text-muted-foreground tabular-nums">{row.nip}</span>
                  </li>
                ))}
              </ul>
            </details>
          </div>
        )
      )}

      <FileDropZone
        className="min-h-24 py-4"
        accept={['.xlsx']}
        pendingFile={upload.isPending ? upload.variables : undefined}
        onFile={load}
        onReject={(fileName) => toast.error(`${fileName} to nie plik .xlsx`)}
        title={list.data ? 'Przeciągnij nową listę zadań' : 'Przeciągnij listę zadań dostawców'}
        hint="albo kliknij, żeby wybrać plik Excela (.xlsx)"
      />

      <AnswersDialog open={showAnswers} onOpenChange={setShowAnswers} names={names} />
    </Card>
  )
}

function AnswersDialog({
  open,
  onOpenChange,
  names,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  names: Map<string, string>
}) {
  const answers = useSupplierTaskAnswers()
  const { remove, restore } = useSupplierTaskAnswerActions()
  const onError = (error: unknown) => toast.error(errorMessage(error, 'Nie udało się zapisać zmiany'))
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-4 p-6 sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Zapamiętane odpowiedzi</DialogTitle>
          <DialogDescription>
            Do którego zadania doliczamy nomenklaturę dostawcy spoza listy. Dotyczy wszystkich sklepów. Po usunięciu
            odpowiedzi program zapyta o nią przy następnych plikach.
          </DialogDescription>
        </DialogHeader>
        <ul className="max-h-[60vh] divide-y overflow-y-auto rounded-lg border">
          {(answers.data ?? []).map((answer) => {
            const label = `${answer.supplierName}, ${answer.code || 'bez nomenklatury'}`
            return (
              <li key={answer.id} className="flex items-center gap-3 px-3 py-2 text-sm">
                <div className="min-w-0 flex-1">
                  <p className="truncate font-medium">{answer.supplierName}</p>
                  <p className="text-xs text-muted-foreground">
                    {answer.code ? `${answer.code} ${names.get(answer.code) ?? ''}` : 'bez nomenklatury'}
                  </p>
                </div>
                <span className="text-right">
                  {answer.taskName ? `${answer.supplierNumber} ${answer.taskName}` : 'nie liczyć'}
                </span>
                <Button
                  variant="ghost"
                  size="icon-sm"
                  aria-label={`Usuń odpowiedź ${label}`}
                  disabled={remove.isPending}
                  onClick={() =>
                    remove.mutate(answer.id, {
                      onSuccess: () =>
                        toast.success(`Usunięto odpowiedź: ${label}`, {
                          action: { label: 'Przywróć', onClick: () => restore.mutate(answer.id, { onError }) },
                        }),
                      onError,
                    })
                  }
                >
                  <Trash2Icon />
                </Button>
              </li>
            )
          })}
        </ul>
      </DialogContent>
    </Dialog>
  )
}

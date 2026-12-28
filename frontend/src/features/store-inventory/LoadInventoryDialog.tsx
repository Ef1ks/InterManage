import { useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { FileDownIcon, TriangleAlertIcon } from 'lucide-react'
import { Link, useNavigate } from 'react-router'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useAgentComputers } from '@/features/agent-macros/api'
import { RemoteMacroButton } from '@/features/agent-macros/RemoteMacro'
import { useCan } from '@/features/auth/api'
import { collectorFilesKey, markLoaded, writeCollectorFile } from '@/features/collectors/files-api'
import { collectorPaths } from '@/features/collectors/paths'
import { ApiError } from '@/lib/api'
import { useProtoFolder } from '@/lib/proto-files'
import type { CollectorFile } from '@/lib/types'

import { inventoryKey, useCurrentInventory, useLoadInventoryFile } from './api'
import { inventoryPath } from './paths'

/** Wydruk z Mercalys: liczba kopii, `0` = bez wydruku; zapamiętany w przeglądarce. */
type Copies = '0' | '1' | '2' | '3'
const COPIES_KEY = 'intermanage.inventoryCopies'
const COPIES_OPTIONS: { value: Copies; label: string }[] = [
  { value: '0', label: 'Bez wydruku' },
  { value: '1', label: '1 kopia' },
  { value: '2', label: '2 kopie' },
  { value: '3', label: '3 kopie' },
]

function readCopies(): Copies {
  const value = localStorage.getItem(COPIES_KEY)
  return COPIES_OPTIONS.some((option) => option.value === value) ? (value as Copies) : '1'
}

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/** Okno „Wgraj do Mercalys”: numer trwającej inwentury, wydruk i zlecenie makra na komputerze sklepu. */
export function LoadInventoryDialog({
  storeId,
  file,
  onClose,
}: {
  storeId: string
  file: CollectorFile | null
  onClose: () => void
}) {
  return (
    <Dialog open={file !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-lg">
        {file && <LoadInventoryPanel key={file.id} storeId={storeId} file={file} onClose={onClose} />}
      </DialogContent>
    </Dialog>
  )
}

/** Treść okna; stoi też jako drugi krok „Zrób teraz” w oknie nowej inwentaryzacji. */
export function LoadInventoryPanel({
  storeId,
  file,
  onClose,
}: {
  storeId: string
  file: CollectorFile
  onClose: () => void
}) {
  const current = useCurrentInventory(storeId)
  const { data: computers = [] } = useAgentComputers(storeId, true)
  const canSeeInventory = useCan('INVENTORY', 'VIEW')
  const folder = useProtoFolder(storeId)
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const load = useLoadInventoryFile(storeId)
  const [copies, setCopies] = useState<Copies>(readCopies)
  const [writing, setWriting] = useState(false)
  const inventory = current.data?.inventory ?? null
  const waiting = file.status === 'WAITING'
  const unsure = file.load?.again === 'CONFIRM'
  const history = {
    label: 'Pokaż',
    onClick: () => navigate(canSeeInventory ? inventoryPath : collectorPaths.inventories),
  }

  const run = (agentId?: string) => {
    localStorage.setItem(COPIES_KEY, copies)
    load.mutate(
      { fileId: file.id, copies: Number(copies), confirmed: unsure, agentId },
      {
        onSuccess: (job) => {
          toast.success(job.status === 'QUEUED' ? 'Inwentaryzacja czeka w kolejce' : 'Inwentaryzacja się wczytuje', {
            description:
              job.waitReason && job.status === 'QUEUED'
                ? `Ruszy sama: ${job.waitReason}.`
                : `Komputer sklepu wczyta ją do inwentury ${inventory?.number ?? ''}. Możesz zamknąć stronę.`,
            action: history,
          })
          onClose()
        },
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się zlecić wczytania')),
      },
    )
  }

  /** Sam plik do folderu sklepu: do Mercalys wczyta go osoba. */
  const saveOnly = async () => {
    const refresh = () => {
      void queryClient.invalidateQueries({ queryKey: collectorFilesKey(storeId) })
      void queryClient.invalidateQueries({ queryKey: inventoryKey(storeId) })
    }
    setWriting(true)
    try {
      const { fileName, downloaded } = await writeCollectorFile(storeId, folder.key, file.id)
      if (downloaded) {
        toast.success('Pobrano plik', {
          description: 'Folder protokołów nie jest wybrany w tej przeglądarce. Gdy skopiujesz plik, oznacz go.',
          duration: 15_000,
          action: {
            label: 'Oznacz jako wgrany',
            onClick: () =>
              void markLoaded(storeId, file.id, fileName)
                .then(refresh)
                .catch((error: unknown) => toast.error(errorMessage(error, 'Nie udało się oznaczyć'))),
          },
        })
      } else {
        toast.success('Plik zapisany w folderze sklepu', {
          description: 'Wczytaj go w Mercalys: Inwentura, Pobranie danych z kolektora.',
        })
      }
      refresh()
      onClose()
    } catch (error) {
      toast.error(errorMessage(error, 'Nie udało się zapisać pliku'))
    } finally {
      setWriting(false)
    }
  }

  return (
    <>
      <DialogHeader>
        <DialogTitle>
          {inventory ? `Wgrać do inwentury ${inventory.number}?` : 'Wgraj inwentaryzację do Mercalys'}
        </DialogTitle>
        <DialogDescription>
          {inventory?.name && `„${inventory.name}”. `}
          Artykułów: {file.lineCount}. Każda inwentaryzacja wchodzi do Mercalys tylko raz, a złe ilości poprawia się
          potem w Mercalys.
        </DialogDescription>
      </DialogHeader>
      {current.isPending ? (
        <LoadingPanel className="h-20 rounded-xl" />
      ) : inventory ? (
        <>
          {unsure && (
            <p
              role="alert"
              className="flex gap-2 rounded-lg bg-amber-200 p-3 text-sm text-amber-950 dark:bg-amber-950/70 dark:text-amber-100"
            >
              <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
              <span>
                {file.load?.status
                  ? 'Makro stanęło w trakcie wczytywania, więc ilości mogły już wejść.'
                  : 'Plik był zapisany w folderze sklepu, więc ktoś mógł go już wczytać ręcznie.'}{' '}
                Sprawdź w Mercalys, czy artykuły są w inwenturze. Wczytane drugi raz policzą towar podwójnie.
              </span>
            </p>
          )}
          <div className="grid gap-2">
            <p className="text-sm font-medium">Wydruk</p>
            <SegmentedField label="Wydruk" options={COPIES_OPTIONS} value={copies} onChange={setCopies} />
          </div>
        </>
      ) : (
        <div className="grid gap-2 rounded-lg bg-amber-200 p-3 text-sm text-amber-950 dark:bg-amber-950/70 dark:text-amber-100">
          <p>
            {current.isError
              ? 'Nie udało się sprawdzić, jaka inwentura trwa. Zamknij okno i spróbuj jeszcze raz.'
              : 'Nie ma trwającej inwentury, więc nie wiadomo, pod jaki numer wczytać plik. Do wpisania numeru plik czeka i nic nie ginie.'}
          </p>
          {canSeeInventory && !current.isError && (
            <Link to={inventoryPath} onClick={onClose} className="w-fit font-medium underline underline-offset-4">
              Wpisz numer inwentury
            </Link>
          )}
        </div>
      )}
      <div className="flex flex-wrap items-center justify-end gap-2">
        {waiting && (
          <Button
            variant="ghost"
            className="sm:mr-auto"
            loading={writing}
            disabled={load.isPending}
            onClick={() => void saveOnly()}
          >
            <FileDownIcon />
            Tylko plik
          </Button>
        )}
        <Button variant="outline" onClick={onClose}>
          Nie teraz
        </Button>
        <RemoteMacroButton
          computers={computers}
          label={unsure ? 'W Mercalys ich nie ma' : 'Wgraj do Mercalys'}
          busy={load.isPending}
          disabled={!inventory || writing}
          onRun={run}
        />
      </div>
    </>
  )
}

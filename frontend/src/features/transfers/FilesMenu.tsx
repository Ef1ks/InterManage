import { useState } from 'react'
import {
  DownloadIcon,
  FileCodeIcon,
  FileSpreadsheetIcon,
  FileTextIcon,
  PrinterIcon,
  ScanBarcodeIcon,
} from 'lucide-react'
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
import { transferFilePath } from '@/features/assistant/transfer-notes-api'
import { formatDocumentDate } from '@/features/documents/format'
import { ApiError, downloadFile, printFile } from '@/lib/api'

import type { TransferMovement } from './api'

type Action = 'print' | 'pdf' | 'proto' | 'xlsx' | 'xml'

const ACTIONS: { action: Action; label: string; icon: typeof PrinterIcon }[] = [
  { action: 'print', label: 'Drukuj', icon: PrinterIcon },
  { action: 'pdf', label: 'PDF', icon: FileTextIcon },
  { action: 'proto', label: 'Protokół', icon: ScanBarcodeIcon },
  { action: 'xlsx', label: 'Excel', icon: FileSpreadsheetIcon },
  { action: 'xml', label: 'XML dla sklepu', icon: FileCodeIcon },
]

/** Dokumenty tego sklepu: jego wydanie albo jego przyjęcia (po ponownym liczeniu jest ich więcej). */
function ownNotes(movement: TransferMovement, storeId: string) {
  if (movement.fromStoreId === storeId) {
    return movement.noteId
      ? [{ id: movement.noteId, label: 'Wydanie', receipt: false, manual: movement.issue?.manual }]
      : []
  }
  const running = movement.status === 'UNDERWAY' && movement.openReceiptId ? [movement.openReceiptId] : []
  return [
    ...movement.receipts.flatMap(({ id, number, date, manual }) =>
      id ? [{ id, label: `Przyjęcie ${number ?? formatDocumentDate(date)}`, receipt: true, manual }] : [],
    ),
    ...running.map((id) => ({ id, label: 'Przyjęcie w toku', receipt: true, manual: false })),
  ]
}

/** Zestaw plików MM, jak u asystenta: wydruk, PDF, protokół do ręcznego wczytania, Excel i XML. */
export function FilesMenu({ storeId, movement }: { storeId: string; movement: TransferMovement }) {
  const [pending, setPending] = useState(false)
  const notes = ownNotes(movement, storeId)
  if (notes.length === 0) return null

  const run = async (id: string, action: Action) => {
    setPending(true)
    try {
      if (action === 'print') await printFile(transferFilePath(storeId, id, 'pdf'))
      else await downloadFile(transferFilePath(storeId, id, action))
    } catch (error) {
      toast.error(action === 'print' ? 'Nie udało się wydrukować MM' : 'Nie udało się pobrać pliku', {
        description: error instanceof ApiError ? error.message : 'Spróbuj jeszcze raz.',
      })
    } finally {
      setPending(false)
    }
  }

  return (
    <DropdownMenu>
      <DropdownMenuTrigger
        render={<Button variant="outline" loading={pending} aria-label={`Pliki: ${movement.number}`} />}
      >
        <DownloadIcon data-icon="inline-start" />
        Pliki
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="w-56">
        {notes.map(({ id, label, receipt, manual }) => (
          <DropdownMenuGroup key={id}>
            {notes.length > 1 && <DropdownMenuLabel>{label}</DropdownMenuLabel>}
            {ACTIONS.filter(
              // Wprowadzona ręcznie: protokół kusiłby, żeby wczytać ją drugi raz.
              ({ action }) => (!receipt || action !== 'xml') && (!manual || action !== 'proto'),
            ).map(({ action, label: name, icon: Icon }) => (
              <DropdownMenuItem key={action} onClick={() => void run(id, action)}>
                <Icon />
                {name}
              </DropdownMenuItem>
            ))}
          </DropdownMenuGroup>
        ))}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

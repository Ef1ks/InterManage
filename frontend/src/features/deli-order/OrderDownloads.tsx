import { useState } from 'react'
import { BarcodeIcon, DownloadIcon, FileSpreadsheetIcon, FileTextIcon, FolderInputIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { orderExportPath } from '@/features/deli-order/api'
import { ApiError, downloadFile } from '@/lib/api'
import { useProtoFolder } from '@/lib/proto-files'
import { folderSavingSupported, saveApiFileToFolder, useSavedFolder } from '@/lib/saved-folders'
import type { DeliOrder } from '@/lib/types'

import { useSameCompany } from './use-same-company'

type Format = 'pdf' | 'xlsx' | 'lst' | 'proto' | 'folder'

const FORMATS: { format: Exclude<Format, 'folder'>; label: string; hint: string; icon: typeof FileTextIcon }[] = [
  { format: 'pdf', label: 'PDF do wydruku', hint: 'Kody kreskowe i miejsce na ilości', icon: FileTextIcon },
  { format: 'xlsx', label: 'Excel', hint: 'EAN, nazwa, marka, ilość', icon: FileSpreadsheetIcon },
  { format: 'lst', label: 'Lista EAN-ów', hint: 'Jeden kod w linii', icon: BarcodeIcon },
  { format: 'proto', label: 'Plik z ilościami', hint: 'Inny NIP: potrzebna faktura', icon: BarcodeIcon },
]

/**
 * Pobieranie pliku zamówienia. W wierszu listy sama ikona, w szczegółach przycisk z napisem.
 * Pliki pomijają pozycje z ilością 0.
 */
export function OrderDownloads({
  storeId,
  order,
  compact,
}: {
  storeId: string
  order: Pick<DeliOrder, 'id' | 'store' | 'formStore'>
  compact?: boolean
}) {
  const orderId = order.id
  // W tej samej firmie towar jedzie na MM z „MM między sklepami”, więc samego pliku nie ma.
  const sameCompany = useSameCompany(storeId, order.store.id === storeId ? order.formStore.id : order.store.id)
  const protoFolder = useProtoFolder(storeId)
  const [pending, setPending] = useState<Format | null>(null)
  const folder = useSavedFolder(protoFolder.key)

  const download = async (format: Exclude<Format, 'folder'>) => {
    setPending(format)
    try {
      await downloadFile(
        orderExportPath(storeId, orderId, format),
        format === 'proto' ? 'zamowienie.Traite0' : `zamowienie.${format}`,
      )
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się pobrać pliku')
    } finally {
      setPending(null)
    }
  }

  // Bez wybranego folderu najpierw okno wyboru (zapamiętane na kolejne razy), potem zapis.
  const saveToFolder = async () => {
    setPending('folder')
    try {
      if (!folder.name) {
        if (protoFolder.suggestedPath) navigator.clipboard?.writeText(protoFolder.suggestedPath).catch(() => {})
        if (!(await folder.pick())) return
      }
      await saveApiFileToFolder(protoFolder.key, orderExportPath(storeId, orderId, 'proto'), 'zamowienie.Traite0')
      toast.success('Zapisano plik z ilościami')
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać pliku')
    } finally {
      setPending(null)
    }
  }

  return (
    <DropdownMenu>
      <DropdownMenuTrigger
        render={
          compact ? (
            <Button
              variant="ghost"
              size="icon-sm"
              aria-label="Pobierz zamówienie"
              title="Pobierz"
              loading={pending !== null}
            />
          ) : (
            <Button variant="outline" size="xl" loading={pending !== null} />
          )
        }
      >
        <DownloadIcon />
        {!compact && 'Pobierz'}
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="w-60">
        {FORMATS.filter(({ format }) => format !== 'proto' || !sameCompany).map(
          ({ format, label, hint, icon: Icon }) => (
            <DropdownMenuItem key={format} onClick={() => download(format)} className="items-start gap-2.5 py-2">
              <Icon className="mt-0.5" />
              <span className="grid">
                <span>{label}</span>
                <span className="text-xs text-muted-foreground">{hint}</span>
              </span>
            </DropdownMenuItem>
          ),
        )}
        {folderSavingSupported && !sameCompany && (
          <>
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={saveToFolder} className="items-start gap-2.5 py-2">
              <FolderInputIcon className="mt-0.5" />
              <span className="grid">
                <span>
                  {folder.name ? `Zapisz plik z ilościami w ${folder.name}` : 'Zapisz plik z ilościami w folderze…'}
                </span>
                <span className="text-xs text-muted-foreground">
                  {folder.name ? 'Folder zapamiętany w przeglądarce' : 'Wybierz folder raz (ścieżka jest w schowku)'}
                </span>
              </span>
            </DropdownMenuItem>
          </>
        )}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

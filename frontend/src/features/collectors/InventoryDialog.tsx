import { useState } from 'react'
import { useNavigate } from 'react-router'
import { CalendarClockIcon, UploadIcon } from 'lucide-react'
import { toast } from 'sonner'

import { TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { LoadInventoryPanel } from '@/features/store-inventory/LoadInventoryDialog'
import { ApiError } from '@/lib/api'
import type { CollectorFile } from '@/lib/types'

import { useCreateCollectorFile, type InventoryItem } from './files-api'
import { collectorPaths } from './paths'

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/**
 * Inwentaryzacja z listy kolektora albo z tabeli: „Zrób teraz” pyta o wydruk i wczytuje ją makrem do trwającej
 * inwentury, „Na przyszłość” zostawia ją w historii jako czekającą i wczytuje się stamtąd w wybranym dniu.
 */
export function InventoryDialog({
  storeId,
  listIds,
  items,
  open,
  onOpenChange,
}: {
  storeId: string
  /** Listy z kolektora albo (bez nich) pozycje z tabeli. */
  listIds?: string[]
  items?: InventoryItem[]
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  const create = useCreateCollectorFile(storeId)
  const navigate = useNavigate()
  const [note, setNote] = useState('')
  const [busy, setBusy] = useState<'now' | 'later' | null>(null)
  /** Zapisana w historii i czeka na wybór wydruku; zamknięcie okna niczego nie gubi. */
  const [created, setCreated] = useState<CollectorFile | null>(null)
  const openHistory = { label: 'Historia', onClick: () => navigate(collectorPaths.inventories) }

  const close = () => {
    onOpenChange(false)
    setCreated(null)
    setNote('')
  }

  const save = async (when: 'now' | 'later') => {
    setBusy(when)
    try {
      const { file, skipped } = await create.mutateAsync({ kind: 'INVENTORY', listIds, items, note })
      const description = skipped > 0 ? `Pominięto bez EAN-u albo z ilością na minusie: ${skipped}.` : undefined
      if (when === 'now') {
        if (description) toast.warning('Nie wszystko weszło do inwentaryzacji', { description })
        setCreated(file)
        return
      }
      toast.success('Inwentaryzacja czeka w historii', {
        description: ['Wgrasz ją w Kolektory, Inwentaryzacje.', description].filter(Boolean).join(' '),
        action: openHistory,
      })
      close()
    } catch (error) {
      toast.error(errorMessage(error, 'Nie udało się przygotować inwentaryzacji'))
    } finally {
      setBusy(null)
    }
  }

  return (
    <Dialog open={open} onOpenChange={(next) => (next ? onOpenChange(true) : close())}>
      <DialogContent className={created ? 'sm:max-w-lg' : 'sm:max-w-md'}>
        {created ? (
          <LoadInventoryPanel storeId={storeId} file={created} onClose={close} />
        ) : (
          <>
            <DialogHeader>
              <DialogTitle>
                {items ? `Inwentaryzacja z tabeli (${items.length})` : 'Inwentaryzacja z kolektora'}
              </DialogTitle>
              <DialogDescription>
                Policzone ilości {items ? 'z tabeli' : 'z listy'} trafią do Mercalys jako stan. Ten sam EAN z kilku
                wierszy wejdzie raz, z sumą.
              </DialogDescription>
            </DialogHeader>
            <TextField
              label="Notatka (np. dział albo dzień wgrania)"
              value={note}
              maxLength={200}
              autoComplete="off"
              onChange={(event) => setNote(event.target.value)}
            />
            <div className="grid gap-2 sm:grid-cols-2">
              <Button size="lg" loading={busy === 'now'} disabled={busy !== null} onClick={() => void save('now')}>
                <UploadIcon />
                Zrób teraz
              </Button>
              <Button
                size="lg"
                variant="outline"
                loading={busy === 'later'}
                disabled={busy !== null}
                onClick={() => void save('later')}
              >
                <CalendarClockIcon />
                Na przyszłość
              </Button>
            </div>
          </>
        )}
      </DialogContent>
    </Dialog>
  )
}

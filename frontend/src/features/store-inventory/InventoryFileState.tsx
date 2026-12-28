import { useState } from 'react'
import { UploadIcon } from 'lucide-react'

import { Spinner } from '@/components/Spinner'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import type { CollectorFile } from '@/lib/types'
import { cn } from '@/lib/utils'

import { LoadInventoryDialog } from './LoadInventoryDialog'

const AMBER = 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100'
const EMERALD = 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100'
const SKY = 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100'
const RED = 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100'

function stateOf({ status, load }: CollectorFile): { label: string; className: string; busy?: boolean } {
  if (status === 'WAITING') return { label: 'czeka na wgranie', className: AMBER }
  switch (load?.status) {
    case 'QUEUED':
      return { label: 'w kolejce', className: SKY }
    case 'OFFERED':
    case 'RUNNING':
      return { label: 'wczytuje się', className: SKY, busy: true }
    case 'FAILED':
    case 'NO_COMPUTER':
      return load.again === 'CONFIRM'
        ? { label: 'sprawdź w Mercalys', className: RED }
        : { label: 'nie wczytana', className: RED }
    case 'CANCELLED':
      return { label: 'anulowana', className: AMBER }
    case 'DONE':
      return { label: 'wczytana do Mercalys', className: EMERALD }
    default:
      return load?.again === 'CONFIRM'
        ? { label: 'zapisany sam plik', className: AMBER }
        : { label: 'wgrana', className: EMERALD }
  }
}

/** Stan wczytania inwentaryzacji do Mercalys, z powodem, gdy makro stanęło. */
export function InventoryFileState({ file, className }: { file: CollectorFile; className?: string }) {
  const { label, className: color, busy } = stateOf(file)
  const failed = file.load?.status === 'FAILED' || file.load?.status === 'NO_COMPUTER'
  return (
    <span className={cn('grid gap-1', className)}>
      <Badge className={cn('w-fit', color)}>
        {busy && <Spinner className="size-3" />}
        {label}
      </Badge>
      {failed && file.load?.message && (
        <span
          className="line-clamp-3 max-w-md text-xs whitespace-pre-line text-muted-foreground"
          title={file.load.message}
        >
          {file.load.message}
        </span>
      )}
    </span>
  )
}

/** „Wgraj do Mercalys” albo „Spróbuj ponownie”; wczytana albo wczytująca się inwentaryzacja nie ma przycisku. */
export function LoadInventoryButton({ storeId, file }: { storeId: string; file: CollectorFile }) {
  const [open, setOpen] = useState(false)
  const waiting = file.status === 'WAITING'
  // Okno zostaje do zamknięcia także wtedy, gdy stan pliku zmienił się w tle.
  if (!waiting && (!file.load || file.load.again === 'BLOCKED') && !open) return null
  return (
    <>
      <Button size="sm" variant={waiting ? 'default' : 'outline'} onClick={() => setOpen(true)}>
        <UploadIcon aria-hidden />
        {waiting || !file.load?.status ? 'Wgraj do Mercalys' : 'Spróbuj ponownie'}
      </Button>
      <LoadInventoryDialog storeId={storeId} file={open ? file : null} onClose={() => setOpen(false)} />
    </>
  )
}

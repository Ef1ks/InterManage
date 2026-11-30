import { DownloadIcon } from 'lucide-react'

import { LoadingPanel } from '@/components/LoadingPanel'
import { buttonVariants } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { ApiError } from '@/lib/api'
import type { StoreCollector } from '@/lib/types'

import { collectorLogUrl, useCollectorLogs } from './api'

const dateTime = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'short', timeStyle: 'short' })

const size = (bytes: number) => (bytes < 1024 ? `${bytes} B` : `${Math.round(bytes / 1024)} kB`)

/** Dzienniki, które kolektor wysłał z Menu → Wyślij dziennik, do sprawdzenia problemu bez kolektora w ręku. */
export function CollectorLogsDialog({
  storeId,
  collector,
  onClose,
}: {
  storeId: string
  collector: StoreCollector | null
  onClose: () => void
}) {
  const logs = useCollectorLogs(storeId, collector?.id ?? null)

  return (
    <Dialog open={collector !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-md">
        <DialogHeader>
          <DialogTitle>Dziennik: {collector?.name}</DialogTitle>
          <DialogDescription>
            Na kolektorze: Menu, Wyślij dziennik (na podstawce). Każda wysyłka zostaje tutaj.
          </DialogDescription>
        </DialogHeader>
        {logs.isPending ? (
          <LoadingPanel className="h-32 rounded-xl" />
        ) : logs.isError ? (
          <p className="text-sm text-red-700 dark:text-red-300">
            {logs.error instanceof ApiError ? logs.error.message : 'Nie udało się wczytać dzienników.'}
          </p>
        ) : logs.data.length === 0 ? (
          <p className="text-sm text-muted-foreground">Kolektor nie wysłał jeszcze dziennika.</p>
        ) : (
          <ul className="grid gap-2">
            {logs.data.map((log) => (
              <li key={log.id} className="flex items-center gap-3 rounded-xl border px-3 py-2 text-sm">
                <div className="grid min-w-0 flex-1">
                  <span className="font-medium">{dateTime.format(new Date(log.uploadedAt))}</span>
                  <span className="text-xs text-muted-foreground">
                    {size(log.sizeBytes)}
                    {log.programVersion && `, wersja ${log.programVersion}`}
                  </span>
                </div>
                {collector && (
                  <a
                    href={collectorLogUrl(storeId, collector.id, log.id)}
                    download
                    className={buttonVariants({ variant: 'outline', size: 'sm' })}
                  >
                    <DownloadIcon aria-hidden />
                    Pobierz
                  </a>
                )}
              </li>
            ))}
          </ul>
        )}
      </DialogContent>
    </Dialog>
  )
}

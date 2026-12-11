import { SparklesIcon } from 'lucide-react'
import { Link, useLocation } from 'react-router'

import { Button } from '@/components/ui/button'
import { useCurrentUser } from '@/features/auth/api'
import { changelogPath } from '@/features/changelog/paths'
import { useDownloads, useMarkDownloadSeen, type Download } from '@/features/downloads/api'
import { DownloadButton } from '@/features/downloads/DownloadButton'
import { versionName } from '@/features/downloads/format'
import { downloadsPath } from '@/features/downloads/paths'

/**
 * Pasek pod nagłówkiem aplikacji, na każdej stronie: nowa wersja programu z „Do pobrania”, której to konto jeszcze
 * nie pobrało. Znika po pobraniu albo „Mam już tę wersję” (zapisane na serwerze, więc też na innych komputerach).
 * Tylko dla kont z włączonymi powiadomieniami (Moje konto, domyślnie wyłączone).
 */
export function DownloadUpdatesBanner() {
  const { pathname } = useLocation()
  const me = useCurrentUser()
  const pending = usePendingDownloads(me.downloadNotifications === true)
  // Na stronie „Do pobrania” nowe wersje są wyróżnione na kartach.
  if (pending.length === 0 || pathname === downloadsPath) return null
  return (
    <div className="flex flex-col border-b border-sky-300 bg-sky-100 text-sky-950 dark:border-sky-800 dark:bg-sky-950/70 dark:text-sky-50">
      {pending.map((download) => (
        <BannerRow key={download.id} download={download} />
      ))}
    </div>
  )
}

/** Nowe wersje, których konto nie pobrało; puste, gdy powiadomienia są wyłączone. */
function usePendingDownloads(enabled: boolean) {
  const { data: downloads } = useDownloads()
  if (!enabled) return []
  return downloads?.filter((download) => download.newVersion && download.file) ?? []
}

function BannerRow({ download }: { download: Download }) {
  const seen = useMarkDownloadSeen()
  return (
    <div className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-2.5 not-last:border-b not-last:border-sky-200 md:px-6 dark:not-last:border-sky-900">
      <div className="flex min-w-0 flex-1 items-center gap-3">
        <SparklesIcon className="size-5 shrink-0 text-sky-700 dark:text-sky-300" aria-hidden />
        <p className="min-w-0 text-sm">
          <span className="font-semibold">Nowa wersja: {versionName(download)}.</span>{' '}
          <span className="text-sky-900 dark:text-sky-200">
            Pobierz ją i zainstaluj na komputerze, na którym pracujesz.
          </span>
        </p>
      </div>
      <div className="flex flex-wrap items-center gap-2">
        <Button
          variant="outline"
          className="bg-background/70"
          nativeButton={false}
          render={<Link to={changelogPath} />}
        >
          Co nowego
        </Button>
        <Button variant="ghost" onClick={() => seen.mutate(download.id)}>
          Mam już tę wersję
        </Button>
        <DownloadButton download={download} label="Pobierz" size="default" />
      </div>
    </div>
  )
}

/** Licznik w menu przy „Do pobrania”: nowe wersje, których to konto nie pobrało. */
export function NewDownloadsBadge() {
  const me = useCurrentUser()
  const count = usePendingDownloads(me.downloadNotifications === true).length
  if (count === 0) return null
  return (
    <span
      aria-label={`${count} nowe wersje do pobrania`}
      className="rounded-full bg-sky-600 px-1.5 text-[0.7rem] leading-[1.125rem] font-semibold text-white tabular-nums animate-in zoom-in-50 fade-in-0 duration-200 motion-reduce:animate-none"
    >
      {count}
    </span>
  )
}

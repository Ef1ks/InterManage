import type { Download } from '@/features/downloads/api'

export function formatSize(bytes: number) {
  return bytes < 1024 * 1024
    ? `${Math.max(1, Math.round(bytes / 1024))} kB`
    : `${(bytes / 1024 / 1024).toLocaleString('pl-PL', { maximumFractionDigits: 1 })} MB`
}

/** „AutoJob v37” albo sama nazwa, gdy wersja nie ma numeru. */
export function versionName(download: Download) {
  return [download.title, download.file?.version].filter(Boolean).join(' ')
}

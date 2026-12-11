import { DownloadIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import { downloadFileUrl, useMarkDownloadSeen, type Download } from '@/features/downloads/api'

/** Przycisk pobrania; kliknięcie od razu zdejmuje baner o tej wersji. */
export function DownloadButton({
  download,
  label,
  size = 'lg',
}: {
  download: Download
  label?: string
  size?: 'default' | 'lg'
}) {
  const seen = useMarkDownloadSeen()
  if (!download.file) return null
  return (
    <Button
      size={size}
      nativeButton={false}
      render={<a href={downloadFileUrl(download.id)} download={download.file.fileName} />}
      onClick={() => {
        if (download.newVersion) seen.mutate(download.id)
      }}
    >
      <DownloadIcon />
      {label ?? `Pobierz ${download.file.fileName}`}
    </Button>
  )
}

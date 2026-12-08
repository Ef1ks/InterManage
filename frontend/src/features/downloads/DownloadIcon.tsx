import { PackageIcon } from 'lucide-react'

import { cn } from '@/lib/utils'

/**
 * Ikona pozycji „Do pobrania”: obrazek wgrany przez właściciela (`src`) albo neutralny kafelek z paczką. Rozmiar
 * z klasy (np. `size-12`); obrazek wypełnia kafelek bez przycinania, jak ikona programu.
 */
export function DownloadIcon({ src, className }: { src: string | null; className?: string }) {
  return (
    <div
      className={cn(
        'flex size-12 shrink-0 items-center justify-center overflow-hidden rounded-xl',
        !src && 'bg-muted text-muted-foreground',
        className,
      )}
      aria-hidden
    >
      {src ? (
        <img src={src} alt="" className="size-full object-contain" draggable={false} />
      ) : (
        <PackageIcon className="size-1/2" />
      )}
    </div>
  )
}

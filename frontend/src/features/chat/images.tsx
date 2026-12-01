import { useMemo, useState } from 'react'
import { DownloadIcon, ImageOffIcon, XIcon } from 'lucide-react'

import { Dialog, DialogContent, DialogTitle } from '@/components/ui/dialog'
import type { ChatAttachment } from '@/lib/types'
import { cn } from '@/lib/utils'

import { imageDownloadUrl, imageViewUrl } from './api'
import { fileSize } from './format'
import { imageSizeOf, sentImageUrl, useObjectUrls } from './image-files'

const anyFile = () => true

/** Miniatura zdjęcia jeszcze niewysłanego (adres obiektu zwalniany po zdjęciu z listy). */
export function PendingImage({ file, onRemove }: { file: File; onRemove: () => void }) {
  const [url] = useObjectUrls(
    useMemo(() => [file], [file]),
    anyFile,
  )
  return (
    <li
      className="relative size-16 overflow-hidden rounded-lg bg-muted"
      title={`${file.name} · ${fileSize(file.size)}`}
    >
      {url && <img src={url} alt={file.name} className="size-full object-cover" />}
      <button
        type="button"
        aria-label={`Usuń ${file.name}`}
        className="absolute top-0.5 right-0.5 rounded-full bg-background/85 p-0.5 shadow-sm hover:bg-background"
        onClick={onRemove}
      >
        <XIcon className="size-3.5" />
      </button>
    </li>
  )
}

function expired(image: ChatAttachment): boolean {
  return !!image.expiresAt && new Date(image.expiresAt).getTime() <= Date.now()
}

/** Kształt ramki zdjęcia w dymku: jedno w proporcjach zdjęcia (w granicach), kilka w kwadratach. */
function frameStyle(ratio: number, single: boolean) {
  return { aspectRatio: single ? String(Math.min(Math.max(ratio, 0.5), 2.5)) : '1' }
}

const frameClass = (single: boolean) =>
  cn(
    'relative block max-w-full overflow-hidden rounded-lg bg-muted',
    single ? 'w-[min(18rem,60vw)]' : 'w-[min(8.5rem,30vw)]',
  )

/**
 * Zdjęcia wiadomości w kolejce wysyłki, z plików w przeglądarce, w tym samym układzie co po wysłaniu
 * ({@link MessageImages}), żeby dymek nie zmieniał wielkości, gdy wiadomość dojdzie do serwera.
 */
export function LocalImages({ files }: { files: File[] }) {
  const urls = useObjectUrls(files, anyFile)
  const single = files.length === 1
  return (
    <span className={cn('grid gap-1', single ? 'grid-cols-[minmax(0,1fr)]' : 'grid-cols-[repeat(2,minmax(0,1fr))]')}>
      {files.map((file, index) => (
        <LocalImage key={index} file={file} url={urls[index] ?? ''} single={single} />
      ))}
    </span>
  )
}

function LocalImage({ file, url, single }: { file: File; url: string; single: boolean }) {
  const known = imageSizeOf(file)
  const [natural, setNatural] = useState<number | null>(null)
  const ratio = known ? known.width / known.height : (natural ?? 4 / 3)
  return (
    <span style={frameStyle(ratio, single)} className={frameClass(single)} title={file.name}>
      {url && (
        <img
          src={url}
          alt={file.name}
          onLoad={(event) => {
            const image = event.currentTarget
            if (image.naturalWidth && image.naturalHeight) setNatural(image.naturalWidth / image.naturalHeight)
          }}
          className="size-full object-cover"
        />
      )}
    </span>
  )
}

/** Zdjęcia w dymku wiadomości: jedno szerzej, kilka w siatce; klik powiększa. */
export function MessageImages({ images, mine }: { images: ChatAttachment[]; mine: boolean }) {
  const [open, setOpen] = useState<ChatAttachment | null>(null)
  const single = images.length === 1
  return (
    <>
      <span className={cn('grid gap-1', single ? 'grid-cols-[minmax(0,1fr)]' : 'grid-cols-[repeat(2,minmax(0,1fr))]')}>
        {images.map((image) =>
          expired(image) ? (
            <span
              key={image.id}
              className={cn(
                'flex items-center gap-1.5 rounded-lg px-2 py-3 text-xs not-italic',
                mine ? 'bg-primary-foreground/15' : 'bg-background/70',
              )}
            >
              <ImageOffIcon className="size-4 shrink-0" />
              Zdjęcie wygasło
            </span>
          ) : (
            <ChatImage key={image.id} image={image} single={single} onOpen={() => setOpen(image)} />
          ),
        )}
      </span>
      <ImageLightbox image={open} onClose={() => setOpen(null)} />
    </>
  )
}

function ChatImage({ image, single, onOpen }: { image: ChatAttachment; single: boolean; onOpen: () => void }) {
  // Własne, właśnie wysłane zdjęcie z pliku w przeglądarce: od razu widoczne, bez ponownego wczytania z serwera.
  const local = sentImageUrl(image.id)
  const [loaded, setLoaded] = useState(local !== null)
  const [failed, setFailed] = useState(false)
  const ratio = image.width && image.height ? image.width / image.height : 4 / 3
  if (failed) {
    return (
      <span className="flex items-center gap-1.5 rounded-lg bg-background/70 px-2 py-3 text-xs text-foreground not-italic">
        <ImageOffIcon className="size-4 shrink-0" />
        Nie udało się wczytać zdjęcia
      </span>
    )
  }
  return (
    <button
      type="button"
      onClick={onOpen}
      title={image.fileName}
      // Miejsce na zdjęcie od razu (wymiary z serwera), żeby rozmowa nie skakała przy wczytywaniu.
      style={frameStyle(ratio, single)}
      className={cn(frameClass(single), !loaded && 'loading-shimmer')}
    >
      <img
        src={local ?? imageViewUrl(image.id)}
        alt={image.fileName}
        loading="lazy"
        decoding="async"
        onLoad={() => setLoaded(true)}
        onError={() => setFailed(true)}
        className={cn('size-full object-cover transition-opacity duration-200', loaded ? 'opacity-100' : 'opacity-0')}
      />
    </button>
  )
}

export function ImageLightbox({ image, onClose }: { image: ChatAttachment | null; onClose: () => void }) {
  return (
    <Dialog open={image !== null} onOpenChange={(next) => !next && onClose()}>
      <DialogContent className="gap-3 p-3 sm:max-w-5xl">
        {image && (
          <>
            <DialogTitle className="truncate pr-8 text-sm font-medium">{image.fileName}</DialogTitle>
            <img
              src={imageViewUrl(image.id)}
              alt={image.fileName}
              className="mx-auto max-h-[75svh] w-auto max-w-full rounded-lg object-contain"
            />
            <div className="flex items-center justify-between gap-2 text-xs text-muted-foreground">
              <span>
                {fileSize(image.sizeBytes)}
                {image.expiresAt && ` · do obejrzenia do ${new Date(image.expiresAt).toLocaleDateString('pl-PL')}`}
              </span>
              <a
                href={imageDownloadUrl(image.id)}
                className="inline-flex items-center gap-1.5 rounded-md px-2 py-1 font-medium text-foreground hover:bg-muted"
              >
                <DownloadIcon className="size-4" />
                Pobierz
              </a>
            </div>
          </>
        )}
      </DialogContent>
    </Dialog>
  )
}

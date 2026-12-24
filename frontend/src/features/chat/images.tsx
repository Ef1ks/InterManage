import { useEffect, useMemo, useState, type CSSProperties } from 'react'
import { ChevronLeftIcon, ChevronRightIcon, DownloadIcon, ImageOffIcon, PlayIcon, XIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogTitle } from '@/components/ui/dialog'
import type { ChatAttachment } from '@/lib/types'
import { cn } from '@/lib/utils'

import { imageDownloadUrl, imageViewUrl } from './api'
import { dayLabel, fileSize, messageTime } from './format'
import { imageSizeOf, isChatImage, sentImageUrl, useObjectUrls } from './image-files'

const anyFile = () => true

/** Miniatura zdjęcia albo filmu jeszcze niewysłanego (adres obiektu zwalniany po zdjęciu z listy). */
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
      {url &&
        (isChatImage(file) ? (
          <img src={url} alt={file.name} className="size-full object-cover" />
        ) : (
          <>
            <video src={url} muted preload="metadata" className="size-full object-cover" />
            <PlayBadge className="size-6 [&_svg]:size-3" />
          </>
        ))}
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

export function expired(image: ChatAttachment): boolean {
  return !!image.expiresAt && new Date(image.expiresAt).getTime() <= Date.now()
}

type Size = { width: number; height: number }

/** Granice zdjęcia w dymku: jedno większe, przy kilku każde mniejsze. */
const LIMITS = {
  single: { width: 'min(20rem, 60vw)', height: '20rem' },
  many: { width: 'min(12rem, 40vw)', height: '12rem' },
}

/**
 * Ramka zdjęcia w dymku: zdjęcie i GIF w swoim rozmiarze i proporcjach (bez przycinania), a większe od granic
 * zmniejszone tak, żeby się w nich zmieściły. Bez znanych wymiarów: 4:3 na całą szerokość granicy.
 */
function frameStyle(size: Size | null, single: boolean): CSSProperties {
  const limit = single ? LIMITS.single : LIMITS.many
  if (!size || size.width <= 0 || size.height <= 0) return { aspectRatio: '4 / 3', width: limit.width }
  const ratio = size.width / size.height
  return {
    aspectRatio: `${size.width} / ${size.height}`,
    width: `min(${size.width}px, ${limit.width}, calc(${limit.height} * ${ratio}))`,
  }
}

const FRAME_CLASS = 'relative block max-w-full shrink-0 overflow-hidden rounded-md bg-black/8 dark:bg-white/8'
const LIST_CLASS = 'flex flex-wrap items-start gap-0.75'
/** Od tylu zdjęć album: siatka 2 x 2, a na ostatnim „+ile jeszcze”. */
const ALBUM_FROM = 4
const ALBUM_CLASS = 'grid w-[min(20rem,60vw)] max-w-full grid-cols-2 gap-0.75'

function PlayBadge({ className }: { className?: string }) {
  return (
    <span className="pointer-events-none absolute inset-0 flex items-center justify-center">
      <span
        className={cn(
          'flex size-12 items-center justify-center rounded-full bg-black/55 text-white [&_svg]:size-5',
          className,
        )}
      >
        <PlayIcon className="translate-x-px fill-current" />
      </span>
    </span>
  )
}

/**
 * Zdjęcia i filmy wiadomości w kolejce wysyłki, z plików w przeglądarce, w tym samym układzie co po wysłaniu
 * ({@link MessageMedia}), żeby dymek nie zmieniał wielkości, gdy wiadomość dojdzie do serwera.
 */
export function LocalMedia({ files }: { files: File[] }) {
  const urls = useObjectUrls(files, anyFile)
  const album = files.length >= ALBUM_FROM
  return (
    <span className={album ? ALBUM_CLASS : LIST_CLASS}>
      {(album ? files.slice(0, ALBUM_FROM) : files).map((file, index) => (
        <LocalItem
          key={index}
          file={file}
          url={urls[index] ?? ''}
          single={files.length === 1}
          album={album}
          more={album && index === ALBUM_FROM - 1 ? files.length - ALBUM_FROM : 0}
        />
      ))}
    </span>
  )
}

function LocalItem({
  file,
  url,
  single,
  album,
  more,
}: {
  file: File
  url: string
  single: boolean
  album: boolean
  more: number
}) {
  const known = imageSizeOf(file)
  const [natural, setNatural] = useState<Size | null>(null)
  return (
    <span
      style={album ? { aspectRatio: '1' } : frameStyle(known ?? natural, single)}
      className={FRAME_CLASS}
      title={file.name}
    >
      {url &&
        (isChatImage(file) ? (
          <img
            src={url}
            alt={file.name}
            onLoad={(event) => {
              const image = event.currentTarget
              if (image.naturalWidth && image.naturalHeight)
                setNatural({ width: image.naturalWidth, height: image.naturalHeight })
            }}
            className="size-full object-cover"
          />
        ) : (
          <>
            <video src={url} muted preload="metadata" className="size-full object-cover" />
            <PlayBadge />
          </>
        ))}
      {more > 0 && <MoreBadge count={more} />}
    </span>
  )
}

function MoreBadge({ count }: { count: number }) {
  return (
    <span className="absolute inset-0 flex items-center justify-center bg-black/55 text-2xl font-medium text-white">
      +{count}
    </span>
  )
}

/** Zdjęcia i filmy w dymku wiadomości: jedno szerzej, kilka obok siebie, od czterech album; klik powiększa. */
export function MessageMedia({ media, onOpen }: { media: ChatAttachment[]; onOpen: (id: string) => void }) {
  const album = media.length >= ALBUM_FROM
  return (
    <span className={album ? ALBUM_CLASS : LIST_CLASS}>
      {(album ? media.slice(0, ALBUM_FROM) : media).map((item, index) =>
        expired(item) ? (
          <Missing key={item.id} text={item.kind === 'VIDEO' ? 'Film wygasł' : 'Zdjęcie wygasło'} />
        ) : (
          <MediaItem
            key={item.id}
            item={item}
            single={media.length === 1}
            album={album}
            more={album && index === ALBUM_FROM - 1 ? media.length - ALBUM_FROM : 0}
            onOpen={() => onOpen(item.id)}
          />
        ),
      )}
    </span>
  )
}

function Missing({ text }: { text: string }) {
  return (
    // Miejsce z prawej na godzinę, która stoi na zdjęciu.
    <span className="flex items-center gap-1.5 rounded-md bg-black/6 py-3 pr-20 pl-2 text-xs not-italic dark:bg-white/8">
      <ImageOffIcon className="size-4 shrink-0" />
      {text}
    </span>
  )
}

function MediaItem({
  item,
  single,
  album,
  more,
  onOpen,
}: {
  item: ChatAttachment
  single: boolean
  album: boolean
  more: number
  onOpen: () => void
}) {
  // Własne, właśnie wysłane zdjęcie z pliku w przeglądarce: od razu widoczne, bez ponownego wczytania z serwera.
  const local = sentImageUrl(item.id)
  const [loaded, setLoaded] = useState(local !== null)
  const [failed, setFailed] = useState(false)
  const size = item.width && item.height ? { width: item.width, height: item.height } : null
  const video = item.kind === 'VIDEO'
  if (failed) return <Missing text={video ? 'Nie udało się wczytać filmu' : 'Nie udało się wczytać zdjęcia'} />
  const visibility = cn('size-full object-cover transition-opacity duration-200', loaded ? 'opacity-100' : 'opacity-0')
  return (
    <button
      type="button"
      onClick={onOpen}
      title={item.fileName}
      aria-label={video ? `Odtwórz film ${item.fileName}` : undefined}
      // Miejsce na zdjęcie od razu (wymiary z serwera), żeby rozmowa nie skakała przy wczytywaniu.
      style={album ? { aspectRatio: '1' } : frameStyle(size, single)}
      className={cn(FRAME_CLASS, !loaded && 'loading-shimmer')}
    >
      {video ? (
        <>
          {/* Sam początek filmu jako okładka; całość wczytuje się dopiero w powiększeniu. */}
          <video
            src={`${imageViewUrl(item.id)}#t=0.1`}
            muted
            playsInline
            preload="metadata"
            onLoadedData={() => setLoaded(true)}
            onError={() => setFailed(true)}
            className={visibility}
          />
          <PlayBadge />
        </>
      ) : (
        <img
          src={local ?? imageViewUrl(item.id)}
          alt={item.fileName}
          loading="lazy"
          decoding="async"
          onLoad={() => setLoaded(true)}
          onError={() => setFailed(true)}
          className={visibility}
        />
      )}
      {more > 0 && <MoreBadge count={more} />}
    </button>
  )
}

export type GalleryItem = { attachment: ChatAttachment; authorName: string | null; createdAt: string }

/**
 * Powiększenie zdjęcia albo filmu z przechodzeniem do poprzednich i następnych z tej samej listy (strzałki na ekranie
 * i klawiaturze). Klik w zdjęcie przełącza dopasowanie do okna i prawdziwy rozmiar.
 */
export function MediaLightbox({
  items,
  openId,
  onChange,
}: {
  items: GalleryItem[]
  openId: string | null
  /** Id kolejnego zdjęcia albo `null` = zamknięte. */
  onChange: (id: string | null) => void
}) {
  const index = items.findIndex((item) => item.attachment.id === openId)
  const item = index >= 0 ? items[index] : null
  const [zoomedId, setZoomedId] = useState<string | null>(null)
  const zoomed = zoomedId !== null && zoomedId === openId
  const previous = index > 0 ? items[index - 1].attachment.id : null
  const next = index >= 0 && index < items.length - 1 ? items[index + 1].attachment.id : null

  useEffect(() => {
    if (!item) return
    const onKey = (event: KeyboardEvent) => {
      // Na filmie strzałki przewijają film.
      if (event.target instanceof HTMLVideoElement) return
      if (event.key === 'ArrowLeft' && previous) onChange(previous)
      if (event.key === 'ArrowRight' && next) onChange(next)
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [item, previous, next, onChange])

  return (
    <Dialog open={item !== null} onOpenChange={(open) => !open && onChange(null)}>
      <DialogContent className="gap-3 p-3 sm:max-w-5xl">
        {item && (
          <>
            <div className="pr-8">
              <DialogTitle className="truncate text-sm leading-tight font-medium">
                {item.authorName ?? item.attachment.fileName}
              </DialogTitle>
              <p className="text-xs text-muted-foreground tabular-nums">
                {dayLabel(item.createdAt)}, {messageTime(item.createdAt)}
                {items.length > 1 && ` · ${index + 1} z ${items.length}`}
              </p>
            </div>
            <div className="relative flex h-[75svh] items-center justify-center overflow-auto rounded-lg bg-black/5 dark:bg-black/30">
              {item.attachment.kind === 'VIDEO' ? (
                <video
                  key={item.attachment.id}
                  src={imageViewUrl(item.attachment.id)}
                  controls
                  autoPlay
                  playsInline
                  className="max-h-full max-w-full"
                />
              ) : (
                <img
                  key={item.attachment.id}
                  src={imageViewUrl(item.attachment.id)}
                  alt={item.attachment.fileName}
                  onClick={() => setZoomedId(zoomed ? null : item.attachment.id)}
                  className={cn(
                    zoomed
                      ? 'm-auto max-w-none cursor-zoom-out'
                      : 'max-h-full max-w-full cursor-zoom-in object-contain',
                  )}
                />
              )}
            </div>
            {previous && (
              <Button
                variant="secondary"
                size="icon-lg"
                aria-label="Poprzednie"
                title="Poprzednie (strzałka w lewo)"
                className="absolute top-1/2 left-5 rounded-full shadow-md"
                onClick={() => onChange(previous)}
              >
                <ChevronLeftIcon />
              </Button>
            )}
            {next && (
              <Button
                variant="secondary"
                size="icon-lg"
                aria-label="Następne"
                title="Następne (strzałka w prawo)"
                className="absolute top-1/2 right-5 rounded-full shadow-md"
                onClick={() => onChange(next)}
              >
                <ChevronRightIcon />
              </Button>
            )}
            <div className="flex items-center justify-between gap-2 text-xs text-muted-foreground">
              <span className="min-w-0 truncate">
                {fileSize(item.attachment.sizeBytes)}
                {item.attachment.expiresAt &&
                  ` · do obejrzenia do ${new Date(item.attachment.expiresAt).toLocaleDateString('pl-PL')}`}
              </span>
              <a
                href={imageDownloadUrl(item.attachment.id)}
                className="inline-flex shrink-0 items-center gap-1.5 rounded-md px-2 py-1 font-medium text-foreground hover:bg-muted"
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

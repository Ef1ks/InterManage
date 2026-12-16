import { useState } from 'react'
import { ChevronLeftIcon, ChevronRightIcon, PrinterIcon, RotateCcwIcon, RotateCwIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useRotatePhoto } from '@/features/delivery-intake/api'
import { PHOTO_KINDS } from '@/features/delivery-intake/photo-kinds'
import { printPhotos } from '@/features/delivery-intake/print-photos'
import { ApiError } from '@/lib/api'
import type { IntakeDelivery } from '@/lib/types'

type Photo = IntakeDelivery['photos'][number]

/**
 * Podgląd zdjęć dostawy: przełączanie, obrót (zapisany dla wszystkich, plik się nie zmienia) i druk jednego zdjęcia
 * albo wszystkich.
 */
export function PhotoViewer({
  storeId,
  delivery,
  title,
  photoId,
  onPhotoChange,
  onClose,
}: {
  storeId: string
  delivery: IntakeDelivery
  title: string
  photoId: string | null
  onPhotoChange: (photoId: string) => void
  onClose: () => void
}) {
  const rotate = useRotatePhoto(storeId)
  // Obrót widać od razu, zanim serwer odeśle listę dostaw.
  const [turned, setTurned] = useState<Record<string, number>>({})
  const [printing, setPrinting] = useState<'one' | 'all' | null>(null)

  const photos = delivery.photos.filter((photo) => photo.path !== null)
  const position = photos.findIndex((photo) => photo.id === photoId)
  const current = position === -1 ? null : photos[position]
  const rotationOf = (photo: Photo) => turned[photo.id] ?? photo.rotation

  const turn = (photo: Photo, degrees: number) => {
    const rotation = (rotationOf(photo) + degrees + 360) % 360
    setTurned((all) => ({ ...all, [photo.id]: rotation }))
    rotate.mutate(
      { photoId: photo.id, rotation },
      {
        onError: (error) => {
          setTurned((all) => Object.fromEntries(Object.entries(all).filter(([id]) => id !== photo.id)))
          toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać obrotu zdjęcia')
        },
      },
    )
  }

  const caption = (photo: Photo) => {
    const sameKind = photos.filter((item) => item.kind === photo.kind)
    const number = sameKind.length > 1 ? ` ${sameKind.indexOf(photo) + 1} z ${sameKind.length}` : ''
    return `${PHOTO_KINDS[photo.kind]}${number}`
  }

  const print = async (mode: 'one' | 'all', chosen: Photo[]) => {
    setPrinting(mode)
    try {
      await printPhotos(
        title,
        chosen.map((photo) => ({
          src: photo.path!,
          rotation: rotationOf(photo),
          caption: [title, delivery.documentNumber, caption(photo)].filter(Boolean).join(' · '),
        })),
      )
    } catch (error) {
      toast.error(error instanceof Error ? error.message : 'Nie udało się wydrukować zdjęcia')
    } finally {
      setPrinting(null)
    }
  }

  const close = () => {
    setTurned({})
    onClose()
  }

  return (
    <Dialog open={current !== null} onOpenChange={(open) => !open && close()}>
      <DialogContent className="gap-4 p-4 sm:max-w-4xl">
        <DialogHeader>
          <DialogTitle>{title}</DialogTitle>
          <DialogDescription>
            {current && `Zdjęcie ${position + 1} z ${photos.length}: ${caption(current)}`}
          </DialogDescription>
        </DialogHeader>
        {current && (
          <>
            <RotatedPhoto src={current.path!} rotation={rotationOf(current)} />
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex gap-2">
                <Button variant="outline" onClick={() => turn(current, -90)} aria-label="Obróć w lewo">
                  <RotateCcwIcon />
                  <span className="max-sm:hidden">W lewo</span>
                </Button>
                <Button variant="outline" onClick={() => turn(current, 90)} aria-label="Obróć w prawo">
                  <RotateCwIcon />
                  <span className="max-sm:hidden">W prawo</span>
                </Button>
              </div>
              <div className="flex gap-2">
                <Button
                  variant="outline"
                  loading={printing === 'one'}
                  disabled={printing !== null}
                  onClick={() => print('one', [current])}
                >
                  <PrinterIcon />
                  Drukuj
                </Button>
                {photos.length > 1 && (
                  <Button
                    variant="outline"
                    loading={printing === 'all'}
                    disabled={printing !== null}
                    onClick={() => print('all', photos)}
                  >
                    <PrinterIcon />
                    Drukuj wszystkie ({photos.length})
                  </Button>
                )}
              </div>
              {photos.length > 1 && (
                <div className="flex gap-2">
                  <Button
                    variant="outline"
                    disabled={position === 0}
                    onClick={() => onPhotoChange(photos[position - 1].id)}
                    aria-label="Poprzednie zdjęcie"
                  >
                    <ChevronLeftIcon />
                  </Button>
                  <Button
                    variant="outline"
                    disabled={position === photos.length - 1}
                    onClick={() => onPhotoChange(photos[position + 1].id)}
                    aria-label="Następne zdjęcie"
                  >
                    <ChevronRightIcon />
                  </Button>
                </div>
              )}
            </div>
          </>
        )}
      </DialogContent>
    </Dialog>
  )
}

/** Zdjęcie wpisane w całe pole także po obrocie o 90°: wtedy jego szerokość to wysokość pola i odwrotnie. */
function RotatedPhoto({ src, rotation }: { src: string; rotation: number }) {
  const quarter = rotation % 180 !== 0
  return (
    <div className="relative h-[65vh] w-full overflow-hidden rounded-lg bg-muted" style={{ containerType: 'size' }}>
      <img
        key={src}
        src={src}
        alt=""
        className="absolute top-1/2 left-1/2 max-w-none object-contain"
        style={{
          width: quarter ? '100cqh' : '100cqw',
          height: quarter ? '100cqw' : '100cqh',
          transform: `translate(-50%, -50%) rotate(${rotation}deg)`,
        }}
      />
    </div>
  )
}

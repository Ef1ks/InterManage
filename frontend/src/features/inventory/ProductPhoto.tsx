import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { CameraIcon, ImageOffIcon, Trash2Icon, UploadIcon } from 'lucide-react'
import { useRef, useState } from 'react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { api, ApiError } from '@/lib/api'
import { cn } from '@/lib/utils'

interface ProductPhotoResponse {
  url: string | null
  thumbnailUrl: string | null
  ean: string | null
  /** Zdjęcie dodane przez nas; tylko takie da się usunąć. */
  ownId: string | null
  source: 'OPEN_FOOD_FACTS' | null
}

type PhotoChange = { id: string | null; previousId: string | null }

/**
 * Zdjęcie produktu: własne, z portalu Grupy Muszkieterów (jak w eMEA) albo z Open Food Facts, po EAN-ie z dokumentu i
 * kodach artykułu z kartoteki. Zdjęcia zmieniają się rzadko, więc trzymamy wynik długo.
 */
function useProductPhoto(storeId: string, ean: string | null | undefined, itm8: string | null | undefined) {
  return useQuery({
    queryKey: ['stores', storeId, 'products', 'photo', ean ?? '', itm8 ?? ''],
    queryFn: () => {
      const params = new URLSearchParams()
      if (ean) params.set('ean', ean)
      if (itm8) params.set('itm8', itm8)
      return api<ProductPhotoResponse>(`/stores/${storeId}/products/photo?${params}`)
    },
    enabled: !!(ean || itm8),
    staleTime: 6 * 60 * 60 * 1000,
    gcTime: 6 * 60 * 60 * 1000,
    retry: false,
    meta: { invalidates: false },
  })
}

const MAX_SIDE = 1024

/** Dłuższy bok do 1024 px i JPEG: na karcie i w powiększeniu wystarczy, a zdjęcie z telefonu waży kilka MB. */
async function preparePhoto(file: File): Promise<File> {
  try {
    const bitmap = await createImageBitmap(file)
    const scale = Math.min(1, MAX_SIDE / Math.max(bitmap.width, bitmap.height))
    const canvas = document.createElement('canvas')
    canvas.width = Math.round(bitmap.width * scale)
    canvas.height = Math.round(bitmap.height * scale)
    const context = canvas.getContext('2d')
    if (!context) return file
    // Przezroczyste PNG w JPEG miałoby czarne tło.
    context.fillStyle = '#fff'
    context.fillRect(0, 0, canvas.width, canvas.height)
    context.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
    bitmap.close()
    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/jpeg', 0.85))
    return blob ? new File([blob], 'produkt.jpg', { type: 'image/jpeg' }) : file
  } catch {
    return file
  }
}

/** Dodanie, usunięcie i przywrócenie własnego zdjęcia, z „Przywróć” w toaście. */
function usePhotoChanges(storeId: string, itm8: string | null | undefined) {
  const path = `/stores/${storeId}/products`
  const queryClient = useQueryClient()
  // Zdjęcia nie odświeżają się po zmianach w aplikacji (`invalidates: false`), więc tu robimy to sami, a reszty
  // danych zdjęcie nie zmienia. We wszystkich sklepach, bo zdjęcie jest wspólne.
  const refresh = () =>
    queryClient.invalidateQueries({
      predicate: ({ queryKey }) => queryKey[2] === 'products' && queryKey[3] === 'photo',
    })
  const meta = { invalidates: false }
  const onError = (error: unknown) =>
    toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zdjęcia')
  const restore = useMutation({
    mutationFn: (id: string) => api<PhotoChange>(`${path}/photo/${id}/restore`, { method: 'POST' }),
    meta,
    onSuccess: refresh,
    onError,
  })
  const done = (message: string) => async (change: PhotoChange) => {
    await refresh()
    const previousId = change.previousId
    toast.success(message, {
      action: previousId ? { label: 'Przywróć', onClick: () => restore.mutate(previousId) } : undefined,
    })
  }
  const upload = useMutation({
    mutationFn: async (file: File) => {
      const formData = new FormData()
      formData.append('file', await preparePhoto(file))
      return api<PhotoChange>(`${path}/${itm8}/photo`, { method: 'PUT', formData })
    },
    meta,
    onSuccess: done('Zapisano zdjęcie produktu'),
    onError,
  })
  const remove = useMutation({
    mutationFn: (id: string) => api<PhotoChange>(`${path}/photo/${id}`, { method: 'DELETE' }),
    meta,
    onSuccess: done('Usunięto zdjęcie produktu'),
    onError,
  })
  return { upload, remove }
}

/**
 * Miniatura zdjęcia produktu; klik otwiera je w dużym oknie. `editable` (karta artykułu z kartoteki): zdjęcie można
 * wgrać, upuścić na miniaturę, zmienić i usunąć. W telefonie wybór pliku pozwala od razu zrobić zdjęcie.
 */
export function ProductPhoto({
  storeId,
  ean,
  itm8,
  name,
  className,
  editable = false,
}: {
  storeId: string
  ean: string | null | undefined
  itm8: string | null | undefined
  name: string
  className?: string
  editable?: boolean
}) {
  const photo = useProductPhoto(storeId, ean, itm8)
  const { upload, remove } = usePhotoChanges(storeId, itm8)
  const input = useRef<HTMLInputElement>(null)
  const [open, setOpen] = useState(false)
  const [dropping, setDropping] = useState(false)
  // Miniatura z katalogu bywa, a pełne zdjęcie nie (albo odwrotnie): wtedy pokazujemy to, co się wczytało.
  const [thumbFailed, setThumbFailed] = useState<string | null>(null)
  const data = photo.data
  const thumb = data?.thumbnailUrl && thumbFailed !== data.thumbnailUrl ? data.thumbnailUrl : data?.url
  const canEdit = editable && !!itm8

  if (photo.isPending || upload.isPending) {
    return (
      <div className={cn('loading-shimmer size-28 shrink-0 rounded-lg', className)} role="status">
        <span className="sr-only">{upload.isPending ? 'Zapisuję zdjęcie' : 'Wczytuję zdjęcie'}</span>
      </div>
    )
  }

  const drop = canEdit
    ? {
        onDragOver: (event: React.DragEvent) => {
          event.preventDefault()
          setDropping(true)
        },
        onDragLeave: () => setDropping(false),
        onDrop: (event: React.DragEvent) => {
          event.preventDefault()
          setDropping(false)
          const file = event.dataTransfer.files[0]
          if (file) upload.mutate(file)
        },
      }
    : {}
  const picker = canEdit && (
    <input
      ref={input}
      type="file"
      accept="image/jpeg,image/png,image/webp"
      aria-label="Zdjęcie produktu"
      className="hidden"
      onChange={(event) => {
        const file = event.target.files?.[0]
        event.target.value = ''
        if (file) upload.mutate(file)
      }}
    />
  )
  const emptyClass = cn(
    'flex size-28 shrink-0 flex-col items-center justify-center gap-1 rounded-lg border border-dashed text-center text-xs text-muted-foreground',
    className,
  )

  if (!data?.url || !thumb || thumbFailed === data.url) {
    return canEdit ? (
      <>
        {picker}
        <button
          type="button"
          onClick={() => input.current?.click()}
          className={cn(
            emptyClass,
            'border-input transition-colors duration-150 outline-none hover:bg-muted hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring',
            dropping && 'border-ring bg-muted text-foreground',
          )}
          {...drop}
        >
          <CameraIcon className="size-5" aria-hidden />
          Dodaj zdjęcie
        </button>
      </>
    ) : (
      <div className={emptyClass}>
        <ImageOffIcon className="size-5" aria-hidden />
        {photo.isError ? 'Nie udało się sprawdzić zdjęcia' : 'Brak zdjęcia'}
      </div>
    )
  }

  return (
    <>
      {picker}
      <button
        type="button"
        onClick={() => setOpen(true)}
        title="Powiększ zdjęcie"
        className={cn(
          'size-28 shrink-0 overflow-hidden rounded-lg border bg-white outline-none focus-visible:ring-2 focus-visible:ring-ring',
          dropping && 'ring-2 ring-ring',
          className,
        )}
        {...drop}
      >
        <img
          src={thumb}
          alt={name}
          loading="lazy"
          referrerPolicy="no-referrer"
          onError={() => setThumbFailed(thumb)}
          className="size-full object-contain"
        />
      </button>
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="gap-4 p-6 sm:max-w-3xl">
          <DialogHeader>
            <DialogTitle>{name}</DialogTitle>
            <DialogDescription className="tabular-nums">
              EAN {data.ean}
              {data.source === 'OPEN_FOOD_FACTS' && (
                <>
                  {' · zdjęcie: '}
                  <a
                    href={`https://world.openfoodfacts.org/product/${data.ean}`}
                    target="_blank"
                    rel="noreferrer"
                    className="underline underline-offset-2"
                  >
                    Open Food Facts
                  </a>
                  , CC BY-SA
                </>
              )}
            </DialogDescription>
          </DialogHeader>
          <div className="flex justify-center rounded-lg bg-white p-2">
            <img
              src={data.url}
              alt={name}
              referrerPolicy="no-referrer"
              className="max-h-[70svh] w-auto object-contain"
            />
          </div>
          {canEdit && (
            <div className="flex flex-wrap gap-2">
              <Button variant="outline" onClick={() => input.current?.click()}>
                <UploadIcon />
                Zmień zdjęcie
              </Button>
              {data.ownId && (
                <Button
                  variant="ghost"
                  loading={remove.isPending}
                  onClick={() => remove.mutate(data.ownId!, { onSuccess: () => setOpen(false) })}
                >
                  <Trash2Icon />
                  Usuń
                </Button>
              )}
            </div>
          )}
        </DialogContent>
      </Dialog>
    </>
  )
}

import { useQuery } from '@tanstack/react-query'
import { ImageOffIcon } from 'lucide-react'
import { useState } from 'react'

import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { api } from '@/lib/api'
import { cn } from '@/lib/utils'

interface ProductPhotoResponse {
  url: string | null
  thumbnailUrl: string | null
  ean: string | null
}

/**
 * Zdjęcie produktu z portalu Grupy Muszkieterów (jak w eMEA): serwer sprawdza zdjęcie z gazetki i katalog IMC po EAN-ie
 * z dokumentu i kodach artykułu z kartoteki. Zdjęcia zmieniają się rzadko, więc trzymamy wynik długo.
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

/** Miniatura zdjęcia produktu; klik otwiera je w dużym oknie. Bez zdjęcia na portalu krótki napis. */
export function ProductPhoto({
  storeId,
  ean,
  itm8,
  name,
  className,
}: {
  storeId: string
  ean: string | null | undefined
  itm8: string | null | undefined
  name: string
  className?: string
}) {
  const photo = useProductPhoto(storeId, ean, itm8)
  const [open, setOpen] = useState(false)
  // Miniatura z katalogu bywa, a pełne zdjęcie nie (albo odwrotnie): wtedy pokazujemy to, co się wczytało.
  const [thumbFailed, setThumbFailed] = useState<string | null>(null)
  const data = photo.data
  const thumb = data?.thumbnailUrl && thumbFailed !== data.thumbnailUrl ? data.thumbnailUrl : data?.url

  if (photo.isPending) {
    return <div className={cn('loading-shimmer size-28 shrink-0 rounded-lg', className)} aria-hidden />
  }
  if (!data?.url || !thumb) {
    return (
      <div
        className={cn(
          'flex size-28 shrink-0 flex-col items-center justify-center gap-1 rounded-lg border border-dashed text-center text-xs text-muted-foreground',
          className,
        )}
      >
        <ImageOffIcon className="size-5" aria-hidden />
        {photo.isError ? 'Nie udało się sprawdzić zdjęcia' : 'Brak zdjęcia'}
      </div>
    )
  }

  return (
    <>
      <button
        type="button"
        onClick={() => setOpen(true)}
        title="Powiększ zdjęcie"
        className={cn(
          'size-28 shrink-0 overflow-hidden rounded-lg border bg-white outline-none focus-visible:ring-2 focus-visible:ring-ring',
          className,
        )}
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
            <DialogDescription className="tabular-nums">EAN {data.ean}</DialogDescription>
          </DialogHeader>
          <div className="flex justify-center rounded-lg bg-white p-2">
            <img
              src={data.url}
              alt={name}
              referrerPolicy="no-referrer"
              className="max-h-[70svh] w-auto object-contain"
            />
          </div>
        </DialogContent>
      </Dialog>
    </>
  )
}

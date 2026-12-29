import { useState } from 'react'
import { toast } from 'sonner'

import { TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { formatQuantity } from '@/features/documents/format'
import { ApiError } from '@/lib/api'
import type { InventoryArticles } from '@/lib/types'

import { useCorrectQuantity } from './api'

type Article = InventoryArticles['items'][number]

/** Zmiana policzonej ilości w dwóch krokach: wpisanie i pytanie „czy na pewno”. Mercalys poprawia człowiek. */
export function CorrectQuantityDialog({
  storeId,
  inventoryId,
  article,
  onClose,
}: {
  storeId: string
  inventoryId: string
  article: Article | null
  onClose: () => void
}) {
  // Treść zostaje na czas zamykania okna.
  const [shown, setShown] = useState(article)
  if (article && article !== shown) setShown(article)
  return (
    <Dialog open={article !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-md">
        {shown && (
          <Steps key={shown.code} storeId={storeId} inventoryId={inventoryId} article={shown} onClose={onClose} />
        )}
      </DialogContent>
    </Dialog>
  )
}

/** Zero wolno wpisać (policzono i nie ma); `undefined`: to nie jest ilość. */
function parseCounted(text: string) {
  const plain = text.trim().replace(',', '.')
  return /^\d{1,9}(\.\d{1,3})?$/.test(plain) ? Number(plain) : undefined
}

function Steps({
  storeId,
  inventoryId,
  article,
  onClose,
}: {
  storeId: string
  inventoryId: string
  article: Article
  onClose: () => void
}) {
  const correct = useCorrectQuantity(storeId, inventoryId)
  const [text, setText] = useState('')
  const [error, setError] = useState<string>()
  const [quantity, setQuantity] = useState<number | null>(null)
  const before = article.counted === null ? 'nie policzono' : formatQuantity(article.counted)

  const next = () => {
    const value = parseCounted(text)
    if (value === undefined) setError('Wpisz ilość, np. 12 albo 0,25')
    else if (value === article.counted) setError('Ta ilość jest już wpisana')
    else setQuantity(value)
  }
  const save = () => {
    if (quantity === null) return
    correct.mutate(
      { code: article.code, previous: article.counted, quantity },
      {
        onSuccess: () => {
          toast.success(`${article.name}: ${formatQuantity(quantity)}`, {
            description: 'Popraw tę ilość także w Mercalys.',
          })
          onClose()
        },
        onError: (failure) => {
          toast.error(failure instanceof ApiError ? failure.message : 'Brak połączenia z serwerem')
          // Ktoś dołożył listę: okno ma starą ilość, więc wpisuje się ją od nowa z odświeżonej listy.
          if (failure instanceof ApiError && failure.status === 409) onClose()
        },
      },
    )
  }

  if (quantity !== null) {
    return (
      <>
        <DialogHeader>
          <DialogTitle>Na pewno zmienić ilość?</DialogTitle>
          <DialogDescription>{article.name}</DialogDescription>
        </DialogHeader>
        <p className="flex items-baseline gap-3 text-2xl font-semibold tracking-tight tabular-nums">
          <span className="text-muted-foreground">{before}</span>
          <span aria-label="na">→</span>
          <span>{formatQuantity(quantity)}</span>
        </p>
        <p className="rounded-lg bg-amber-200 p-3 text-sm text-amber-950 dark:bg-amber-950/70 dark:text-amber-100">
          Zmiana jest tylko w aplikacji. W Mercalys popraw tę ilość ręcznie.
        </p>
        <div className="flex flex-wrap justify-end gap-2">
          <Button variant="outline" disabled={correct.isPending} onClick={() => setQuantity(null)}>
            Wróć
          </Button>
          <Button autoFocus loading={correct.isPending} onClick={save}>
            Tak, zmień
          </Button>
        </div>
      </>
    )
  }
  return (
    <form
      className="contents"
      onSubmit={(event) => {
        event.preventDefault()
        next()
      }}
    >
      <DialogHeader>
        <DialogTitle>Zmień policzoną ilość</DialogTitle>
        <DialogDescription>
          {article.name}. Stan: {formatQuantity(article.stock)}, policzono:{' '}
          {article.counted === null ? 'jeszcze nie' : before}.
        </DialogDescription>
      </DialogHeader>
      <TextField
        label="Razem policzono"
        inputMode="decimal"
        autoComplete="off"
        autoFocus
        value={text}
        error={error}
        hint="Tak jak w Mercalys: cały wielopak to 1, pojedyncza sztuka z czteropaka to 0,25."
        onChange={(event) => {
          setText(event.target.value)
          setError(undefined)
        }}
      />
      <div className="flex flex-wrap justify-end gap-2">
        <Button type="button" variant="outline" onClick={onClose}>
          Anuluj
        </Button>
        <Button type="submit">Dalej</Button>
      </div>
    </form>
  )
}

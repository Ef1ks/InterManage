import { useState } from 'react'
import { MinusIcon, PlusIcon, ShoppingCartIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import { formatQuantity, parseAmount } from '@/features/documents/format'
import { cn } from '@/lib/utils'
import { useAppDispatch, useAppSelector } from '@/store'
import { setOfferQuantity } from '@/store/offerCartSlice'

const MAX_QUANTITY = 9_999_999

/**
 * Ilość towaru w koszyku, w sztukach. Plus i minus zmieniają ją o opakowanie hurtowni, a w pole można wpisać
 * dowolną. Towar spoza koszyka ma sam przycisk „Dodaj”.
 */
export function OfferQuantity({
  storeId,
  id,
  name,
  packSize,
  pieces = null,
  disabled = false,
}: {
  storeId: string
  id: number
  name: string
  packSize: number | null
  /** Za tyle sztuk jest cena hurtowni: jedna zamówiona pozycja to zbiorcze opakowanie. */
  pieces?: number | null
  disabled?: boolean
}) {
  const dispatch = useAppDispatch()
  const quantity = useAppSelector((state) => state.offerCart[storeId]?.find((item) => item.id === id)?.quantity ?? 0)
  const [draft, setDraft] = useState<string | null>(null)
  const step = packSize != null && packSize > 0 ? packSize : 1

  const set = (next: number) =>
    dispatch(setOfferQuantity({ storeId, id, quantity: Math.min(MAX_QUANTITY, Math.max(0, next)) }))

  const commit = () => {
    const value = draft == null ? undefined : parseAmount(draft)
    if (value !== undefined) set(value ?? 0)
    setDraft(null)
  }

  if (quantity === 0 && draft == null) {
    return (
      <Button variant="outline" disabled={disabled} onClick={() => set(step)} aria-label={`Dodaj do koszyka: ${name}`}>
        <ShoppingCartIcon />
        Dodaj
      </Button>
    )
  }
  const packs = quantity / step
  return (
    <div className="inline-flex flex-col items-center gap-0.5">
      <div className="inline-flex items-center rounded-lg border bg-background">
        <Button
          variant="ghost"
          size="icon-sm"
          aria-label={quantity <= step ? `Wyjmij z koszyka: ${name}` : `Mniej: ${name}`}
          onClick={() => set(quantity - step)}
        >
          <MinusIcon />
        </Button>
        <input
          inputMode="decimal"
          aria-label={`Ilość: ${name}`}
          value={draft ?? formatQuantity(quantity)}
          onFocus={(event) => event.target.select()}
          onChange={(event) => setDraft(event.target.value)}
          onBlur={commit}
          onKeyDown={(event) => {
            if (event.key === 'Enter') event.currentTarget.blur()
            if (event.key === 'Escape') setDraft(null)
          }}
          className="h-7 w-10 bg-transparent text-center text-sm font-medium tabular-nums outline-none focus-visible:bg-muted"
        />
        <Button
          variant="ghost"
          size="icon-sm"
          disabled={disabled}
          aria-label={`Więcej: ${name}`}
          onClick={() => set(quantity + step)}
        >
          <PlusIcon />
        </Button>
      </div>
      {step === 1 && pieces != null && pieces > 1 && (
        <span className="text-xs text-muted-foreground tabular-nums">= {formatQuantity(quantity * pieces)} szt.</span>
      )}
      {step > 1 && (
        <span
          className={cn(
            'text-xs tabular-nums',
            Number.isInteger(packs) ? 'text-muted-foreground' : 'text-amber-800 dark:text-amber-200',
          )}
          title={Number.isInteger(packs) ? undefined : `Hurtownia pakuje po ${formatQuantity(step)}`}
        >
          {formatQuantity(Math.round(packs * 100) / 100)} opak.
        </span>
      )}
    </div>
  )
}

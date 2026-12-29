import { type FormEvent, useState } from 'react'
import { PlusIcon } from 'lucide-react'
import { toast } from 'sonner'

import { TextField } from '@/components/form/text-field'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { useTransferNoteActions } from '@/features/assistant/transfer-notes-api'
import { ProductSearchField } from '@/features/deli-order/ProductSearchField'
import { cn } from '@/lib/utils'

import { parseQuantity, quantityText } from './quantity'

/** Ilość zapisuje się po wyjściu z pola albo Enterze; zły wpis wraca do poprzedniej wartości. */
export function QuantityInput({
  label,
  value,
  signed,
  disabled,
  onSave,
}: {
  label: string
  value: number | null
  signed: boolean
  disabled: boolean
  onSave: (value: number) => void
}) {
  const initial = value === null ? '' : quantityText(value)
  const [text, setText] = useState(initial)
  const save = () => {
    if (text === initial) return
    const next = parseQuantity(text, signed)
    if (next === null) {
      if (text.trim()) toast.error('Wpisz ilość, np. 2 albo 1,25')
      setText(initial)
      return
    }
    if (next === value) setText(initial)
    else onSave(next)
  }
  return (
    <div className="flex shrink-0 items-center gap-1.5">
      <Input
        aria-label={label}
        inputMode={signed ? 'text' : 'decimal'}
        autoComplete="off"
        placeholder="brak"
        value={text}
        disabled={disabled}
        onChange={(event) => setText(event.target.value)}
        onBlur={save}
        onKeyDown={(event) => {
          if (event.key === 'Enter') event.currentTarget.blur()
        }}
        className={cn(
          'h-9 w-20 bg-background text-right tabular-nums',
          value === null && 'border-amber-500 dark:border-amber-600',
        )}
      />
    </div>
  )
}

export type PickedArticle = { code: string; name: string }

const NO_PRODUCTS = new Set<string>()

/** Artykuł z kartoteki po nazwie, marce albo kodzie; zeskanowany EAN działa od razu, bez wybierania z listy. */
export function ArticleSearch({
  storeId,
  onPick,
  disabled,
}: {
  storeId: string
  onPick: (article: PickedArticle) => void
  disabled?: boolean
}) {
  return (
    <ProductSearchField
      source={{ storeId }}
      addedProductIds={NO_PRODUCTS}
      disabled={disabled}
      placeholder="Szukaj w kartotece: nazwa, marka, EAN"
      onAdd={({ itm8, name, ean }) => onPick({ code: itm8, name: name ?? ean })}
      onCode={(code) => onPick({ code, name: `EAN ${code}` })}
    />
  )
}

export function AddLine({ storeId, noteId }: { storeId: string; noteId: string }) {
  const { add } = useTransferNoteActions(storeId)
  const [article, setArticle] = useState<PickedArticle | null>(null)
  const [quantity, setQuantity] = useState('')
  const parsed = parseQuantity(quantity)
  const submit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!article || !parsed) return
    add.mutate(
      { id: noteId, items: [{ code: article.code, quantity: parsed }] },
      {
        onSuccess: () => {
          setArticle(null)
          setQuantity('')
        },
      },
    )
  }
  return (
    <section className="grid gap-2">
      <h3 className="font-medium">Dodaj artykuł</h3>
      {article ? (
        <form className="flex flex-wrap items-center gap-2" onSubmit={submit}>
          <p className="min-w-48 flex-1 font-medium wrap-anywhere">{article.name}</p>
          <TextField
            label="Ilość"
            inputMode="decimal"
            autoComplete="off"
            autoFocus
            className="w-28"
            value={quantity}
            onChange={(event) => setQuantity(event.target.value)}
          />
          <Button type="submit" variant="outline" size="lg" loading={add.isPending} disabled={!parsed}>
            <PlusIcon data-icon="inline-start" />
            Dodaj
          </Button>
          <Button variant="ghost" size="lg" disabled={add.isPending} onClick={() => setArticle(null)}>
            Zmień
          </Button>
        </form>
      ) : (
        <ArticleSearch storeId={storeId} onPick={setArticle} />
      )}
    </section>
  )
}

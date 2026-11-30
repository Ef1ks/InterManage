import { useState } from 'react'
import { Link2OffIcon } from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useRecipeLinks, useRecipeLinkSuggestions, useRecipeProductSearch } from '@/features/deli-recipes/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError } from '@/lib/api'
import type { RecipeArticle } from '@/lib/types'

export type LinkTarget = {
  name: string
  /** Wyrób albo składnik: tylko do opisu w oknie. */
  kind: 'recipe' | 'ingredient'
  article: RecipeArticle | null
}

type Props = {
  storeId: string
  target: LinkTarget | null
  onClose: () => void
  /** Po przypięciu albo odpięciu (np. edytor odświeża swoje wiersze). */
  onChanged?: (name: string, article: RecipeArticle | null) => void
}

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/**
 * Przypięcie nazwy wyrobu albo składnika do artykułu kartoteki: propozycje podobnych nazw jak we wprowadzaniu
 * danych, a gdy żadna nie pasuje, wyszukiwarka. Nazwa przypięta raz jest przypięta w każdym wyrobie.
 */
export function LinkArticleDialog({ storeId, target, onClose, onChanged }: Props) {
  return (
    <Dialog open={target !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="gap-4 p-6 sm:max-w-2xl">
        {target && (
          <LinkContent key={target.name} storeId={storeId} target={target} onClose={onClose} onChanged={onChanged} />
        )}
      </DialogContent>
    </Dialog>
  )
}

function LinkContent({
  storeId,
  target,
  onClose,
  onChanged,
}: {
  storeId: string
  target: LinkTarget
  onClose: () => void
  onChanged?: (name: string, article: RecipeArticle | null) => void
}) {
  const [query, setQuery] = useState('')
  const suggestions = useRecipeLinkSuggestions(storeId, target.name)
  const search = useRecipeProductSearch(storeId, query)
  const { link, unlink, restore } = useRecipeLinks(storeId)
  const [pending, setPending] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)

  const searching = search.longEnough
  const loading = searching ? search.isPending : suggestions.isPending
  const items = searching ? (search.data ?? []) : (suggestions.data ?? [])

  const undoTo = (previous: RecipeArticle | null, current: RecipeArticle) => () => {
    const action = previous ? restore.mutateAsync(previous.linkId) : unlink.mutateAsync(current.linkId)
    action
      .then(() => onChanged?.(target.name, previous))
      .catch((failure) => toast.error(errorMessage(failure, 'Nie udało się cofnąć')))
  }

  const pick = (itm8: string) => {
    setPending(itm8)
    setError(null)
    const previous = target.article
    link.mutate(
      { name: target.name, itm8 },
      {
        onSuccess: (result) => {
          onChanged?.(target.name, result.article)
          onClose()
          toast.success(`Przypięto „${target.name}”`, {
            description: `${result.article.name} · we wszystkich wyrobach z tą nazwą`,
            action: { label: 'Cofnij', onClick: undoTo(previous, result.article) },
          })
        },
        onError: (failure) => {
          setError(errorMessage(failure, 'Nie udało się przypiąć artykułu'))
          setPending(null)
        },
      },
    )
  }

  const removeLink = () => {
    const current = target.article
    if (!current) return
    unlink.mutate(current.linkId, {
      onSuccess: () => {
        onChanged?.(target.name, null)
        onClose()
        toast.success('Odpięto artykuł', {
          action: {
            label: 'Przywróć',
            onClick: () =>
              restore.mutate(current.linkId, {
                onSuccess: (article) => onChanged?.(target.name, article),
                onError: (failure) => toast.error(errorMessage(failure, 'Nie udało się przywrócić')),
              }),
          },
        })
      },
      onError: (failure) => setError(errorMessage(failure, 'Nie udało się odpiąć')),
    })
  }

  return (
    <>
      <DialogHeader>
        <DialogTitle className="text-lg">Przypisz do artykułu</DialogTitle>
        <DialogDescription>
          Przypięcie dotyczy nazwy, więc obowiązuje w każdym wyrobie, w którym{' '}
          {target.kind === 'recipe' ? 'ten wyrób' : 'ten składnik'} występuje.
        </DialogDescription>
      </DialogHeader>

      <div className="rounded-xl border bg-muted px-4 py-3">
        <p className="text-xs text-muted-foreground">{target.kind === 'recipe' ? 'Gotowy wyrób' : 'Składnik'}</p>
        <p className="text-base font-semibold break-words">{target.name}</p>
      </div>

      {target.article && (
        <div className="flex items-center gap-3 rounded-xl bg-sky-200 px-3.5 py-2.5 text-sm text-sky-950 dark:bg-sky-900 dark:text-sky-50">
          <span className="min-w-0 flex-1">
            Przypisane do <span className="font-medium">{target.article.name}</span>. Wybierz inny artykuł albo odepnij.
          </span>
          <Button variant="outline" size="sm" onClick={removeLink} loading={unlink.isPending}>
            <Link2OffIcon />
            Odepnij
          </Button>
        </div>
      )}

      {error && <p className="text-sm text-destructive">{error}</p>}

      <SearchInput
        value={query}
        onChange={setQuery}
        placeholder="Szukaj w kartotece: nazwa, marka, EAN, ITM8"
        autoFocus
      />

      <div className="max-h-[45svh] min-h-32 overflow-y-auto overscroll-contain rounded-xl border">
        {loading ? (
          <LoadingPanel className="m-3 h-24 rounded-lg" />
        ) : items.length === 0 ? (
          <p className="px-4 py-6 text-center text-sm text-muted-foreground">
            {searching ? 'Nic nie pasuje.' : 'Brak podobnych artykułów. Poszukaj w kartotece.'}
          </p>
        ) : (
          <ul className="divide-y">
            {items.map((item) => {
              const current = target.article?.itm8 === item.itm8
              return (
                <li key={item.itm8} className="flex items-center gap-4 px-4 py-2.5">
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-sm font-medium">{item.name}</span>
                    <span className="block truncate text-xs text-muted-foreground tabular-nums">
                      {[item.brand, item.ean && `EAN ${item.ean}`, `ITM8 ${item.itm8.replace(/^0+/, '')}`]
                        .filter(Boolean)
                        .join(' · ')}
                    </span>
                  </span>
                  <ArticleStatsButton article={item} />
                  <Button
                    size="sm"
                    variant={current ? 'outline' : 'default'}
                    onClick={() => pick(item.itm8)}
                    loading={pending === item.itm8}
                    disabled={current || (pending !== null && pending !== item.itm8)}
                  >
                    {current ? 'Przypisane' : 'Przypisz'}
                  </Button>
                </li>
              )
            })}
          </ul>
        )}
      </div>
    </>
  )
}

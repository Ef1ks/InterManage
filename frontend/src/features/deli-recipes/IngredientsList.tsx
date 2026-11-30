import { useMemo, useState } from 'react'
import { useSearchParams } from 'react-router'

import { SegmentedField } from '@/components/form'
import { SearchInput } from '@/components/SearchInput'
import { TableSkeletonRows } from '@/components/TableSkeleton'
import { Button } from '@/components/ui/button'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { useRecipeIngredients } from '@/features/deli-recipes/api'
import { ArticleCell } from '@/features/deli-recipes/ArticleCell'
import { matchesText } from '@/features/deli-recipes/format'
import { LinkArticleDialog, type LinkTarget } from '@/features/deli-recipes/LinkArticleDialog'
import type { StoreSummary } from '@/lib/types'
import { useSearchParamText } from '@/lib/use-search-param-text'

type Filter = 'all' | 'no-article'

/** Składniki wszystkich wyrobów, każda nazwa raz: tu najszybciej przypina się je do artykułów. */
export function IngredientsList({ store }: { store: StoreSummary }) {
  const canEdit = useCan('BUTCHER_PRODUCTION', 'EDIT')
  const { data, isPending, isError, refetch } = useRecipeIngredients(store.id)
  const { text, setText, debounced } = useSearchParamText('szukaj')
  const [params, setParams] = useSearchParams()
  const filter: Filter = params.get('filtr') === 'bez-artykulu' ? 'no-article' : 'all'
  const [linkTarget, setLinkTarget] = useState<LinkTarget | null>(null)

  const setFilter = (next: Filter) =>
    setParams(
      (current) => {
        const copy = new URLSearchParams(current)
        if (next === 'no-article') copy.set('filtr', 'bez-artykulu')
        else copy.delete('filtr')
        return copy
      },
      { replace: true },
    )

  const ingredients = useMemo(() => data ?? [], [data])
  const unlinked = ingredients.filter((ingredient) => !ingredient.article).length
  const visible = useMemo(
    () =>
      ingredients.filter(
        (ingredient) =>
          matchesText(`${ingredient.name} ${ingredient.article?.name ?? ''}`, debounced) &&
          (filter === 'all' || !ingredient.article),
      ),
    [ingredients, debounced, filter],
  )

  if (isError) {
    return (
      <p className="py-10 text-center text-sm text-muted-foreground">
        Nie udało się wczytać składników.{' '}
        <Button variant="link" className="h-auto p-0" onClick={() => refetch()}>
          Spróbuj ponownie
        </Button>
      </p>
    )
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-3">
        <SearchInput value={text} onChange={setText} placeholder="Szukaj składnika" className="w-full sm:w-72" />
        <SegmentedField
          label="Pokaż"
          value={filter}
          onChange={setFilter}
          options={[
            { value: 'all', label: `Wszystkie (${ingredients.length})` },
            { value: 'no-article', label: `Bez artykułu (${unlinked})` },
          ]}
        />
      </div>

      <div className="overflow-x-auto rounded-xl border bg-card">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Składnik</TableHead>
              <TableHead className="text-right">W wyrobach</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {isPending ? (
              <TableSkeletonRows rows={8} columns={2} />
            ) : visible.length === 0 ? (
              <TableRow>
                <TableCell colSpan={2} className="py-10 text-center text-sm text-muted-foreground">
                  {ingredients.length === 0 ? 'Wyroby nie mają jeszcze składników.' : 'Nic nie pasuje.'}
                </TableCell>
              </TableRow>
            ) : (
              visible.map((ingredient) => (
                <TableRow key={ingredient.nameKey}>
                  <TableCell className="max-w-0 min-w-64 py-2.5">
                    <span className="block truncate font-medium">{ingredient.name}</span>
                    <span className="mt-0.5 block">
                      <ArticleCell
                        article={ingredient.article}
                        canEdit={canEdit}
                        onLink={() =>
                          setLinkTarget({ name: ingredient.name, kind: 'ingredient', article: ingredient.article })
                        }
                      />
                    </span>
                  </TableCell>
                  <TableCell className="text-right tabular-nums">{ingredient.recipeCount}</TableCell>
                </TableRow>
              ))
            )}
          </TableBody>
        </Table>
      </div>

      <LinkArticleDialog storeId={store.id} target={linkTarget} onClose={() => setLinkTarget(null)} />
    </div>
  )
}

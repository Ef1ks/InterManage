import { useState } from 'react'
import { ListChecksIcon } from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useRecipeMutations, useRecipes } from '@/features/deli-recipes/api'
import { recipeCode } from '@/features/butcher/api'
import { ApiError } from '@/lib/api'
import { matchesSearch } from '@/lib/search'
import type { RecipeSummary } from '@/lib/types'

/**
 * Wybór wyrobów na formularzu karty HACCP: receptura zostaje, ale wyrób, którego się teraz nie robi (np. sezonowy),
 * nie zajmuje miejsca na codziennym wydruku. Zapis podaje całą listę, „Cofnij” oddaje poprzednią.
 */
export function FormRecipesButton({ storeId, canEdit }: { storeId: string; canEdit: boolean }) {
  const [open, setOpen] = useState(false)
  const recipes = useRecipes(storeId)
  const all = recipes.data ?? []
  const onForm = all.filter((recipe) => recipe.onForm).length
  return (
    <>
      <Button variant="outline" size="xl" onClick={() => setOpen(true)} disabled={!canEdit}>
        <ListChecksIcon />
        Wyroby na formularzu
        {recipes.data && (
          <span className="text-muted-foreground tabular-nums">
            {onForm} z {all.length}
          </span>
        )}
      </Button>
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="gap-4 p-6 sm:max-w-5xl">
          <DialogHeader>
            <DialogTitle className="text-lg">Wyroby na formularzu</DialogTitle>
            <DialogDescription>
              Zaznacz wyroby, które teraz robicie. Odznaczone znikną z wydruku formularza, a ich receptury zostają i
              można je zaznaczyć z powrotem w każdej chwili.
            </DialogDescription>
          </DialogHeader>
          {recipes.isPending ? (
            <LoadingPanel className="h-64 rounded-xl" />
          ) : recipes.isError ? (
            <p className="py-6 text-center text-sm text-destructive">Nie udało się wczytać receptur.</p>
          ) : all.length === 0 ? (
            <p className="rounded-xl border px-4 py-6 text-center text-sm text-muted-foreground">
              Nie ma jeszcze receptur. Wgraj je w Recepturach.
            </p>
          ) : (
            open && <RecipesGrid storeId={storeId} recipes={all} onDone={() => setOpen(false)} />
          )}
        </DialogContent>
      </Dialog>
    </>
  )
}

function RecipesGrid({ storeId, recipes, onDone }: { storeId: string; recipes: RecipeSummary[]; onDone: () => void }) {
  const [chosen, setChosen] = useState(() => new Set(recipes.filter((recipe) => recipe.onForm).map((r) => r.id)))
  const [filter, setFilter] = useState('')
  const { setOnForm } = useRecipeMutations(storeId)

  const sorted = [...recipes].sort((a, b) => a.name.localeCompare(b.name, 'pl'))
  const visible = sorted.filter((recipe) => matchesSearch([recipe.name, recipeCode(recipe.cardCode)], filter))

  const toggle = (id: string) =>
    setChosen((current) => {
      const next = new Set(current)
      if (!next.delete(id)) next.add(id)
      return next
    })

  const setVisible = (value: boolean) =>
    setChosen((current) => {
      const next = new Set(current)
      visible.forEach((recipe) => (value ? next.add(recipe.id) : next.delete(recipe.id)))
      return next
    })

  const submit = () => {
    const previous = recipes.filter((recipe) => recipe.onForm).map((recipe) => recipe.id)
    setOnForm.mutate([...chosen], {
      onSuccess: () => {
        toast.success(`Na formularzu: ${chosen.size} z ${recipes.length} wyrobów`, {
          action: {
            label: 'Cofnij',
            onClick: () =>
              setOnForm.mutate(previous, {
                onError: (failure) =>
                  toast.error(failure instanceof ApiError ? failure.message : 'Nie udało się cofnąć'),
              }),
          },
        })
        onDone()
      },
      onError: (failure) =>
        toast.error(failure instanceof ApiError ? failure.message : 'Nie udało się zapisać formularza'),
    })
  }

  return (
    <>
      <div className="flex flex-wrap items-center gap-2">
        <SearchInput
          value={filter}
          onChange={setFilter}
          placeholder="Szukaj: nazwa, kod W"
          className="min-w-48 flex-1"
        />
        <Button variant="outline" size="sm" onClick={() => setVisible(true)}>
          Zaznacz wszystkie
        </Button>
        <Button variant="outline" size="sm" onClick={() => setVisible(false)}>
          Odznacz wszystkie
        </Button>
      </div>

      {visible.length === 0 ? (
        <p className="px-3 py-6 text-center text-sm text-muted-foreground">Nic nie pasuje do wyszukiwania.</p>
      ) : (
        <ul className="grid max-h-[60svh] overflow-x-hidden overflow-y-auto rounded-xl border sm:grid-cols-2 lg:grid-cols-3">
          {visible.map((recipe) => (
            <li key={recipe.id} className="-mr-px -mb-px border-r border-b">
              <label className="flex h-full cursor-pointer items-center gap-2 px-3 py-1.5 text-sm hover:bg-accent has-checked:bg-blue-200 has-checked:hover:bg-blue-300 dark:has-checked:bg-blue-950 dark:has-checked:hover:bg-blue-900">
                <input
                  type="checkbox"
                  checked={chosen.has(recipe.id)}
                  onChange={() => toggle(recipe.id)}
                  className="size-4 shrink-0 accent-blue-600"
                />
                <span className="min-w-0 flex-1 truncate" title={recipe.name}>
                  {recipe.name}
                </span>
                <span className="text-xs text-muted-foreground tabular-nums">{recipeCode(recipe.cardCode)}</span>
              </label>
            </li>
          ))}
        </ul>
      )}

      <div className="flex flex-wrap items-center justify-between gap-3">
        <span className="text-sm text-muted-foreground tabular-nums" aria-live="polite">
          Na formularzu: {chosen.size} z {recipes.length}
        </span>
        <Button onClick={submit} loading={setOnForm.isPending}>
          Zapisz
        </Button>
      </div>
    </>
  )
}

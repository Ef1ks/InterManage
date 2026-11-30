import { useMemo, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router'
import { FileSpreadsheetIcon, PlusIcon, TriangleAlertIcon } from 'lucide-react'
import { toast } from 'sonner'

import { FileDropZone } from '@/components/FileDropZone'
import { SegmentedField } from '@/components/form'
import { ImportError } from '@/components/ImportError'
import { SearchInput } from '@/components/SearchInput'
import { TableSkeletonRows } from '@/components/TableSkeleton'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { useCalculations } from '@/features/deli-prices/api'
import { formatMoney } from '@/features/deli-prices/format'
import { recipePaths, useRecipeMutations, useRecipes } from '@/features/deli-recipes/api'
import { recipeCode } from '@/features/butcher/api'
import { ArticleCell } from '@/features/deli-recipes/ArticleCell'
import { formatNumber, matchesText } from '@/features/deli-recipes/format'
import { LinkArticleDialog, type LinkTarget } from '@/features/deli-recipes/LinkArticleDialog'
import { ApiError } from '@/lib/api'
import type { StoreSummary } from '@/lib/types'
import { useSearchParamText } from '@/lib/use-search-param-text'

type Filter = 'all' | 'anomalies' | 'no-article' | 'no-ingredient-article'

const FILTER_PARAM = 'filtr'
const FILTERS: Record<string, Filter> = {
  'do-sprawdzenia': 'anomalies',
  'bez-artykulu': 'no-article',
  skladniki: 'no-ingredient-article',
}
const FILTER_VALUES: Record<Filter, string | null> = {
  all: null,
  anomalies: 'do-sprawdzenia',
  'no-article': 'bez-artykulu',
  'no-ingredient-article': 'skladniki',
}

/** Gotowe wyroby sklepu: wyszukiwarka, filtr nieprzypiętych, wgranie z pliku E-haccp i nowy wyrób. */
export function RecipesList({ store }: { store: StoreSummary }) {
  const canEdit = useCan('BUTCHER_PRODUCTION', 'EDIT')
  const navigate = useNavigate()
  const { data, isPending, isError, refetch } = useRecipes(store.id)
  // Cena wyrobu z jego kalkulacji (receptura z przypiętym artykułem).
  const { data: calculations } = useCalculations(store.id)
  const priceOf = useMemo(
    () => new Map((calculations ?? []).map((calculation) => [calculation.recipeId, calculation])),
    [calculations],
  )
  const { text, setText, debounced } = useSearchParamText('szukaj')
  const [params, setParams] = useSearchParams()
  const filter = FILTERS[params.get(FILTER_PARAM) ?? ''] ?? 'all'
  const [linkTarget, setLinkTarget] = useState<LinkTarget | null>(null)
  const [importOpen, setImportOpen] = useState(false)

  const setFilter = (next: Filter) =>
    setParams(
      (current) => {
        const copy = new URLSearchParams(current)
        const value = FILTER_VALUES[next]
        if (value) copy.set(FILTER_PARAM, value)
        else copy.delete(FILTER_PARAM)
        return copy
      },
      { replace: true },
    )

  const recipes = useMemo(() => data ?? [], [data])
  const counts = useMemo(
    () => ({
      anomalies: recipes.filter((recipe) => recipe.anomalyCount > 0).length,
      noArticle: recipes.filter((recipe) => !recipe.article).length,
      noIngredientArticle: recipes.filter((recipe) => recipe.unlinkedItemCount > 0).length,
    }),
    [recipes],
  )
  const visible = useMemo(
    () =>
      recipes.filter(
        (recipe) =>
          matchesText(`${recipe.name} ${recipe.article?.name ?? ''} ${recipe.article?.itm8 ?? ''}`, debounced) &&
          (filter === 'all' ||
            (filter === 'anomalies' && recipe.anomalyCount > 0) ||
            (filter === 'no-article' && !recipe.article) ||
            (filter === 'no-ingredient-article' && recipe.unlinkedItemCount > 0)),
      ),
    [recipes, debounced, filter],
  )

  if (isError) {
    return (
      <p className="py-10 text-center text-sm text-muted-foreground">
        Nie udało się wczytać wyrobów.{' '}
        <Button variant="link" className="h-auto p-0" onClick={() => refetch()}>
          Spróbuj ponownie
        </Button>
      </p>
    )
  }

  const empty = !isPending && recipes.length === 0

  return (
    <div className="space-y-4">
      {empty ? (
        <EmptyState storeId={store.id} canEdit={canEdit} onCreate={() => navigate(recipePaths.create)} />
      ) : (
        <>
          <div className="flex flex-wrap items-center gap-3">
            <SearchInput value={text} onChange={setText} placeholder="Szukaj wyrobu" className="w-full sm:w-72" />
            <SegmentedField
              label="Pokaż"
              value={filter}
              onChange={setFilter}
              options={[
                { value: 'all', label: `Wszystkie (${recipes.length})` },
                ...(counts.anomalies > 0 || filter === 'anomalies'
                  ? [{ value: 'anomalies' as const, label: `Do sprawdzenia (${counts.anomalies})` }]
                  : []),
                { value: 'no-article', label: `Bez artykułu (${counts.noArticle})` },
                { value: 'no-ingredient-article', label: `Składniki bez artykułu (${counts.noIngredientArticle})` },
              ]}
            />
            {canEdit && (
              <div className="ml-auto flex gap-2">
                <Button variant="outline" onClick={() => setImportOpen(true)}>
                  <FileSpreadsheetIcon />
                  Wczytaj z pliku HACCP
                </Button>
                <Button onClick={() => navigate(recipePaths.create)}>
                  <PlusIcon />
                  Nowy wyrób
                </Button>
              </div>
            )}
          </div>

          <div className="overflow-x-auto rounded-xl border bg-card">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Wyrób</TableHead>
                  <TableHead className="text-right">Składniki</TableHead>
                  <TableHead className="text-right">Z partii</TableHead>
                  <TableHead className="text-right">Komora</TableHead>
                  <TableHead className="text-right">Baton</TableHead>
                  <TableHead className="text-right">Data z próby</TableHead>
                  <TableHead className="text-right">Koszt 1 kg</TableHead>
                  <TableHead className="text-right">Cena 1 kg</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {isPending ? (
                  <TableSkeletonRows rows={8} columns={8} />
                ) : visible.length === 0 ? (
                  <TableRow>
                    <TableCell colSpan={8} className="py-10 text-center text-sm text-muted-foreground">
                      Nic nie pasuje do wyszukiwania i filtra.
                    </TableCell>
                  </TableRow>
                ) : (
                  visible.map((recipe) => (
                    <TableRow
                      key={recipe.id}
                      className="cursor-pointer"
                      onClick={() => navigate(recipePaths.recipe(recipe.id))}
                    >
                      <TableCell className="max-w-0 min-w-64 py-2.5">
                        <span className="flex min-w-0 items-center gap-2">
                          <span className="truncate font-medium">{recipe.name}</span>
                          <span className="shrink-0 text-xs text-muted-foreground tabular-nums">
                            {recipeCode(recipe.cardCode)}
                          </span>
                          {!recipe.onForm && (
                            <span className="shrink-0 rounded-md bg-muted px-1.5 py-0.5 text-xs text-muted-foreground">
                              poza formularzem
                            </span>
                          )}
                          {recipe.anomalyCount > 0 && (
                            <span
                              className="inline-flex shrink-0 items-center gap-1 rounded-md bg-red-200 px-1.5 py-0.5 text-xs font-medium text-red-950 dark:bg-red-900 dark:text-red-50"
                              title="Składnik z nietypową ilością, np. więcej niż cała partia"
                            >
                              <TriangleAlertIcon className="size-3" />
                              {recipe.anomalyCount === 1
                                ? 'ilość do sprawdzenia'
                                : `${recipe.anomalyCount} ilości do sprawdzenia`}
                            </span>
                          )}
                        </span>
                        <span className="mt-0.5 block">
                          <ArticleCell
                            article={recipe.article}
                            canEdit={canEdit}
                            onLink={() => setLinkTarget({ name: recipe.name, kind: 'recipe', article: recipe.article })}
                          />
                        </span>
                      </TableCell>
                      <TableCell className="text-right tabular-nums">
                        {recipe.itemCount}
                        {recipe.unlinkedItemCount > 0 && (
                          <span className="mt-0.5 block text-xs text-amber-800 dark:text-amber-300">
                            {recipe.unlinkedItemCount} bez artykułu
                          </span>
                        )}
                      </TableCell>
                      <TableCell className="text-right tabular-nums">
                        {recipe.batchYield != null ? `${formatNumber(recipe.batchYield)} kg` : '–'}
                      </TableCell>
                      <TableCell className="text-right tabular-nums">
                        {recipe.chamberTemperature != null ? `${formatNumber(recipe.chamberTemperature)}°C` : '–'}
                      </TableCell>
                      <TableCell className="text-right tabular-nums">
                        {recipe.coreTemperature != null ? `${formatNumber(recipe.coreTemperature)}°C` : '–'}
                      </TableCell>
                      <TableCell className="text-right tabular-nums">
                        {recipe.trialDays != null ? `${recipe.trialDays} dni` : '–'}
                      </TableCell>
                      <TableCell className="text-right tabular-nums">
                        {formatMoney(priceOf.get(recipe.id)?.costPerKg ?? null)}
                        {(priceOf.get(recipe.id)?.missingPriceCount ?? 0) > 0 && (
                          <span className="mt-0.5 block text-xs text-amber-800 dark:text-amber-300">
                            bez ceny: {priceOf.get(recipe.id)?.missingPriceCount}
                          </span>
                        )}
                      </TableCell>
                      <TableCell className="text-right font-semibold tabular-nums">
                        {priceOf.has(recipe.id) ? (
                          <>
                            {formatMoney(priceOf.get(recipe.id)?.salePrice ?? null)}
                            {priceOf.get(recipe.id)?.product?.salePrice != null && (
                              <span className="mt-0.5 block text-xs font-normal text-muted-foreground">
                                na półce {formatMoney(priceOf.get(recipe.id)?.product?.salePrice ?? null)}
                              </span>
                            )}
                          </>
                        ) : (
                          <span
                            className="text-xs font-normal text-muted-foreground"
                            title="Przypnij wyrób do artykułu"
                          >
                            bez artykułu
                          </span>
                        )}
                      </TableCell>
                    </TableRow>
                  ))
                )}
              </TableBody>
            </Table>
          </div>
        </>
      )}

      <Dialog open={importOpen} onOpenChange={setImportOpen}>
        <DialogContent className="gap-4 p-6 sm:max-w-xl">
          <DialogHeader>
            <DialogTitle className="text-lg">Wczytaj wyroby z pliku HACCP</DialogTitle>
            <DialogDescription>
              Wyroby, które już są na liście, zostają bez zmian. Dochodzą tylko nowe nazwy.
            </DialogDescription>
          </DialogHeader>
          <ImportPanel storeId={store.id} onDone={() => setImportOpen(false)} />
        </DialogContent>
      </Dialog>

      <LinkArticleDialog storeId={store.id} target={linkTarget} onClose={() => setLinkTarget(null)} />
    </div>
  )
}

function EmptyState({ storeId, canEdit, onCreate }: { storeId: string; canEdit: boolean; onCreate: () => void }) {
  return (
    <div className="space-y-4">
      <div>
        <h2 className="text-base font-semibold">Nie ma jeszcze wyrobów</h2>
        <p className="mt-0.5 max-w-2xl text-sm text-muted-foreground">
          Wczytaj plik E-haccp: z arkusza „PROPORCJE ASORTYMENT” trafią tu wszystkie wyroby z parametrami i składem.
          Potem przypiszesz wyroby i składniki do artykułów z kartoteki i poprawisz skład.
        </p>
      </div>
      {canEdit ? (
        <>
          <ImportPanel storeId={storeId} />
          <Button variant="outline" onClick={onCreate}>
            <PlusIcon />
            Albo dodaj wyrób ręcznie
          </Button>
        </>
      ) : (
        <p className="text-sm text-muted-foreground">Wyroby dodaje osoba z prawem zmiany w rzeźni.</p>
      )}
    </div>
  )
}

function ImportPanel({ storeId, onDone }: { storeId: string; onDone?: () => void }) {
  const { importFile, undoImport } = useRecipeMutations(storeId)
  const [file, setFile] = useState<File>()

  return (
    <div className="space-y-3">
      <FileDropZone
        accept={['.xlsm', '.xlsx']}
        pendingFile={importFile.isPending ? file : undefined}
        title="Przeciągnij plik E-haccp albo kliknij"
        hint=".xlsm albo .xlsx z arkuszem „PROPORCJE ASORTYMENT”"
        onReject={(name) => toast.error(`${name}: obsługujemy pliki .xlsm i .xlsx`)}
        onFile={(chosen) => {
          setFile(chosen)
          importFile.mutate(chosen, {
            onSuccess: (result) => {
              onDone?.()
              const parts = [`Nowe wyroby: ${result.created}`, `składniki w nich: ${result.itemCount}`]
              if (result.skipped > 0) parts.push(`już były: ${result.skipped}`)
              if (result.anomalyRecipes > 0) parts.push(`do sprawdzenia ilości: ${result.anomalyRecipes} wyrobów`)
              toast.success(result.created > 0 ? 'Wczytano wyroby' : 'Nie było nowych wyrobów', {
                description: [parts.join(', '), ...result.warnings].join('. '),
                duration: result.warnings.length > 0 ? 12_000 : undefined,
                action:
                  result.recipeIds.length > 0
                    ? {
                        label: 'Cofnij',
                        onClick: () =>
                          undoImport.mutate(result.recipeIds, {
                            onError: (failure) =>
                              toast.error(failure instanceof ApiError ? failure.message : 'Nie udało się cofnąć'),
                          }),
                      }
                    : undefined,
              })
            },
          })
        }}
      />
      {importFile.error && <ImportError error={importFile.error} />}
    </div>
  )
}

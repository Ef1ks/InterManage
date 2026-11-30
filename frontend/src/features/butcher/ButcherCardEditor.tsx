import { useEffect, useMemo, useRef, useState, type KeyboardEvent } from 'react'
import { ScanBarcodeIcon, Trash2Icon, XIcon } from 'lucide-react'
import { useBlocker, useNavigate, useParams } from 'react-router'
import { toast } from 'sonner'

import { BackLink } from '@/components/BackLink'
import { DateField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useCan } from '@/features/auth/api'
import {
  butcherPaths,
  recipeCode,
  registerPdfPath,
  transfersPdfPath,
  useButcherCard,
  useButcherCardMutations,
  type ButcherCardForm,
} from '@/features/butcher/api'
import { PdfButtons } from '@/features/deli-production/PdfButtons'
import { useRecipes } from '@/features/deli-recipes/api'
import { formatNumber, matchesText, parseNumber, toField } from '@/features/deli-recipes/format'
import { ApiError, printFile } from '@/lib/api'
import { formatShortDate, todayIso } from '@/lib/dates'
import type { ButcherCard, ButcherCardLine, RecipeSummary, StoreSummary } from '@/lib/types'
import { cn } from '@/lib/utils'

type Row = {
  key: string
  recipeId: string
  name: string
  code: string
  quantity: string
  chamber: string
  core: string
}

const cellInput =
  'h-9 w-full rounded-md border border-input bg-background px-2.5 text-right tabular-nums outline-none transition-[border-color,box-shadow] duration-150 focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/30 aria-invalid:border-destructive dark:bg-input/30'

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/** Nowa karta albo zapisana. */
export function ButcherCardEditor({ store }: { store: StoreSummary }) {
  const { cardId } = useParams()
  const { data: card, isPending, isError } = useButcherCard(store.id, cardId)
  if (cardId && isPending) return <LoadingPanel className="mt-10 h-96 rounded-xl" />
  if (cardId && (isError || !card)) {
    return <FullPageMessage title="Nie znaleziono karty" description="Karta nie istnieje w tym sklepie." inline />
  }
  return <CardForm key={card ? `${card.id}:${card.updatedAt}` : 'new'} store={store} card={card ?? null} />
}

function rowsOf(card: ButcherCard | null, recipes: Map<string, RecipeSummary>): Row[] {
  return (card?.lines ?? []).map((line) => ({
    key: line.id,
    recipeId: line.recipeId,
    name: line.name,
    code: recipes.get(line.recipeId) ? recipeCode(recipes.get(line.recipeId)!.cardCode) : '',
    quantity: toField(line.productQuantity),
    chamber: toField(line.chamberTemperature),
    core: toField(line.coreTemperature),
  }))
}

const snapshot = (date: string, rows: Row[]) =>
  JSON.stringify([date, rows.map((row) => [row.recipeId, row.quantity.trim(), row.chamber.trim(), row.core.trim()])])

/** Wyrób po zeskanowanym kodzie: W i numer z formularza albo EAN przypiętego artykułu. */
function findByCode(recipes: RecipeSummary[], scanned: string) {
  const code = scanned.trim().toUpperCase()
  const formCode = /^W0*(\d+)$/.exec(code)
  if (formCode) return recipes.find((recipe) => recipe.cardCode === Number(formCode[1])) ?? null
  const plain = code.replace(/^0+/, '')
  return (
    recipes.find(
      (recipe) =>
        recipe.article &&
        (recipe.article.ean?.replace(/^0+/, '') === plain || recipe.article.itm8.replace(/^0+/, '') === plain),
    ) ?? null
  )
}

function CardForm({ store, card }: { store: StoreSummary; card: ButcherCard | null }) {
  const canEdit = useCan('BUTCHER_PRODUCTION', 'EDIT')
  const navigate = useNavigate()
  const { data: recipeList, isPending: recipesPending } = useRecipes(store.id)
  const { save, remove, restore } = useButcherCardMutations(store.id)
  const recipes = useMemo(() => recipeList ?? [], [recipeList])
  const byId = useMemo(() => new Map(recipes.map((recipe) => [recipe.id, recipe])), [recipes])

  const [date, setDate] = useState(card?.productionDate ?? todayIso())
  const [rows, setRows] = useState<Row[]>(() => rowsOf(card, byId))
  const [initial] = useState(() => snapshot(card?.productionDate ?? todayIso(), rowsOf(card, new Map())))
  const [query, setQuery] = useState('')
  const [invalid, setInvalid] = useState<Set<string>>(new Set())
  const [flashKey, setFlashKey] = useState<string | null>(null)
  const scanInput = useRef<HTMLInputElement>(null)
  const quantityInputs = useRef(new Map<string, HTMLInputElement>())
  const leaving = useRef(false)

  const readOnly = !canEdit || card?.deletedAt != null
  const dirty = !readOnly && snapshot(date, rows) !== initial && (card != null || rows.length > 0)
  const blocker = useBlocker(
    ({ currentLocation, nextLocation }) =>
      dirty && !leaving.current && currentLocation.pathname !== nextLocation.pathname,
  )
  useEffect(() => {
    if (!dirty) return
    const warn = (event: BeforeUnloadEvent) => event.preventDefault()
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [dirty])
  useEffect(() => {
    if (!flashKey) return
    const timer = window.setTimeout(() => setFlashKey(null), 900)
    return () => window.clearTimeout(timer)
  }, [flashKey])

  const suggestions = useMemo(() => {
    const text = query.trim()
    if (text.length < 2 || /^[Ww]?\d+$/.test(text)) return []
    return recipes.filter((recipe) => matchesText(recipe.name, text)).slice(0, 8)
  }, [recipes, query])

  const add = (recipe: RecipeSummary, force = false) => {
    const existing = rows.find((row) => row.recipeId === recipe.id)
    if (existing && !force) {
      setFlashKey(existing.key)
      toast.info(`${recipe.name} już jest na karcie`, {
        action: { label: 'Dodaj drugi raz', onClick: () => add(recipe, true) },
      })
      return
    }
    const row: Row = {
      key: crypto.randomUUID(),
      recipeId: recipe.id,
      name: recipe.name,
      code: recipeCode(recipe.cardCode),
      quantity: '',
      chamber: toField(recipe.chamberTemperature),
      core: toField(recipe.coreTemperature),
    }
    setRows((current) => [...current, row])
    setFlashKey(row.key)
  }

  const onScan = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key !== 'Enter') return
    event.preventDefault()
    const text = query.trim()
    if (text === '') {
      const target = rows.find((row) => row.quantity.trim() === '') ?? rows[0]
      if (target) quantityInputs.current.get(target.key)?.focus()
      return
    }
    const recipe = findByCode(recipes, text) ?? suggestions[0]
    if (!recipe) {
      toast.error(`Nie ma wyrobu „${text}”`, { description: 'Dodaj go w Recepturach albo wyszukaj po nazwie.' })
      return
    }
    add(recipe)
    setQuery('')
  }

  const update = (key: string, patch: Partial<Row>) => {
    setRows((current) => current.map((row) => (row.key === key ? { ...row, ...patch } : row)))
    if (invalid.has(key)) {
      setInvalid((current) => {
        const copy = new Set(current)
        copy.delete(key)
        return copy
      })
    }
  }

  const removeRow = (row: Row) => {
    const index = rows.indexOf(row)
    setRows((current) => current.filter((item) => item.key !== row.key))
    toast(`Usunięto ${row.name} z karty`, {
      action: {
        label: 'Przywróć',
        onClick: () => setRows((current) => [...current.slice(0, index), row, ...current.slice(index)]),
      },
    })
  }

  const moveDown = (event: KeyboardEvent<HTMLInputElement>, index: number) => {
    if (event.key !== 'Enter') return
    event.preventDefault()
    const next = rows[index + (event.shiftKey ? -1 : 1)]
    if (next) {
      const input = quantityInputs.current.get(next.key)
      input?.focus()
      input?.select()
    } else if (!event.shiftKey) {
      scanInput.current?.focus()
    }
  }

  const submit = () => {
    const wrong = new Set(
      rows
        .filter((row) => {
          const quantity = parseNumber(row.quantity)
          return (
            quantity == null ||
            quantity <= 0 ||
            parseNumber(row.chamber) === undefined ||
            parseNumber(row.core) === undefined
          )
        })
        .map((row) => row.key),
    )
    setInvalid(wrong)
    if (rows.length === 0) {
      toast.error('Karta nie ma wyrobów. Zeskanuj kody z formularza.')
      scanInput.current?.focus()
      return
    }
    if (wrong.size > 0) {
      toast.error(`Uzupełnij ilość gotowego wyrobu (${wrong.size})`)
      const first = rows.find((row) => wrong.has(row.key))
      if (first) quantityInputs.current.get(first.key)?.focus()
      return
    }
    const form: ButcherCardForm = {
      productionDate: date,
      lines: rows.map((row) => ({
        recipeId: row.recipeId,
        quantity: parseNumber(row.quantity)!,
        chamberTemperature: parseNumber(row.chamber) ?? null,
        coreTemperature: parseNumber(row.core) ?? null,
      })),
    }
    save.mutate(
      { id: card?.id, form },
      {
        onSuccess: (saved) => {
          toast.success('Zapisano kartę HACCP', {
            description:
              saved.missingBatches > 0 ? `Bez numeru partii: ${saved.missingBatches} pozycji rozchodu` : undefined,
            action: {
              label: 'Drukuj rejestr',
              onClick: () =>
                printFile(registerPdfPath(store.id, saved.id)).catch((error) =>
                  toast.error(errorMessage(error, 'Nie udało się wydrukować')),
                ),
            },
          })
          leaving.current = true
          navigate(butcherPaths.card(saved.id), { replace: true })
        },
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się zapisać karty')),
      },
    )
  }

  const deleteCard = () => {
    if (!card) return
    remove.mutate(card.id, {
      onSuccess: () => {
        leaving.current = true
        navigate(butcherPaths.cards)
        toast.success('Usunięto kartę', { action: { label: 'Przywróć', onClick: () => restore.mutate(card.id) } })
      },
      onError: (error) => toast.error(errorMessage(error, 'Nie udało się usunąć karty')),
    })
  }

  return (
    <div className="space-y-6 pb-24">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div className="min-w-0">
          <BackLink to={butcherPaths.cards}>Karty HACCP</BackLink>
          <h1 className="mt-2 text-2xl font-semibold tracking-tight text-balance">
            {card ? `Karta HACCP · ${formatShortDate(card.productionDate)}` : 'Nowa karta HACCP'}
          </h1>
          {card?.createdBy && <p className="mt-1 text-sm text-muted-foreground">zapisał(a) {card.createdBy}</p>}
        </div>
        {card && !card.deletedAt && (
          <div className="flex flex-wrap gap-2">
            <PdfButtons
              path={registerPdfPath(store.id, card.id)}
              fileName={`rejestr-produkcji-${card.productionDate}.pdf`}
              printLabel="Drukuj rejestr"
            />
            <PdfButtons
              path={transfersPdfPath(store.id, card.id)}
              fileName={`przekazanie-${card.productionDate}.pdf`}
              printLabel="Drukuj przekazanie"
            />
            {canEdit && (
              <Button variant="outline" onClick={deleteCard} loading={remove.isPending}>
                <Trash2Icon />
                Usuń kartę
              </Button>
            )}
          </div>
        )}
      </div>

      {card?.deletedAt && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-amber-300 bg-amber-100 px-4 py-3 text-sm text-amber-950 dark:border-amber-500/40 dark:bg-amber-950/60 dark:text-amber-100">
          <span>Ta karta jest usunięta.</span>
          {canEdit && (
            <Button
              variant="outline"
              loading={restore.isPending}
              onClick={() =>
                restore.mutate(card.id, {
                  onSuccess: () => toast.success('Przywrócono kartę'),
                  onError: (error) => toast.error(errorMessage(error, 'Nie udało się przywrócić karty')),
                })
              }
            >
              Przywróć
            </Button>
          )}
        </div>
      )}

      <section className="space-y-4 rounded-xl border bg-card p-5">
        <div className="grid gap-3 sm:grid-cols-[16rem_minmax(0,1fr)]">
          {readOnly ? (
            <p className="flex h-12 items-center rounded-xl border bg-muted/40 px-4 text-sm">
              Data produkcji: <span className="ml-1.5 font-medium tabular-nums">{formatShortDate(date)}</span>
            </p>
          ) : (
            <DateField label="Data produkcji" value={date} onChange={setDate} />
          )}
          {!readOnly && (
            <div className="relative">
              <ScanBarcodeIcon
                aria-hidden
                className="pointer-events-none absolute top-1/2 left-3.5 size-5 -translate-y-1/2 text-muted-foreground"
              />
              <input
                ref={scanInput}
                autoFocus={!card}
                value={query}
                onChange={(event) => setQuery(event.target.value)}
                onKeyDown={onScan}
                placeholder={recipesPending ? 'Wczytuję wyroby…' : 'Zeskanuj kod z formularza albo wpisz nazwę wyrobu'}
                aria-label="Kod albo nazwa wyrobu"
                className="h-12 w-full rounded-xl border border-input bg-background pr-4 pl-11 text-base outline-none transition-[border-color,box-shadow] duration-150 focus:border-ring focus:ring-3 focus:ring-ring/30 dark:bg-input/30"
              />
              {suggestions.length > 0 && (
                <ul className="glass-float absolute top-full right-0 left-0 z-20 mt-1 overflow-hidden rounded-xl">
                  {suggestions.map((recipe) => (
                    <li key={recipe.id}>
                      <button
                        type="button"
                        onClick={() => {
                          add(recipe)
                          setQuery('')
                          scanInput.current?.focus()
                        }}
                        className="flex w-full items-center justify-between gap-3 px-4 py-2 text-left text-sm hover:bg-muted"
                      >
                        <span className="truncate">{recipe.name}</span>
                        <span className="shrink-0 text-xs text-muted-foreground tabular-nums">
                          {recipeCode(recipe.cardCode)}
                        </span>
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          )}
        </div>

        {rows.length === 0 ? (
          <p className="rounded-lg border border-dashed px-4 py-8 text-center text-sm text-muted-foreground">
            Zeskanuj kody wyrobów zaznaczonych na formularzu.
          </p>
        ) : (
          <div className="overflow-x-auto rounded-lg border">
            <table className="w-full text-sm">
              <thead className="bg-muted/60 text-xs text-muted-foreground">
                <tr>
                  <th className="w-10 px-3 py-2 text-right font-medium">Lp.</th>
                  <th className="px-3 py-2 text-left font-medium">Wyrób</th>
                  <th className="w-32 px-3 py-2 text-right font-medium">Gotowy wyrób (kg)</th>
                  <th className="w-28 px-3 py-2 text-right font-medium">Komora °C</th>
                  <th className="w-28 px-3 py-2 text-right font-medium">Baton °C</th>
                  {!readOnly && <th className="w-12" />}
                </tr>
              </thead>
              <tbody className="divide-y">
                {rows.map((row, index) => (
                  <tr
                    key={row.key}
                    className={cn(
                      'transition-colors duration-300',
                      flashKey === row.key && 'bg-sky-100 dark:bg-sky-950/60',
                    )}
                  >
                    <td className="px-3 py-2 text-right text-xs text-muted-foreground tabular-nums">{index + 1}.</td>
                    <td className="px-3 py-2">
                      <span className="block font-medium">{row.name}</span>
                      <span className="text-xs text-muted-foreground tabular-nums">
                        {byId.has(row.recipeId) ? recipeCode(byId.get(row.recipeId)!.cardCode) : row.code}
                      </span>
                    </td>
                    <td className="px-3 py-1.5">
                      <input
                        ref={(element) => {
                          if (element) quantityInputs.current.set(row.key, element)
                          else quantityInputs.current.delete(row.key)
                        }}
                        inputMode="decimal"
                        aria-label={`Ilość gotowego wyrobu: ${row.name}`}
                        aria-invalid={invalid.has(row.key) || undefined}
                        value={row.quantity}
                        disabled={readOnly}
                        onChange={(event) => update(row.key, { quantity: event.target.value })}
                        onKeyDown={(event) => moveDown(event, index)}
                        className={cellInput}
                      />
                    </td>
                    <td className="px-3 py-1.5">
                      <input
                        inputMode="decimal"
                        aria-label={`Temperatura komory: ${row.name}`}
                        value={row.chamber}
                        disabled={readOnly}
                        onChange={(event) => update(row.key, { chamber: event.target.value })}
                        className={cellInput}
                      />
                    </td>
                    <td className="px-3 py-1.5">
                      <input
                        inputMode="decimal"
                        aria-label={`Temperatura batonu: ${row.name}`}
                        value={row.core}
                        disabled={readOnly}
                        onChange={(event) => update(row.key, { core: event.target.value })}
                        className={cellInput}
                      />
                    </td>
                    {!readOnly && (
                      <td className="px-2 py-1.5">
                        <Button
                          variant="ghost"
                          size="icon"
                          aria-label={`Usuń ${row.name}`}
                          onClick={() => removeRow(row)}
                        >
                          <XIcon />
                        </Button>
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      {card && card.lines.length > 0 && (
        <section className="space-y-3">
          <div className="flex flex-wrap items-baseline justify-between gap-3">
            <h2 className="text-base font-semibold">Rozchód surowca i przypraw</h2>
            {dirty && (
              <p className="text-sm text-amber-800 dark:text-amber-300">
                Zmiany nie są jeszcze zapisane: rozchód przeliczy się po zapisie.
              </p>
            )}
          </div>
          {card.missingBatches > 0 && (
            <p className="rounded-lg bg-red-200 px-3.5 py-2.5 text-sm text-red-950 dark:bg-red-900 dark:text-red-50">
              {card.missingBatches} pozycji nie ma numeru partii: składnik nie jest przypięty do artykułu w Recepturach
              albo nie było jego przyjęcia do dnia produkcji. Uzupełnij i zapisz kartę ponownie.
            </p>
          )}
          <div className="grid gap-3 lg:grid-cols-2">
            {card.lines.map((line) => (
              <LineUsage key={line.id} line={line} />
            ))}
          </div>
        </section>
      )}

      {!readOnly && (
        <div className="sticky bottom-4 z-10 flex justify-end">
          <div className="glass-float flex items-center gap-3 rounded-2xl p-2 pl-4">
            <span className="text-sm text-muted-foreground">
              {dirty ? 'Niezapisane zmiany' : card ? 'Wszystko zapisane' : `Wyroby: ${rows.length}`}
            </span>
            <Button size="xl" onClick={submit} loading={save.isPending} disabled={card != null && !dirty}>
              {card ? 'Zapisz zmiany' : 'Zapisz kartę'}
            </Button>
          </div>
        </div>
      )}

      <Dialog open={blocker.state === 'blocked'} onOpenChange={(open) => !open && blocker.reset?.()}>
        <DialogContent className="gap-4 p-6 sm:max-w-md">
          <DialogHeader>
            <DialogTitle className="text-lg">Wyjść bez zapisu?</DialogTitle>
            <DialogDescription>Zmiany na karcie nie zostały zapisane.</DialogDescription>
          </DialogHeader>
          <div className="flex justify-end gap-2">
            <Button variant="outline" onClick={() => blocker.reset?.()}>
              Zostań
            </Button>
            <Button variant="destructive" onClick={() => blocker.proceed?.()}>
              Wyjdź bez zapisu
            </Button>
          </div>
        </DialogContent>
      </Dialog>
    </div>
  )
}

/** Wyrób z rozchodem: mięso i przyprawy z ilością i numerem partii. */
function LineUsage({ line }: { line: ButcherCardLine }) {
  return (
    <article className="rounded-xl border bg-card p-4">
      <div className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1">
        <h3 className="font-semibold">{line.name}</h3>
        <span className="text-sm tabular-nums">{formatNumber(line.productQuantity)} kg gotowego</span>
      </div>
      <p className="mt-0.5 text-xs text-muted-foreground tabular-nums">
        partia {line.productionBatch}
        {line.expiryDate && ` · spożyć do ${formatShortDate(line.expiryDate)}`}
        {` · mięso ${formatNumber(line.meatQuantity)} kg`}
      </p>
      <ul className="mt-3 divide-y text-sm">
        {line.items.map((item) => (
          <li key={item.id} className="flex items-center gap-3 py-1.5">
            <span className="min-w-0 flex-1">
              <span className={cn('block truncate', item.meat && 'font-medium')}>{item.name}</span>
              {item.productName && (
                <span className="block truncate text-xs text-muted-foreground">{item.productName}</span>
              )}
            </span>
            <span className="shrink-0 tabular-nums">
              {formatNumber(item.quantity)} {item.unit}
            </span>
            {item.batchNumber ? (
              <span className="w-32 shrink-0 text-right text-xs tabular-nums">{item.batchNumber}</span>
            ) : (
              <span className="w-32 shrink-0 text-right">
                <span className="rounded-md bg-red-200 px-1.5 py-0.5 text-xs font-medium text-red-950 dark:bg-red-900 dark:text-red-50">
                  brak partii
                </span>
              </span>
            )}
          </li>
        ))}
      </ul>
    </article>
  )
}

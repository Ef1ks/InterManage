import { useEffect, useMemo, useRef, useState, type ChangeEvent } from 'react'
import { useBlocker, useNavigate, useParams } from 'react-router'
import { CircleAlertIcon, PencilIcon, PlusIcon, Trash2Icon, TriangleAlertIcon, XIcon } from 'lucide-react'
import { toast } from 'sonner'

import { BackLink } from '@/components/BackLink'
import { FormAlert, SegmentedField, SwitchField, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { useCan } from '@/features/auth/api'
import { recipeCode } from '@/features/butcher/api'
import {
  cleanName,
  hoursField,
  laborCost,
  parseLaborHours,
  parseLaborRate,
  rememberedLaborRate,
  rememberLaborRate,
} from '@/features/deli-prices/calculator-helpers'
import { LaborFields, NumberInput, PriceLabel, ProductPanel } from '@/features/deli-prices/calculator-parts'
import {
  DEFAULT_MARKUP_PERCENT,
  DEFAULT_VAT_RATE,
  formatMoney,
  formatQuantity,
  parseMarkup,
  parsePrice,
  salePrice,
  toInputValue,
  VAT_RATES,
} from '@/features/deli-prices/format'
import {
  recipePaths,
  useRecipe,
  useRecipeIngredients,
  useRecipeLinks,
  useRecipeMutations,
  type RecipeForm,
} from '@/features/deli-recipes/api'
import { ArticleCell } from '@/features/deli-recipes/ArticleCell'
import { anomalyOf, formatNumber, nameKey, parseNumber, toField } from '@/features/deli-recipes/format'
import { LinkArticleDialog, type LinkTarget } from '@/features/deli-recipes/LinkArticleDialog'
import { useSalesNomenclatures } from '@/features/sales/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError } from '@/lib/api'
import type { PriceProduct, Recipe, RecipeArticle, RecipeUnit, StoreSummary } from '@/lib/types'
import { cn } from '@/lib/utils'
import { isSwitchingWindow } from '@/lib/window-switch'

const UNITS: { value: RecipeUnit; label: string }[] = [
  { value: 'kg', label: 'kg' },
  { value: 'g', label: 'g' },
  { value: 'l', label: 'l' },
  { value: 'ml', label: 'ml' },
  { value: 'szt', label: 'szt.' },
]

const VAT_OPTIONS = VAT_RATES.map((rate) => ({ value: String(rate), label: `${rate}%` }))
const MARKUP_OPTIONS = [
  { value: 'STANDARD', label: `Standardowa ${DEFAULT_MARKUP_PERCENT}%` },
  { value: 'TARGET', label: 'Docelowa' },
]

type Row = { key: number; name: string; quantity: string; unit: RecipeUnit }

type Fields = {
  name: string
  batchYield: string
  chamberTemperature: string
  coreTemperature: string
  mercalysFactor: string
  trialDays: string
  onForm: boolean
  vatRate: number
  ownMarkup: boolean
  targetMarkup: string
  manualPrice: string
  laborHours: string
  laborRate: string
}

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/** Wyrób: nowy (bez {@code :id}) albo zapisany, po wczytaniu. */
export function RecipeEditor({ store }: { store: StoreSummary }) {
  const { recipeId } = useParams()
  const { data, isPending, isError } = useRecipe(store.id, recipeId)
  if (recipeId && isError) {
    return (
      <>
        <BackLink to={recipePaths.list}>Receptury wędzarni</BackLink>
        <p className="py-10 text-center text-sm text-muted-foreground">Nie udało się wczytać wyrobu.</p>
      </>
    )
  }
  if (recipeId && (isPending || !data)) {
    return <LoadingPanel className="mt-10 h-96 rounded-xl" />
  }
  return <Editor key={data?.id ?? 'new'} store={store} recipe={data} />
}

let nextKey = 1

function rowsOf(recipe: Recipe | undefined): Row[] {
  return (recipe?.items ?? []).map((item) => ({
    key: nextKey++,
    name: item.name,
    quantity: toField(item.quantity),
    unit: item.unit,
  }))
}

function fieldsOf(recipe: Recipe | undefined, storeId: string): Fields {
  return {
    name: recipe?.name ?? '',
    batchYield: toField(recipe?.batchYield ?? null),
    chamberTemperature: toField(recipe?.chamberTemperature ?? null),
    coreTemperature: toField(recipe?.coreTemperature ?? null),
    mercalysFactor: toField(recipe?.mercalysFactor ?? null),
    trialDays: recipe?.trialDays != null ? String(recipe.trialDays) : '',
    onForm: recipe?.onForm ?? true,
    vatRate: recipe?.vatRate ?? DEFAULT_VAT_RATE,
    ownMarkup: recipe?.targetMarkup != null,
    targetMarkup: toInputValue(recipe?.targetMarkup),
    manualPrice: toInputValue(recipe?.manualPrice),
    laborHours: hoursField(recipe?.laborMinutes),
    laborRate: recipe ? toInputValue(recipe.laborRate) : rememberedLaborRate(storeId),
  }
}

const snapshot = (fields: Fields, rows: Row[]) =>
  JSON.stringify([
    { ...fields, targetMarkup: fields.ownMarkup ? fields.targetMarkup.trim() : '' },
    rows.map(({ name, quantity, unit }) => [name.trim(), quantity.trim(), unit]),
  ])

/** Jednostka ceny artykułu (kg, l, szt.) z jednostki kartoteki ("kg", "L", "szt."). */
const costBase = (unit: string) => unit.toLowerCase().replace('.', '').trim()

/**
 * Ilość składnika w jednostce ceny artykułu jak na serwerze (`RecipeCalculations.costQuantity`): gramy i mililitry
 * przez 1000, kilogramy na sztuki i odwrotnie przez wagę sztuki. Pusta, gdy jednostek nie da się przeliczyć.
 */
function costQuantity(quantity: number, unit: RecipeUnit, price: PriceProduct): number | null {
  const [base, factor] =
    unit === 'g'
      ? ['kg', 0.001]
      : unit === 'ml'
        ? ['l', 0.001]
        : unit === 'kg'
          ? ['kg', 1]
          : unit === 'l'
            ? ['l', 1]
            : ['szt', 1]
  const amount = quantity * factor
  const cost = costBase(price.unit)
  if (cost === base) return amount
  if (cost === 'szt' && base === 'kg' && price.pieceWeight) return amount / price.pieceWeight
  if (cost === 'kg' && base === 'szt' && price.pieceWeight) return amount * price.pieceWeight
  return null
}

/** Jednostka receptury dla artykułu z kartoteki dodanego z panelu. */
const recipeUnitOf = (costUnit: string): RecipeUnit => {
  const base = costBase(costUnit)
  return base === 'kg' ? 'kg' : base === 'l' ? 'l' : 'szt'
}

function Editor({ store, recipe }: { store: StoreSummary; recipe: Recipe | undefined }) {
  const canEdit = useCan('BUTCHER_PRODUCTION', 'EDIT')
  const navigate = useNavigate()
  const { save, remove, restore } = useRecipeMutations(store.id)
  const { link } = useRecipeLinks(store.id)
  const ingredients = useRecipeIngredients(store.id)
  const nomenclatures = useSalesNomenclatures(store.id)
  const nomenclatureNames = useMemo(
    () => new Map((nomenclatures.data ?? []).map((item) => [item.code, cleanName(item.name)])),
    [nomenclatures.data],
  )
  const [fields, setFields] = useState<Fields>(() => fieldsOf(recipe, store.id))
  const [rows, setRows] = useState<Row[]>(() => rowsOf(recipe))
  const [initial, setInitial] = useState(() => snapshot(fieldsOf(recipe, store.id), rowsOf(recipe)))
  const [showErrors, setShowErrors] = useState(false)
  const [editingPrice, setEditingPrice] = useState(false)
  const [linkTarget, setLinkTarget] = useState<LinkTarget | null>(null)
  // Przypięcia zrobione w tym oknie, zanim lista składników przyjdzie od nowa (także nazwy jeszcze niezapisane).
  const [linkOverrides, setLinkOverrides] = useState<Map<string, RecipeArticle | null>>(new Map())
  // Ceny artykułów dodanych z panelu (receptura ich jeszcze nie zna), po id produktu.
  const [addedPrices, setAddedPrices] = useState<Map<string, PriceProduct>>(new Map())
  const leaving = useRef(false)
  // Nowy wiersz dostaje fokus w ilości, gdy jego pole pojawi się w DOM.
  const focusKey = useRef<number | null>(null)

  const dirty = canEdit && snapshot(fields, rows) !== initial
  const blocker = useBlocker(
    ({ currentLocation, nextLocation }) =>
      dirty && !leaving.current && !isSwitchingWindow() && currentLocation.pathname !== nextLocation.pathname,
  )
  useEffect(() => {
    if (!dirty) return
    const warn = (event: BeforeUnloadEvent) => event.preventDefault()
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [dirty])

  const articles = useMemo(() => {
    const map = new Map<string, RecipeArticle | null>()
    for (const ingredient of ingredients.data ?? []) map.set(ingredient.nameKey, ingredient.article)
    for (const item of recipe?.items ?? []) map.set(nameKey(item.name), item.article)
    return map
  }, [ingredients.data, recipe])
  const articleOf = (name: string): RecipeArticle | null => {
    const key = nameKey(name)
    if (linkOverrides.has(key)) return linkOverrides.get(key) ?? null
    if (recipe && key === nameKey(recipe.name)) return recipe.article
    return articles.get(key) ?? null
  }
  // Ceny z receptury (zapamiętane w kalkulacji albo aktualne), a dla dodanych teraz z panelu.
  const prices = useMemo(() => {
    const map = new Map<string, PriceProduct>()
    for (const item of recipe?.items ?? []) if (item.price) map.set(item.price.productId, item.price)
    for (const [id, price] of addedPrices) if (!map.has(id)) map.set(id, price)
    return map
  }, [recipe, addedPrices])
  const knownNames = useMemo(() => (ingredients.data ?? []).map((ingredient) => ingredient.name), [ingredients.data])

  const parsed = {
    batchYield: parseNumber(fields.batchYield),
    chamberTemperature: parseNumber(fields.chamberTemperature),
    coreTemperature: parseNumber(fields.coreTemperature),
    mercalysFactor: parseNumber(fields.mercalysFactor),
    trialDays: parseNumber(fields.trialDays),
  }
  const markupParsed = parseMarkup(fields.targetMarkup, fields.vatRate)
  const manualParsed = parsePrice(fields.manualPrice)
  const hasManualPrice = fields.manualPrice.trim() !== ''
  const laborHoursParsed = parseLaborHours(fields.laborHours)
  const laborRateParsed = parseLaborRate(fields.laborRate)
  const errors = {
    name: fields.name.trim() === '' ? 'Podaj nazwę wyrobu' : undefined,
    batchYield:
      parsed.batchYield === undefined || (parsed.batchYield !== null && parsed.batchYield <= 0)
        ? 'Liczba większa od zera'
        : undefined,
    chamberTemperature: parsed.chamberTemperature === undefined ? 'Wpisz liczbę' : undefined,
    coreTemperature: parsed.coreTemperature === undefined ? 'Wpisz liczbę' : undefined,
    mercalysFactor:
      parsed.mercalysFactor === undefined || (parsed.mercalysFactor !== null && parsed.mercalysFactor <= 0)
        ? 'Liczba większa od zera'
        : undefined,
    trialDays:
      parsed.trialDays === undefined ||
      (parsed.trialDays !== null && (!Number.isInteger(parsed.trialDays) || parsed.trialDays < 0))
        ? 'Liczba dni'
        : undefined,
    markup: fields.ownMarkup ? markupParsed.error : undefined,
    manualPrice: hasManualPrice ? manualParsed.error : undefined,
    labor: laborHoursParsed.error ?? laborRateParsed.error,
  }
  const rowError = (row: Row) => {
    if (row.name.trim() === '') return 'Podaj nazwę'
    const quantity = parseNumber(row.quantity)
    if (quantity === null || quantity === undefined || quantity <= 0) return 'Podaj ilość'
    return undefined
  }
  const invalid = Object.values(errors).some(Boolean) || rows.some((row) => rowError(row))

  const batchYield = parsed.batchYield ?? null
  const anomalyOfRow = (row: Row) =>
    row.name.trim() ? anomalyOf(row.name, parseNumber(row.quantity), row.unit, batchYield) : null
  const anomalyCount = rows.filter((row) => anomalyOfRow(row)).length

  /** Cena i koszt wiersza: artykuł, jego cena i ilość w jednostce ceny. */
  const costOf = (row: Row) => {
    const article = row.name.trim() ? articleOf(row.name) : null
    const price = article ? (prices.get(article.productId) ?? null) : null
    const quantity = parseNumber(row.quantity)
    const inCostUnit = price && quantity && quantity > 0 ? costQuantity(quantity, row.unit, price) : null
    const cost = inCostUnit != null && price?.unitCost != null ? inCostUnit * price.unitCost : null
    return { article, price, inCostUnit, cost }
  }

  const totals = useMemo(() => {
    let total = 0
    let weight = 0
    let unlinked = 0
    let unpriced = 0
    let otherUnit = 0
    for (const row of rows) {
      const quantity = parseNumber(row.quantity)
      if (quantity && quantity > 0) {
        if (row.unit === 'kg' || row.unit === 'l') weight += quantity
        if (row.unit === 'g' || row.unit === 'ml') weight += quantity / 1000
      }
      if (!row.name.trim()) continue
      const { article, price, inCostUnit, cost } = costOf(row)
      if (!article) unlinked++
      else if (!price || price.unitCost == null) unpriced++
      else if (quantity && quantity > 0 && inCostUnit == null) otherUnit++
      if (cost != null) total += cost
    }
    return { total, weight, unlinked, unpriced, otherUnit }
    // costOf zależy od tych samych danych.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rows, prices, linkOverrides, articles, recipe])
  const labor = laborCost(laborHoursParsed.value, laborRateParsed.value) ?? 0
  const costTotal = totals.total + labor
  const costPerKg = batchYield && batchYield > 0 ? costTotal / batchYield : null
  const markupPercent = fields.ownMarkup ? (markupParsed.value ?? DEFAULT_MARKUP_PERCENT) : DEFAULT_MARKUP_PERCENT
  const calculatedPrice = salePrice(costPerKg, markupPercent, fields.vatRate)
  const batchYieldPercent =
    batchYield && totals.weight > 0 ? Math.round((batchYield / totals.weight) * 1000) / 10 : null

  const setField = (field: keyof Fields) => (event: ChangeEvent<HTMLInputElement>) =>
    setFields((current) => ({ ...current, [field]: event.target.value }))
  const set = <K extends keyof Fields>(field: K, value: Fields[K]) =>
    setFields((current) => ({ ...current, [field]: value }))
  const updateRow = (key: number, change: Partial<Row>) =>
    setRows((current) => current.map((row) => (row.key === key ? { ...row, ...change } : row)))
  const addRow = () => {
    const key = nextKey++
    setRows((current) => [...current, { key, name: '', quantity: '', unit: 'kg' }])
    focusKey.current = key
  }

  const recipeArticle = fields.name.trim() ? articleOf(fields.name) : null
  const addedIds = new Set(
    rows.map((row) => (row.name.trim() ? articleOf(row.name)?.productId : undefined)).filter(Boolean) as string[],
  )

  /** Artykuł z panelu: nowy składnik z nazwą artykułu, przypięty od razu (przypięcie działa w każdym wyrobie). */
  const addProduct = (product: PriceProduct) => {
    const name = (product.name ?? `ITM8 ${product.itm8.replace(/^0+/, '')}`).slice(0, 200)
    const key = nextKey++
    setRows((current) => [...current, { key, name, quantity: '', unit: recipeUnitOf(product.unit) }])
    setAddedPrices((current) => new Map(current).set(product.productId, product))
    focusKey.current = key
    const current = articleOf(name)
    if (current?.productId === product.productId) return
    link.mutate(
      { name, itm8: product.itm8 },
      {
        onSuccess: (result) => setLinkOverrides((map) => new Map(map).set(nameKey(name), result.article)),
        onError: (failure) => toast.error(errorMessage(failure, 'Nie udało się przypiąć artykułu')),
      },
    )
  }

  const submit = () => {
    if (invalid) {
      setShowErrors(true)
      return
    }
    const form: RecipeForm = {
      name: fields.name.trim(),
      batchYield: parsed.batchYield ?? null,
      chamberTemperature: parsed.chamberTemperature ?? null,
      coreTemperature: parsed.coreTemperature ?? null,
      mercalysFactor: parsed.mercalysFactor ?? null,
      trialDays: parsed.trialDays ?? null,
      onForm: fields.onForm,
      items: rows.map((row) => ({
        name: row.name.trim(),
        quantity: parseNumber(row.quantity) as number,
        unit: row.unit,
      })),
      vatRate: fields.vatRate,
      targetMarkup: fields.ownMarkup ? (markupParsed.value ?? null) : null,
      manualPrice: hasManualPrice ? (manualParsed.value ?? null) : null,
      laborMinutes: laborHoursParsed.value ?? null,
      laborRate: laborRateParsed.value ?? null,
    }
    save.mutate(
      { id: recipe?.id, form },
      {
        onSuccess: (saved) => {
          rememberLaborRate(store.id, fields.laborRate)
          if (saved.calculationNote) toast.warning(saved.calculationNote)
          if (!recipe) {
            leaving.current = true
            navigate(recipePaths.recipe(saved.id), { replace: true })
            toast.success('Dodano wyrób')
          } else {
            setInitial(snapshot(fields, rows))
            toast.success('Zapisano zmiany')
          }
        },
        onError: (failure) => toast.error(errorMessage(failure, 'Nie udało się zapisać wyrobu')),
      },
    )
  }

  const deleteRecipe = () => {
    if (!recipe) return
    remove.mutate(recipe.id, {
      onSuccess: () => {
        leaving.current = true
        navigate(recipePaths.list)
        toast.success(`Usunięto „${recipe.name}”`, {
          action: {
            label: 'Przywróć',
            onClick: () =>
              restore.mutate(recipe.id, {
                onError: (failure) => toast.error(errorMessage(failure, 'Nie udało się przywrócić')),
              }),
          },
        })
      },
      onError: (failure) => toast.error(errorMessage(failure, 'Nie udało się usunąć wyrobu')),
    })
  }

  const summary = (
    <Card className="gap-3 p-4">
      {showErrors && invalid && <FormAlert>Popraw zaznaczone pola.</FormAlert>}
      <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-3">
        <dl className="flex flex-wrap items-baseline gap-x-6 gap-y-1 tabular-nums">
          <div>
            <dt className="text-xs text-muted-foreground">
              {hasManualPrice ? 'Twoja cena 1 kg' : 'Cena sprzedaży 1 kg'}
            </dt>
            <dd className="flex items-center gap-2">
              {editingPrice ? (
                <NumberInput
                  ref={(element) => element?.focus()}
                  label="Własna cena sprzedaży 1 kg"
                  unit="zł"
                  value={fields.manualPrice}
                  onChange={(value) => set('manualPrice', value)}
                  onBlur={() => setEditingPrice(false)}
                  onEnter={() => setEditingPrice(false)}
                  invalid={errors.manualPrice !== undefined}
                />
              ) : (
                <span className="text-2xl font-semibold tracking-tight">
                  {hasManualPrice ? formatMoney(manualParsed.value) : formatMoney(calculatedPrice)}
                </span>
              )}
              {canEdit && !editingPrice && (
                <Button
                  variant="ghost"
                  size="icon-sm"
                  aria-label={hasManualPrice ? 'Zmień własną cenę' : 'Ustaw własną cenę'}
                  title={hasManualPrice ? 'Zmień własną cenę' : 'Ustaw własną cenę'}
                  onClick={() => {
                    if (!hasManualPrice) set('manualPrice', toInputValue(calculatedPrice))
                    setEditingPrice(true)
                  }}
                >
                  <PencilIcon />
                </Button>
              )}
            </dd>
          </div>
          {hasManualPrice && (
            <div>
              <dt className="text-xs text-muted-foreground">Wyliczona</dt>
              <dd className="flex items-center gap-2 font-medium">
                {formatMoney(calculatedPrice)}
                {canEdit && (
                  <Button
                    variant="link"
                    className="h-auto p-0 text-xs"
                    onClick={() => {
                      set('manualPrice', '')
                      setEditingPrice(false)
                    }}
                  >
                    Wróć do wyliczonej
                  </Button>
                )}
              </dd>
            </div>
          )}
          <div>
            <dt className="text-xs text-muted-foreground">Koszt 1 kg</dt>
            <dd className="font-medium">{formatMoney(costPerKg)}</dd>
          </div>
          <div>
            <dt className="text-xs text-muted-foreground">Koszt partii</dt>
            <dd className="font-medium">{formatMoney(costTotal)}</dd>
          </div>
          {labor > 0 && (
            <div title="Czas pracy razy stawka, wliczony w koszt">
              <dt className="text-xs text-muted-foreground">W tym praca</dt>
              <dd className="font-medium">{formatMoney(labor)}</dd>
            </div>
          )}
          {totals.weight > 0 && (
            <div title="Waga składników w kg i l (bez sztuk)">
              <dt className="text-xs text-muted-foreground">Surowce</dt>
              <dd className="font-medium">{formatQuantity(totals.weight)} kg</dd>
            </div>
          )}
          {batchYieldPercent !== null && (
            <div title="Ile gotowego wyrobu wychodzi z wagi surowców">
              <dt className="text-xs text-muted-foreground">Wydajność</dt>
              <dd className="font-medium">{formatQuantity(batchYieldPercent)}%</dd>
            </div>
          )}
          {recipeArticle?.salePrice != null && (
            <div>
              <dt className="text-xs text-muted-foreground">Na półce</dt>
              <dd className="font-medium text-muted-foreground">{formatMoney(recipeArticle.salePrice)}</dd>
            </div>
          )}
        </dl>
        {canEdit && (
          <Button size="xl" onClick={submit} loading={save.isPending} disabled={recipe !== undefined && !dirty}>
            {recipe ? 'Zapisz zmiany' : 'Dodaj wyrób'}
          </Button>
        )}
      </div>
      <p className="text-xs text-muted-foreground">
        {errors.manualPrice ? (
          <span className="text-destructive">Twoja cena: {errors.manualPrice}.</span>
        ) : hasManualPrice ? (
          'Do Kalkulatora cen idzie Twoja cena.'
        ) : (
          `Cena z ${formatQuantity(markupPercent)}% marży${fields.ownMarkup ? ' docelowej' : ''} od sprzedaży brutto (VAT ${fields.vatRate}%) przy koszcie partii / ilość gotowego, zaokrąglona w górę do ,99 zł.`
        )}
      </p>
      {!batchYield && (
        <p className="text-xs text-amber-700 dark:text-amber-400">
          Podaj, ile kg gotowego wyrobu wychodzi z partii, żeby policzyć koszt 1 kg.
        </p>
      )}
      {totals.unlinked > 0 && (
        <p className="flex items-center gap-1.5 text-sm text-amber-700 dark:text-amber-400">
          <CircleAlertIcon aria-hidden className="size-4 shrink-0" />
          {totals.unlinked === 1 ? 'Jeden składnik czeka' : `${totals.unlinked} składniki czekają`} na przypięcie do
          artykułu - koszt jest zaniżony.
        </p>
      )}
      {totals.unpriced > 0 && (
        <p className="flex items-center gap-1.5 text-sm text-amber-700 dark:text-amber-400">
          <CircleAlertIcon aria-hidden className="size-4 shrink-0" />
          {totals.unpriced === 1 ? 'Jeden składnik nie ma' : `${totals.unpriced} składniki nie mają`} ceny (albo cena
          pojawi się po zapisie).
        </p>
      )}
      {totals.otherUnit > 0 && (
        <p className="flex items-center gap-1.5 text-sm text-amber-700 dark:text-amber-400">
          <CircleAlertIcon aria-hidden className="size-4 shrink-0" />
          {totals.otherUnit === 1 ? 'Jeden składnik ma' : `${totals.otherUnit} składniki mają`} inną jednostkę niż
          artykuł w kartotece - nie wchodzi do kosztu.
        </p>
      )}
    </Card>
  )

  return (
    <div className="space-y-6 pb-12">
      <BackLink to={recipePaths.list}>Receptury wędzarni</BackLink>
      <PageHeader
        title={recipe ? recipe.name : 'Nowy wyrób'}
        description={
          recipe
            ? [
                recipe.sourceNumber != null ? `Nr ${recipe.sourceNumber} z pliku HACCP` : null,
                `Kod ${recipeCode(recipe.cardCode)}`,
              ]
                .filter(Boolean)
                .join(' · ')
            : undefined
        }
        actions={
          recipe &&
          canEdit && (
            <Button variant="outline" onClick={deleteRecipe} loading={remove.isPending}>
              <Trash2Icon />
              Usuń wyrób
            </Button>
          )
        }
      />

      {recipe?.calculationNote && (
        <p className="flex items-start gap-2 rounded-lg bg-amber-200 px-3.5 py-2.5 text-sm text-amber-950 dark:bg-amber-900 dark:text-amber-50">
          <TriangleAlertIcon className="mt-0.5 size-4 shrink-0" />
          {recipe.calculationNote}
        </p>
      )}

      <div className={cn('grid items-start gap-6', canEdit && 'lg:grid-cols-[minmax(0,1fr)_24rem]')}>
        <div className="grid gap-4">
          <Card className="gap-4 p-5">
            <div className="grid gap-1.5">
              <h2 className="text-sm font-medium">Wyrób</h2>
              <TextField
                label="Nazwa"
                value={fields.name}
                onChange={setField('name')}
                disabled={!canEdit}
                error={showErrors ? errors.name : undefined}
                maxLength={200}
              />
              {fields.name.trim() && (
                <div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm">
                  <ArticleCell
                    article={recipeArticle}
                    canEdit={canEdit}
                    onLink={() => setLinkTarget({ name: fields.name.trim(), kind: 'recipe', article: recipeArticle })}
                  />
                  {recipeArticle && <ArticleStatsButton article={recipeArticle} />}
                  {recipeArticle?.salePrice != null && (
                    <span className="text-xs text-muted-foreground tabular-nums">
                      na półce {formatMoney(recipeArticle.salePrice)}
                    </span>
                  )}
                </div>
              )}
              <p className="text-xs text-muted-foreground">
                {recipe?.calculation
                  ? 'Cena tego wyrobu idzie do eksportu, cen w tabeli wprowadzania danych i pliku cen zakupu (na liście receptur).'
                  : 'Przypnij wyrób do artykułu z kartoteki, żeby jego cena szła do eksportu i pliku cen zakupu.'}
              </p>
            </div>

            <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-6">
              <TextField
                label="Z partii gotowego (kg)"
                inputMode="decimal"
                className="lg:col-span-2"
                value={fields.batchYield}
                onChange={setField('batchYield')}
                disabled={!canEdit}
                error={showErrors ? errors.batchYield : undefined}
              />
              <TextField
                label="Temperatura komory (°C)"
                inputMode="decimal"
                className="lg:col-span-2"
                value={fields.chamberTemperature}
                onChange={setField('chamberTemperature')}
                disabled={!canEdit}
                error={showErrors ? errors.chamberTemperature : undefined}
              />
              <TextField
                label="Temperatura batonu (°C)"
                inputMode="decimal"
                className="lg:col-span-2"
                value={fields.coreTemperature}
                onChange={setField('coreTemperature')}
                disabled={!canEdit}
                error={showErrors ? errors.coreTemperature : undefined}
              />
              <TextField
                label="Współczynnik jak w Mercalys"
                inputMode="decimal"
                className="lg:col-span-3"
                value={fields.mercalysFactor}
                onChange={setField('mercalysFactor')}
                disabled={!canEdit}
                error={showErrors ? errors.mercalysFactor : undefined}
              />
              <TextField
                label="Data z próby (dni)"
                inputMode="numeric"
                className="lg:col-span-3"
                value={fields.trialDays}
                onChange={setField('trialDays')}
                disabled={!canEdit}
                error={showErrors ? errors.trialDays : undefined}
              />
              <SwitchField
                label="Na formularzu karty HACCP"
                description={
                  recipe
                    ? `Kod do zeskanowania: ${recipeCode(recipe.cardCode)}`
                    : 'Kod do zeskanowania dostanie po zapisie.'
                }
                className="sm:col-span-2 lg:col-span-6"
                checked={fields.onForm}
                onCheckedChange={(onForm) => set('onForm', onForm)}
                disabled={!canEdit}
              />
            </div>

            <div className="flex flex-wrap items-center gap-3 text-sm">
              <span className="text-muted-foreground">VAT</span>
              <SegmentedField
                label="Stawka VAT"
                options={VAT_OPTIONS}
                value={String(fields.vatRate)}
                onChange={(value) => canEdit && set('vatRate', Number(value))}
              />
            </div>
            <div className="flex flex-wrap items-center gap-3 text-sm">
              <span className="text-muted-foreground">Marża</span>
              <SegmentedField
                label="Marża"
                options={MARKUP_OPTIONS}
                value={fields.ownMarkup ? 'TARGET' : 'STANDARD'}
                onChange={(value) => canEdit && set('ownMarkup', value === 'TARGET')}
              />
              {fields.ownMarkup && (
                <NumberInput
                  label="Marża docelowa"
                  unit="%"
                  value={fields.targetMarkup}
                  onChange={(value) => set('targetMarkup', value)}
                  invalid={showErrors && errors.markup !== undefined}
                  disabled={!canEdit}
                />
              )}
              {showErrors && errors.markup && <span className="text-destructive">{errors.markup}.</span>}
            </div>
            <LaborFields
              hours={fields.laborHours}
              rate={fields.laborRate}
              onHours={(value) => set('laborHours', value)}
              onRate={(value) => set('laborRate', value)}
              disabled={!canEdit}
              showErrors={showErrors}
            />
          </Card>

          <Card className="gap-0 py-0">
            <div className="flex flex-wrap items-baseline justify-between gap-3 border-b px-4 py-3">
              <div>
                <h2 className="text-base font-semibold">
                  Składniki <span className="font-normal text-muted-foreground tabular-nums">{rows.length}</span>
                </h2>
                <p className="mt-0.5 text-xs text-muted-foreground">
                  Ilości na jedną partię. Przypięcie składnika do artykułu działa w każdym wyrobie z tą nazwą.
                </p>
              </div>
              {totals.weight > 0 && (
                <p className="text-sm text-muted-foreground tabular-nums">
                  Surowce razem: <span className="font-medium text-foreground">{formatNumber(totals.weight)} kg</span>
                </p>
              )}
            </div>

            {anomalyCount > 0 && (
              <p className="mx-4 mt-3 flex items-start gap-2 rounded-lg bg-red-200 px-3.5 py-2.5 text-sm text-red-950 dark:bg-red-900 dark:text-red-50">
                <TriangleAlertIcon className="mt-0.5 size-4 shrink-0" />
                <span>
                  {anomalyCount === 1 ? 'Jedna ilość wygląda' : `${anomalyCount} ilości wyglądają`} na błąd w pliku
                  (zaznaczone niżej). Popraw je i zapisz wyrób.
                </span>
              </p>
            )}

            <datalist id="recipe-ingredient-names">
              {knownNames.map((name) => (
                <option key={name} value={name} />
              ))}
            </datalist>

            {rows.length === 0 ? (
              <p className="px-4 py-10 text-center text-sm text-muted-foreground">
                {canEdit
                  ? 'Wyszukaj składniki w kartotece po prawej i dodaj je do receptury.'
                  : 'Wyrób nie ma jeszcze składników.'}
              </p>
            ) : (
              <ol className="divide-y">
                {rows.map((row, index) => {
                  const error = showErrors ? rowError(row) : undefined
                  const anomaly = anomalyOfRow(row)
                  const { article, price, inCostUnit, cost } = costOf(row)
                  const quantity = parseNumber(row.quantity)
                  return (
                    <li
                      key={row.key}
                      className={cn(
                        'grid grid-cols-[minmax(0,1fr)_auto] items-start gap-x-3 gap-y-2 px-4 py-3 sm:grid-cols-[minmax(0,1fr)_auto_6rem_auto]',
                        anomaly && 'bg-red-100 dark:bg-red-950/60',
                      )}
                    >
                      <div className="min-w-0">
                        <input
                          list="recipe-ingredient-names"
                          aria-label={`Składnik ${index + 1}`}
                          placeholder="Nazwa składnika"
                          value={row.name}
                          disabled={!canEdit}
                          maxLength={200}
                          onChange={(event) => updateRow(row.key, { name: event.target.value })}
                          className={cn(
                            '-ml-2 h-8 w-[calc(100%+0.5rem)] rounded-lg border border-transparent bg-transparent px-2 text-sm font-medium outline-none transition-[border-color,box-shadow] duration-150 placeholder:font-normal placeholder:text-muted-foreground hover:border-input focus:border-ring focus:ring-3 focus:ring-ring/30 disabled:opacity-100 dark:focus:bg-input/30',
                            error === 'Podaj nazwę' && 'border-destructive',
                          )}
                        />
                        {row.name.trim() && (
                          <div className="flex min-w-0 items-center gap-1">
                            <ArticleCell
                              article={article}
                              canEdit={canEdit}
                              onLink={() => setLinkTarget({ name: row.name.trim(), kind: 'ingredient', article })}
                            />
                            {article && <ArticleStatsButton article={article} skipTab />}
                          </div>
                        )}
                        {price && (
                          <div
                            className="text-xs text-muted-foreground tabular-nums"
                            title={
                              price.priceDocumentNumber ? `Przyjęcie towaru ${price.priceDocumentNumber}` : undefined
                            }
                          >
                            <PriceLabel product={price} />
                            {quantity && quantity > 0 && inCostUnit == null && (
                              <span className="ml-1 text-amber-700 dark:text-amber-400">
                                · inna jednostka niż w kartotece ({price.unit})
                              </span>
                            )}
                          </div>
                        )}
                        {anomaly && (
                          <span className="mt-1 flex items-center gap-1 text-xs font-medium text-red-800 dark:text-red-300">
                            <TriangleAlertIcon className="size-3 shrink-0" />
                            {anomaly}
                          </span>
                        )}
                      </div>
                      <div className="flex items-start gap-1.5 justify-self-end">
                        <label
                          className={cn(
                            'flex h-10 w-28 shrink-0 items-center rounded-xl border border-input bg-background pr-1 transition-[border-color,box-shadow] duration-150 focus-within:border-ring focus-within:ring-3 focus-within:ring-ring/30 dark:bg-input/30',
                            (error === 'Podaj ilość' || anomaly) && 'border-destructive',
                            !canEdit && 'opacity-60',
                          )}
                        >
                          <input
                            ref={(element) => {
                              if (element && focusKey.current === row.key) {
                                focusKey.current = null
                                element.focus()
                              }
                            }}
                            aria-label={`Ilość składnika ${index + 1}`}
                            inputMode="decimal"
                            autoComplete="off"
                            placeholder="0"
                            value={row.quantity}
                            disabled={!canEdit}
                            title={anomaly ?? undefined}
                            onChange={(event) => updateRow(row.key, { quantity: event.target.value })}
                            className="h-full w-full min-w-0 bg-transparent pl-3 text-right text-sm font-medium tabular-nums outline-none placeholder:text-muted-foreground/50"
                          />
                        </label>
                        <Select
                          items={UNITS}
                          value={row.unit}
                          onValueChange={(value) => value && updateRow(row.key, { unit: value as RecipeUnit })}
                          disabled={!canEdit}
                        >
                          <SelectTrigger aria-label={`Jednostka składnika ${index + 1}`} className="h-10 w-20 shrink-0">
                            <SelectValue />
                          </SelectTrigger>
                          <SelectContent>
                            {UNITS.map((unit) => (
                              <SelectItem key={unit.value} value={unit.value}>
                                {unit.label}
                              </SelectItem>
                            ))}
                          </SelectContent>
                        </Select>
                      </div>
                      <div className="pt-2.5 text-right text-sm font-medium tabular-nums max-sm:col-start-1 max-sm:row-start-2 max-sm:pt-0 max-sm:text-left">
                        {cost !== null ? formatMoney(cost) : <span className="text-muted-foreground">-</span>}
                      </div>
                      {canEdit && (
                        <Button
                          variant="ghost"
                          size="icon-sm"
                          className="mt-1.5 justify-self-end"
                          aria-label={`Usuń składnik ${index + 1}`}
                          onClick={() => setRows((current) => current.filter((item) => item.key !== row.key))}
                        >
                          <XIcon />
                        </Button>
                      )}
                    </li>
                  )
                })}
              </ol>
            )}

            {canEdit && (
              <div className="border-t px-4 py-3">
                <Button variant="outline" size="sm" onClick={addRow}>
                  <PlusIcon />
                  Składnik bez artykułu
                </Button>
              </div>
            )}
          </Card>

          {!canEdit && summary}
        </div>

        {canEdit && (
          <div className="grid gap-4 lg:sticky lg:top-4">
            <ProductPanel
              storeId={store.id}
              nomenclatures={nomenclatures.data}
              nomenclatureNames={nomenclatureNames}
              addedIds={addedIds}
              onAdd={addProduct}
            />
            {summary}
          </div>
        )}
      </div>

      <LinkArticleDialog
        storeId={store.id}
        target={linkTarget}
        onClose={() => setLinkTarget(null)}
        onChanged={(name, article) => setLinkOverrides((current) => new Map(current).set(nameKey(name), article))}
      />

      <Dialog open={blocker.state === 'blocked'} onOpenChange={(open) => !open && blocker.reset?.()}>
        <DialogContent className="gap-4 p-6 sm:max-w-md">
          <DialogHeader>
            <DialogTitle className="text-lg">Wyjść bez zapisu?</DialogTitle>
            <DialogDescription>Zmiany w wyrobie nie zostały zapisane.</DialogDescription>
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

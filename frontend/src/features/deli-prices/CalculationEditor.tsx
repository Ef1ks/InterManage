import { useEffect, useMemo, useRef, useState } from 'react'
import { CircleAlertIcon, PencilIcon, Trash2Icon, XIcon } from 'lucide-react'
import { Link, useBlocker, useNavigate } from 'react-router'
import { toast } from 'sonner'

import { BackLink } from '@/components/BackLink'
import { FormAlert, SegmentedField, TextField } from '@/components/form'
import { HowTo } from '@/components/HowTo'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { useCan } from '@/features/auth/api'
import { CalculationArticle } from '@/features/deli-prices/CalculationArticle'
import { useDeleteCalculation, useSaveCalculation } from '@/features/deli-prices/api'
import {
  cleanName,
  hoursField,
  laborCost,
  parseLaborHours,
  parseLaborRate,
  rememberedLaborRate,
  rememberLaborRate,
} from '@/features/deli-prices/calculator-helpers'
import {
  LaborFields,
  NomenclatureLabel,
  NumberInput,
  PriceLabel,
  ProductPanel,
} from '@/features/deli-prices/calculator-parts'
import { FinishedProductPicker } from '@/features/deli-prices/FinishedProductPicker'
import { RefreshPricesButton } from '@/features/deli-prices/RefreshPricesButton'
import {
  DEFAULT_MARKUP_PERCENT,
  DEFAULT_VAT_RATE,
  formatDay,
  formatMoney,
  formatQuantity,
  ingredientsWord,
  isPieceUnit,
  isWeightUnit,
  parsePieceWeight,
  parseMarkup,
  parsePrice,
  parseQuantity,
  pricePaths,
  salePrice,
  toInputValue,
  VAT_RATES,
} from '@/features/deli-prices/format'
import { useSalesNomenclatures } from '@/features/sales/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError } from '@/lib/api'
import { recipePaths } from '@/features/deli-recipes/api'
import type { CalculationMode, FinishedProduct, PriceCalculation, PriceProduct } from '@/lib/types'
import { cn } from '@/lib/utils'
import { isSwitchingWindow } from '@/lib/window-switch'

/** {@code pieceWeight}: średnia waga 1 sztuki w kg, tylko dla składników na sztuki (pusty tekst = nieznana). */
type Row = { product: PriceProduct; quantity: string; pieceWeight: string }

type ProductSource = 'CATALOG' | 'NEW'
type SaleUnitChoice = 'KG' | 'PIECE'

/** Wyrób z kartoteki albo nowy, którego jeszcze w niej nie ma (kalkulacja powstaje przed założeniem artykułu). */
const PRODUCT_SOURCES: { value: ProductSource; label: string }[] = [
  { value: 'CATALOG', label: 'Z kartoteki' },
  { value: 'NEW', label: 'Nowy wyrób' },
]

const MODES: { value: CalculationMode; label: string }[] = [
  { value: 'PER_KG', label: 'Skład na 1 kg' },
  { value: 'PER_BATCH', label: 'Skład na cały przepis' },
]

const SALE_UNITS: { value: SaleUnitChoice; label: string }[] = [
  { value: 'KG', label: 'Na wagę' },
  { value: 'PIECE', label: 'Na sztuki' },
]

const VAT_OPTIONS = VAT_RATES.map((rate) => ({ value: String(rate), label: `${rate}%` }))
const MARKUP_OPTIONS = [
  { value: 'STANDARD', label: `Standardowa ${DEFAULT_MARKUP_PERCENT}%` },
  { value: 'TARGET', label: 'Docelowa' },
]

/**
 * Kreator kalkulacji gotowego wyrobu z kartoteki: sposób wpisywania składu, składniki (panel po prawej) z cenami
 * z ostatniej dostawy PZ albo z kartoteki i ich ilości. Koszt 1 kg i cena sprzedaży (marża + VAT, w górę do ,99 zł)
 * przeliczają się na bieżąco tym samym wzorem co na serwerze; zamiast wyliczonej można ustawić własną cenę.
 * Ceny składników zostają takie, jak przy dodaniu, dopóki ktoś nie kliknie "Odśwież ceny".
 */
export function CalculationEditor({
  storeId,
  calculation,
  onCreateArticle,
}: {
  storeId: string
  calculation?: PriceCalculation
  /** Założenie artykułu nowego wyrobu z zapisanej kalkulacji (okno nad kreatorem). */
  onCreateArticle: (calculation: PriceCalculation) => void
}) {
  const canChange = useCan('DELI_PRICES', 'EDIT')
  // Kalkulacja z receptury rzeźni zmienia się w recepturze, tu jest do podglądu (ceny odświeża się jak zwykle).
  const fromRecipe = calculation?.recipeId ?? null
  const canEdit = canChange && !fromRecipe
  const navigate = useNavigate()
  const save = useSaveCalculation(storeId)
  const nomenclatures = useSalesNomenclatures(storeId)
  const nomenclatureNames = useMemo(
    () => new Map((nomenclatures.data ?? []).map((item) => [item.code, cleanName(item.name)])),
    [nomenclatures.data],
  )
  const { remove, restore } = useDeleteCalculation(storeId)

  const [catalogProduct, setProduct] = useState<FinishedProduct | null>(calculation?.product ?? null)
  // Kalkulacja bez wyrobu z kartoteki otwiera się jako nowy wyrób z wpisaną nazwą.
  const [source, setSource] = useState<ProductSource>(calculation && !calculation.product ? 'NEW' : 'CATALOG')
  const [newName, setNewName] = useState(calculation && !calculation.product ? calculation.name : '')
  const product = source === 'CATALOG' ? catalogProduct : null
  const [mode, setMode] = useState<CalculationMode>(calculation?.mode ?? 'PER_KG')
  const [batchYield, setBatchYield] = useState(toInputValue(calculation?.batchYield))
  const [soldBy, setSoldBy] = useState<SaleUnitChoice>(calculation?.pieceCount != null ? 'PIECE' : 'KG')
  const [pieceCount, setPieceCount] = useState(toInputValue(calculation?.pieceCount))
  const byPiece = soldBy === 'PIECE'
  const unitName = byPiece ? '1\u00a0szt.' : '1\u00a0kg'
  const [vatRate, setVatRate] = useState(calculation?.vatRate ?? DEFAULT_VAT_RATE)
  const [ownMarkup, setOwnMarkup] = useState(calculation?.targetMarkup != null)
  const [targetMarkup, setTargetMarkup] = useState(toInputValue(calculation?.targetMarkup))
  // Pusty tekst = cena wyliczona.
  const [manualPrice, setManualPrice] = useState(toInputValue(calculation?.manualPrice))
  const [editingPrice, setEditingPrice] = useState(false)
  const [laborHours, setLaborHours] = useState(hoursField(calculation?.laborMinutes))
  const [laborRate, setLaborRate] = useState(() =>
    calculation ? toInputValue(calculation.laborRate) : rememberedLaborRate(storeId),
  )
  const [rows, setRows] = useState<Row[]>(
    () =>
      calculation?.items.map((item) => ({
        product: item,
        quantity: toInputValue(item.quantity),
        pieceWeight: toInputValue(item.pieceWeight),
      })) ?? [],
  )
  const [submitted, setSubmitted] = useState(false)
  const [formError, setFormError] = useState<string | null>(null)
  // Nowo dodany składnik dostaje fokus w polu ilości, gdy tylko pole się pojawi.
  const focusProductId = useRef<string | null>(null)
  // Po zapisie albo usunięciu przechodzimy dalej bez pytania o niezapisane zmiany.
  const leaving = useRef(false)

  const current = snapshot(
    source === 'CATALOG' ? (product?.productId ?? null) : `new:${newName.trim()}`,
    mode,
    batchYield,
    vatRate,
    ownMarkup ? targetMarkup : '',
    manualPrice,
    rows,
    laborHours,
    laborRate,
    byPiece ? pieceCount : null,
  )
  const [initial] = useState(current)
  const dirty = canEdit && current !== initial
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

  const yieldParsed = parseQuantity(batchYield)
  const totals = useMemo(() => {
    let total = 0
    let weight = 0
    let missing = 0
    // Składniki na sztuki bez wagi sztuki - waga surowców jest bez nich zaniżona.
    let unweighed = 0
    for (const row of rows) {
      const quantity = parseQuantity(row.quantity).value
      if (row.product.unitCost == null) missing++
      if (quantity === undefined) continue
      if (row.product.unitCost != null) total += row.product.unitCost * quantity
      if (isWeightUnit(row.product.unit)) weight += quantity
      if (isPieceUnit(row.product.unit)) {
        const pieceWeight = parsePieceWeight(row.pieceWeight).value
        if (pieceWeight) weight += quantity * pieceWeight
        else unweighed++
      }
    }
    return { total, weight, missing, unweighed }
  }, [rows])
  const laborHoursParsed = parseLaborHours(laborHours)
  const laborRateParsed = parseLaborRate(laborRate)
  const labor = laborCost(laborHoursParsed.value, laborRateParsed.value) ?? 0
  const costTotal = totals.total + labor
  const costPerKg =
    mode === 'PER_KG' ? costTotal : yieldParsed.value !== undefined ? costTotal / yieldParsed.value : null
  const piecesParsed = parseQuantity(pieceCount)
  const productWeight = mode === 'PER_KG' ? 1 : yieldParsed.value
  const averagePiece = byPiece && productWeight && piecesParsed.value ? productWeight / piecesParsed.value : null
  const unitCost = byPiece ? (piecesParsed.value ? costTotal / piecesParsed.value : null) : costPerKg
  const markupParsed = parseMarkup(targetMarkup, vatRate)
  const markupPercent = ownMarkup ? (markupParsed.value ?? DEFAULT_MARKUP_PERCENT) : DEFAULT_MARKUP_PERCENT
  const calculatedPrice = salePrice(unitCost, markupPercent, vatRate)
  // Z 3 kg surowców wychodzi np. 1 kg wyrobu (33%); liczymy tylko, gdy znamy wagę wszystkich składników.
  const batchYieldPercent =
    yieldParsed.value !== undefined && totals.weight > 0 && totals.unweighed === 0
      ? Math.round((yieldParsed.value / totals.weight) * 1000) / 10
      : null
  const manualParsed = parsePrice(manualPrice)
  const hasManualPrice = manualPrice.trim() !== ''

  const addedIds = useMemo(() => new Set(rows.map((row) => row.product.productId)), [rows])
  const add = (ingredient: PriceProduct) => {
    setRows((current) => [
      ...current,
      { product: ingredient, quantity: '', pieceWeight: toInputValue(ingredient.pieceWeight) },
    ])
    focusProductId.current = ingredient.productId
  }
  const updateRow = (productId: string, change: Partial<Row>) =>
    setRows((current) => current.map((row) => (row.product.productId === productId ? { ...row, ...change } : row)))
  const removeRow = (productId: string) =>
    setRows((current) => current.filter((row) => row.product.productId !== productId))

  const productError =
    submitted && source === 'CATALOG' && !product
      ? 'Wybierz wyrób z kartoteki albo, gdy go jeszcze nie ma, „Nowy wyrób”'
      : undefined
  const nameError = submitted && source === 'NEW' && !newName.trim() ? 'Wpisz nazwę nowego wyrobu' : undefined
  const yieldError = submitted && mode === 'PER_BATCH' ? yieldParsed.error : undefined
  const piecesError = submitted && byPiece ? piecesParsed.error : undefined
  const markupError = submitted && ownMarkup ? markupParsed.error : undefined
  const priceError = hasManualPrice && (submitted || !editingPrice) ? manualParsed.error : undefined

  const submit = (after?: (saved: PriceCalculation) => void) => {
    setSubmitted(true)
    setFormError(null)
    const quantities = rows.map((row) => parseQuantity(row.quantity))
    const pieceWeights = rows.map((row) =>
      isPieceUnit(row.product.unit) ? parsePieceWeight(row.pieceWeight) : { value: null },
    )
    if (
      (source === 'CATALOG' ? !product : !newName.trim()) ||
      (mode === 'PER_BATCH' && yieldParsed.error) ||
      (byPiece && piecesParsed.error) ||
      (ownMarkup && markupParsed.error) ||
      (hasManualPrice && manualParsed.error) ||
      quantities.some((q) => q.error) ||
      pieceWeights.some((w) => w.error) ||
      laborHoursParsed.error ||
      laborRateParsed.error
    ) {
      setFormError('Popraw zaznaczone pola.')
      return
    }
    if (rows.length === 0) {
      setFormError('Dodaj co najmniej jeden składnik z kartoteki po prawej.')
      return
    }
    save.mutate(
      {
        id: calculation?.id,
        request: {
          productId: product?.productId ?? null,
          name: source === 'NEW' ? newName.trim() : null,
          mode,
          batchYield: mode === 'PER_BATCH' ? (yieldParsed.value ?? null) : null,
          vatRate,
          targetMarkup: ownMarkup ? (markupParsed.value ?? null) : null,
          manualPrice: hasManualPrice ? (manualParsed.value ?? null) : null,
          items: rows.map((row, index) => ({
            productId: row.product.productId,
            quantity: quantities[index].value!,
            pieceWeight: pieceWeights[index].value ?? null,
          })),
          laborMinutes: laborHoursParsed.value ?? null,
          laborRate: laborRateParsed.value ?? null,
          pieceCount: byPiece ? (piecesParsed.value ?? null) : null,
        },
      },
      {
        onSuccess: (saved) => {
          rememberLaborRate(storeId, laborRate)
          toast.success(calculation ? 'Zapisano kalkulację' : `Utworzono kalkulację ${saved.name}`)
          if (!calculation) {
            leaving.current = true
            navigate(pricePaths.calculation(saved.id), { replace: true })
          }
          after?.(saved)
        },
        onError: (error) => setFormError(error instanceof ApiError ? error.message : 'Nie udało się zapisać'),
      },
    )
  }

  // Artykuł powstaje z zapisanych cen, więc niezapisane zmiany najpierw się zapisują.
  const createArticle = () => (calculation && !dirty ? onCreateArticle(calculation) : submit(onCreateArticle))

  const deleteCalculation = () => {
    if (!calculation) return
    remove.mutate(calculation.id, {
      onSuccess: () => {
        leaving.current = true
        navigate(pricePaths.list)
        toast.success(`Usunięto kalkulację ${calculation.name}`, {
          action: {
            label: 'Przywróć',
            onClick: () =>
              restore.mutate(calculation.id, {
                onError: (error) =>
                  toast.error(error instanceof ApiError ? error.message : 'Nie udało się przywrócić kalkulacji'),
              }),
          },
        })
      },
      onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się usunąć'),
    })
  }

  const summary = (
    <Card className="gap-3 p-4">
      {formError && <FormAlert>{formError}</FormAlert>}
      <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-3">
        <dl className="flex flex-wrap items-baseline gap-x-6 gap-y-1 tabular-nums">
          <div>
            <dt className="text-xs text-muted-foreground">
              {hasManualPrice ? `Twoja cena ${unitName}` : `Cena sprzedaży ${unitName}`}
            </dt>
            <dd className="flex items-center gap-2">
              {editingPrice ? (
                <NumberInput
                  ref={(element) => element?.focus()}
                  label={`Własna cena sprzedaży ${unitName}`}
                  unit="zł"
                  value={manualPrice}
                  onChange={setManualPrice}
                  onBlur={() => setEditingPrice(false)}
                  onEnter={() => setEditingPrice(false)}
                  invalid={hasManualPrice && manualParsed.error !== undefined}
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
                    if (!hasManualPrice) setManualPrice(toInputValue(calculatedPrice))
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
                      setManualPrice('')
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
          {byPiece && (
            <>
              <div>
                <dt className="text-xs text-muted-foreground">Koszt 1 szt.</dt>
                <dd className="font-medium">{formatMoney(unitCost)}</dd>
              </div>
              {averagePiece !== null && (
                <div>
                  <dt className="text-xs text-muted-foreground">Średnia waga 1 szt.</dt>
                  <dd className="font-medium">{pieceWeightText(averagePiece)}</dd>
                </div>
              )}
            </>
          )}
          {mode === 'PER_BATCH' && (
            <div>
              <dt className="text-xs text-muted-foreground">Koszt przepisu</dt>
              <dd className="font-medium">{formatMoney(costTotal)}</dd>
            </div>
          )}
          {labor > 0 && (
            <div title="Czas pracy razy stawka, wliczony w koszt">
              <dt className="text-xs text-muted-foreground">W tym praca</dt>
              <dd className="font-medium">{formatMoney(labor)}</dd>
            </div>
          )}
          {totals.weight > 0 && (
            <div title="Waga składników przed obróbką - gotowego wyrobu wychodzi zwykle mniej">
              <dt className="text-xs text-muted-foreground">Waga surowców</dt>
              <dd className="font-medium">
                {totals.unweighed > 0 && '> '}
                {formatQuantity(totals.weight)} kg
              </dd>
            </div>
          )}
          {mode === 'PER_BATCH' && batchYieldPercent !== null && (
            <div title="Ile gotowego wyrobu wychodzi z wagi surowców">
              <dt className="text-xs text-muted-foreground">Wydajność</dt>
              <dd className="font-medium">{formatQuantity(batchYieldPercent)}%</dd>
            </div>
          )}
          {product?.salePrice != null && (
            <div>
              <dt className="text-xs text-muted-foreground">Na półce</dt>
              <dd className="font-medium text-muted-foreground">{formatMoney(product.salePrice)}</dd>
            </div>
          )}
        </dl>
        {canEdit && (
          <Button
            size="xl"
            loading={save.isPending}
            disabled={!dirty && calculation !== undefined}
            onClick={() => submit()}
          >
            {calculation ? 'Zapisz zmiany' : 'Zapisz kalkulację'}
          </Button>
        )}
      </div>
      <p className="text-xs text-muted-foreground">
        {priceError ? (
          <span className="text-destructive">Twoja cena: {priceError}.</span>
        ) : hasManualPrice ? (
          'Do eksportu idzie Twoja cena. Przy odświeżaniu cen zapytamy, czy ją zostawić, gdy wyliczona się zmieni.'
        ) : (
          `Cena z ${formatQuantity(markupPercent)}% marży${ownMarkup ? ' docelowej' : ''} od sprzedaży brutto (VAT ${vatRate}%) przy koszcie ${unitName}, zaokrąglona w górę do ,99 zł.${ownMarkup ? ' Marża zostaje przy odświeżaniu cen.' : ''}`
        )}
      </p>
      {totals.unweighed > 0 && totals.weight > 0 && (
        <p className="text-xs text-muted-foreground">
          Waga surowców bez {totals.unweighed === 1 ? 'jednego składnika' : `${totals.unweighed} składników`} na sztuki
          - podaj przy nich, ile waży 1 szt.
        </p>
      )}
      {totals.missing > 0 && (
        <p className="flex items-center gap-1.5 text-sm text-amber-700 dark:text-amber-400">
          <CircleAlertIcon aria-hidden className="size-4 shrink-0" />
          {totals.missing === 1 ? 'Jeden składnik nie ma' : `${totals.missing} składniki nie mają`} ceny ani w
          dostawach, ani w kartotece - koszt jest zaniżony.
        </p>
      )}
    </Card>
  )

  return (
    <>
      <BackLink to={pricePaths.list}>Receptury kuchni</BackLink>

      <div className="mb-6 flex flex-wrap items-start justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">
            {calculation ? calculation.name : 'Nowa kalkulacja'}
          </h1>
          {calculation?.pricesRefreshedAt && (
            <p className="mt-1 text-sm text-muted-foreground tabular-nums">
              Ceny składników z {formatDay(calculation.pricesRefreshedAt)}
            </p>
          )}
        </div>
        {calculation && canChange && (
          <div className="flex flex-wrap gap-2">
            <RefreshPricesButton
              storeId={storeId}
              calculationId={calculation.id}
              disabled={dirty}
              title={dirty ? 'Najpierw zapisz zmiany' : undefined}
            />
            {canEdit && (
              <Button variant="ghost" loading={remove.isPending} onClick={deleteCalculation}>
                <Trash2Icon />
                Usuń kalkulację
              </Button>
            )}
          </div>
        )}
      </div>

      {fromRecipe && (
        <p className="mb-6 rounded-xl bg-blue-200 px-4 py-3 text-sm text-blue-950 dark:bg-blue-950 dark:text-blue-50">
          Ta kalkulacja powstaje z receptury rzeźni: skład, marżę, cenę i pracę zmieniasz w recepturze.{' '}
          <Link to={recipePaths.recipe(fromRecipe)} className="font-medium underline underline-offset-2">
            Otwórz recepturę
          </Link>
        </p>
      )}

      {canEdit && (
        <HowTo
          id="deli-price-calculation"
          title="Jak policzyć cenę wyrobu"
          className="mb-6"
          steps={[
            <>
              Wybierz <strong className="font-semibold text-foreground">wyrób z kartoteki</strong> (działy 24, 36, 46) -
              jego EAN trafi do eksportu. Wyrób, którego jeszcze nie ma w kartotece, policzysz jako{' '}
              <strong className="font-semibold text-foreground">nowy wyrób</strong> z samą nazwą i od razu założysz mu
              artykuł z kodem PLU.
            </>,
            <>
              Zdecyduj, czy wpisujesz skład <strong className="font-semibold text-foreground">na 1 kg</strong>, czy{' '}
              <strong className="font-semibold text-foreground">na cały przepis</strong> - wtedy podaj, ile kg z niego
              wychodzi. Przy wyrobie na sztuki wpisz też liczbę sztuk, a policzymy koszt i średnią wagę jednej.
            </>,
            <>
              Dodaj składniki z panelu po prawej i wpisz ich ilości. Cena każdego jest z ostatniej dostawy, a gdy go nie
              było w dostawach - z kartoteki. Przy warzywach na sztuki podaj, ile waży 1 szt., a wliczą się do wagi
              surowców.
            </>,
            <>
              Cena sprzedaży daje z kosztu 1 kg albo sztuki marżę {formatQuantity(markupPercent)}% liczoną od sprzedaży
              brutto, jak w całym programie (na wyrobie możesz ustawić docelową), w górę do ,99 zł. Później
              zaktualizujesz ją przyciskiem „Odśwież ceny”, z tą samą marżą.
            </>,
          ]}
        />
      )}

      <div className={cn('grid items-start gap-6', canEdit && 'lg:grid-cols-[minmax(0,1fr)_24rem]')}>
        <div className="grid gap-4">
          <Card className="gap-4 p-5">
            <div className="grid gap-1.5">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <h2 className="text-sm font-medium">Wyrób</h2>
                {canEdit && (
                  <SegmentedField label="Skąd wyrób" options={PRODUCT_SOURCES} value={source} onChange={setSource} />
                )}
              </div>
              {canEdit && source === 'CATALOG' && (
                <FinishedProductPicker
                  storeId={storeId}
                  calculationId={calculation?.id}
                  value={product}
                  onChange={setProduct}
                  invalid={productError !== undefined}
                />
              )}
              {canEdit && source === 'NEW' && (
                <TextField
                  label="Nazwa nowego wyrobu"
                  value={newName}
                  maxLength={150}
                  onChange={(event) => setNewName(event.target.value)}
                  error={nameError}
                  hint="Dopóki wyrobu nie ma w kartotece, cena nie trafi do eksportu ani do tabeli."
                />
              )}
              {source === 'NEW' && !fromRecipe && (
                <CalculationArticle
                  storeId={storeId}
                  calculationId={calculation?.id}
                  canEdit={canEdit}
                  saving={save.isPending}
                  onCreate={createArticle}
                />
              )}
              {!canEdit && !product && calculation && (
                <p className="text-sm text-muted-foreground">
                  <span className="font-medium text-foreground">{calculation.name}</span> · wyrobu nie ma jeszcze w
                  kartotece
                </p>
              )}
              {productError && <p className="text-sm text-destructive">{productError}</p>}
              {product && (
                <p className="text-sm text-muted-foreground tabular-nums">
                  <span className="font-medium text-foreground">{product.name}</span>
                  {product.brand && ` · ${product.brand}`} · EAN {product.ean} · na półce{' '}
                  {formatMoney(product.salePrice)}
                  <ArticleStatsButton article={product} className="ml-1" />
                </p>
              )}
            </div>
            <div className="flex flex-wrap items-center gap-x-4 gap-y-3">
              <SegmentedField
                label="Jak wpisujesz skład"
                options={MODES}
                value={mode}
                onChange={canEdit ? setMode : () => {}}
              />
              {mode === 'PER_BATCH' && (
                <div className="flex items-center gap-2 text-sm animate-in fade-in-0 duration-150 motion-reduce:animate-none">
                  <span className="text-muted-foreground">Z przepisu wychodzi</span>
                  <NumberInput
                    label="Ile kg wyrobu wychodzi z przepisu"
                    unit="kg"
                    value={batchYield}
                    onChange={setBatchYield}
                    invalid={yieldError !== undefined}
                    disabled={!canEdit}
                  />
                </div>
              )}
            </div>
            <p className="text-sm text-muted-foreground">
              {mode === 'PER_KG'
                ? 'Wpisz, ile każdego składnika idzie na 1 kg gotowego wyrobu.'
                : 'Wpisz ilości na cały przepis i wagę gotowego wyrobu (po upieczeniu, ugotowaniu).'}
              {yieldError && <span className="ml-1 text-destructive">{yieldError}.</span>}
            </p>
            <div className="flex flex-wrap items-center gap-3 text-sm">
              <span className="text-muted-foreground">Sprzedaż</span>
              <SegmentedField
                label="Jak sprzedajesz wyrób"
                options={SALE_UNITS}
                value={soldBy}
                onChange={canEdit ? setSoldBy : () => {}}
              />
              {byPiece && (
                <>
                  <span className="text-muted-foreground">
                    {mode === 'PER_KG' ? 'Z 1 kg wychodzi' : 'Z całości wychodzi'}
                  </span>
                  <NumberInput
                    label={
                      mode === 'PER_KG' ? 'Ile sztuk wychodzi z 1 kg wyrobu' : 'Ile sztuk wychodzi z całego przepisu'
                    }
                    unit="szt."
                    value={pieceCount}
                    onChange={setPieceCount}
                    invalid={piecesError !== undefined}
                    disabled={!canEdit}
                  />
                  {averagePiece !== null && (
                    <span className="tabular-nums">
                      1 szt. waży średnio <span className="font-medium">{pieceWeightText(averagePiece)}</span>
                    </span>
                  )}
                  {piecesError && <span className="text-destructive">{piecesError}.</span>}
                </>
              )}
            </div>
            <div className="flex flex-wrap items-center gap-3 text-sm">
              <span className="text-muted-foreground">VAT</span>
              <SegmentedField
                label="Stawka VAT"
                options={VAT_OPTIONS}
                value={String(vatRate)}
                onChange={(value) => canEdit && setVatRate(Number(value))}
              />
            </div>
            <div className="flex flex-wrap items-center gap-3 text-sm">
              <span className="text-muted-foreground">Marża</span>
              <SegmentedField
                label="Marża"
                options={MARKUP_OPTIONS}
                value={ownMarkup ? 'TARGET' : 'STANDARD'}
                onChange={(value) => canEdit && setOwnMarkup(value === 'TARGET')}
              />
              {ownMarkup && (
                <NumberInput
                  label="Marża docelowa"
                  unit="%"
                  value={targetMarkup}
                  onChange={setTargetMarkup}
                  invalid={markupError !== undefined}
                  disabled={!canEdit}
                />
              )}
              {markupError && <span className="text-destructive">{markupError}.</span>}
            </div>
            <LaborFields
              perKg={mode === 'PER_KG'}
              hours={laborHours}
              rate={laborRate}
              onHours={setLaborHours}
              onRate={setLaborRate}
              disabled={!canEdit}
              showErrors={submitted}
            />
          </Card>

          <Card className="gap-0 py-0">
            <div className="flex items-center justify-between gap-3 border-b px-4 py-3">
              <h2 className="text-base font-semibold">Składniki</h2>
              <span className="text-sm text-muted-foreground tabular-nums">
                {rows.length} {ingredientsWord(rows.length)}
              </span>
            </div>
            {rows.length === 0 ? (
              <p className="px-4 py-10 text-center text-sm text-muted-foreground">
                {canEdit
                  ? 'Wyszukaj produkty w kartotece po prawej i dodaj je do przepisu.'
                  : 'Ta kalkulacja nie ma składników.'}
              </p>
            ) : (
              <ul className="divide-y">
                {rows.map((row) => (
                  <IngredientRow
                    key={row.product.productId}
                    row={row}
                    nomenclatureNames={nomenclatureNames}
                    showError={submitted}
                    disabled={!canEdit}
                    inputRef={(element) => {
                      if (element && focusProductId.current === row.product.productId) {
                        focusProductId.current = null
                        element.focus()
                      }
                    }}
                    onQuantity={(quantity) => updateRow(row.product.productId, { quantity })}
                    onPieceWeight={(pieceWeight) => updateRow(row.product.productId, { pieceWeight })}
                    onRemove={() => removeRow(row.product.productId)}
                  />
                ))}
              </ul>
            )}
          </Card>

          {!canEdit && summary}
        </div>

        {canEdit && (
          <div className="grid gap-4 lg:sticky lg:top-4">
            <ProductPanel
              storeId={storeId}
              nomenclatures={nomenclatures.data}
              nomenclatureNames={nomenclatureNames}
              addedIds={addedIds}
              onAdd={add}
            />
            {summary}
          </div>
        )}
      </div>

      <AlertDialog open={blocker.state === 'blocked'} onOpenChange={(open) => !open && blocker.reset?.()}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Wyjść bez zapisywania?</AlertDialogTitle>
            <AlertDialogDescription>Zmiany w tej kalkulacji nie zostały zapisane i przepadną.</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Zostań</AlertDialogCancel>
            <AlertDialogAction variant="destructive" onClick={() => blocker.proceed?.()}>
              Wyjdź bez zapisu
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </>
  )
}

/** Średnia waga sztuki: poniżej kilograma w gramach. */
const pieceWeightText = (kg: number) =>
  kg < 1 ? `${formatQuantity(Math.round(kg * 1000))} g` : `${formatQuantity(kg)} kg`

/** Stan kreatora do porównania z zapisanym (czy są niezapisane zmiany). */
function snapshot(
  productId: string | null,
  mode: CalculationMode,
  batchYield: string,
  vatRate: number,
  targetMarkup: string,
  manualPrice: string,
  rows: Row[],
  laborHours: string,
  laborRate: string,
  /** {@code null}: wyrób na wagę. */
  pieceCount: string | null,
) {
  return JSON.stringify([
    productId,
    mode,
    mode === 'PER_BATCH' ? batchYield.trim() : '',
    vatRate,
    targetMarkup.trim(),
    manualPrice.trim(),
    rows.map((row) => [row.product.productId, row.quantity.trim(), row.pieceWeight.trim()]),
    laborHours.trim(),
    laborRate.trim(),
    pieceCount?.trim() ?? null,
  ])
}

function IngredientRow({
  row,
  nomenclatureNames,
  showError,
  disabled,
  inputRef,
  onQuantity,
  onPieceWeight,
  onRemove,
}: {
  row: Row
  nomenclatureNames: Map<string, string>
  showError: boolean
  disabled: boolean
  inputRef: (element: HTMLInputElement | null) => void
  onQuantity: (value: string) => void
  onPieceWeight: (value: string) => void
  onRemove: () => void
}) {
  const { product } = row
  const parsed = parseQuantity(row.quantity)
  const error = showError || (row.quantity.trim() !== '' && parsed.error) ? parsed.error : undefined
  const cost = parsed.value !== undefined && product.unitCost != null ? product.unitCost * parsed.value : null
  // Małe ilości łatwiej sprawdzić w gramach: 0,015 kg = 15 g.
  const grams =
    isWeightUnit(product.unit) && parsed.value !== undefined && parsed.value < 1 ? parsed.value * 1000 : null
  // Sztuki liczą się w koszcie jak dotąd, a ze średnią wagą sztuki wchodzą też do wagi surowców.
  const pieces = isPieceUnit(product.unit)
  const pieceWeight = parsePieceWeight(row.pieceWeight)
  const pieceWeightError =
    pieceWeight.error && (showError || row.pieceWeight.trim() !== '') ? pieceWeight.error : undefined
  const piecesWeight =
    pieces && parsed.value !== undefined && pieceWeight.value ? parsed.value * pieceWeight.value : null

  return (
    <li className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-x-3 gap-y-2 px-4 py-3 sm:grid-cols-[minmax(0,1fr)_auto_6rem_auto]">
      <div className="min-w-0">
        <div className="flex items-center gap-1">
          <div className="min-w-0 truncate text-sm font-medium" title={product.name ?? undefined}>
            {product.name ?? 'Bez nazwy'}
            {product.brand && <span className="ml-1.5 font-normal text-muted-foreground">{product.brand}</span>}
          </div>
          <ArticleStatsButton article={product} skipTab />
        </div>
        <div
          className="text-xs text-muted-foreground tabular-nums"
          title={product.priceDocumentNumber ? `Przyjęcie towaru ${product.priceDocumentNumber}` : undefined}
        >
          <PriceLabel product={product} />
        </div>
        <div className="truncate text-xs text-muted-foreground tabular-nums">
          <NomenclatureLabel code={product.nomenclature} names={nomenclatureNames} />
        </div>
        {pieces && (
          <div className="mt-1.5 flex flex-wrap items-center gap-x-2 gap-y-1 text-xs text-muted-foreground">
            <span>1 szt. waży ok.</span>
            <NumberInput
              size="sm"
              label={`Średnia waga 1 szt.: ${product.name ?? product.itm8}`}
              unit="kg"
              value={row.pieceWeight}
              onChange={onPieceWeight}
              invalid={pieceWeightError !== undefined}
              disabled={disabled}
            />
            {pieceWeightError && <span className="text-destructive">{pieceWeightError}</span>}
          </div>
        )}
      </div>
      <div className="justify-self-end">
        <NumberInput
          ref={inputRef}
          label={`Ilość: ${product.name ?? product.itm8}`}
          unit={product.unit}
          value={row.quantity}
          onChange={onQuantity}
          invalid={error !== undefined}
          disabled={disabled}
        />
        <div className="mt-1 h-4 text-right text-xs tabular-nums">
          {error ? (
            <span className="text-destructive">{error}</span>
          ) : grams !== null ? (
            <span className="text-muted-foreground">{formatQuantity(grams)} g</span>
          ) : (
            piecesWeight !== null && (
              <span className="text-muted-foreground">ok. {formatQuantity(piecesWeight)} kg</span>
            )
          )}
        </div>
      </div>
      <div className="text-right text-sm font-medium tabular-nums max-sm:col-start-1 max-sm:row-start-2 max-sm:text-left">
        {cost !== null ? formatMoney(cost) : <span className="text-muted-foreground">-</span>}
      </div>
      {!disabled && (
        <Button
          variant="ghost"
          size="icon-sm"
          aria-label={`Usuń ${product.name ?? 'składnik'} z przepisu`}
          onClick={onRemove}
          className="justify-self-end"
        >
          <XIcon />
        </Button>
      )}
    </li>
  )
}

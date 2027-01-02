import { useEffect, useMemo, useState } from 'react'
import { InfoIcon, TriangleAlertIcon } from 'lucide-react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { toast } from 'sonner'

import {
  Form,
  FormActions,
  FormNote,
  SearchableSelectField,
  SelectField,
  SubfamilyTreePicker,
  SwitchField,
  TextField,
} from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useDepositKinds } from '@/features/data-entry/api'
import { depositKindLabel } from '@/features/data-entry/deposit-macro'
import { parseNumber } from '@/features/data-entry/grid-values'
import { readPluSettings, writePluSettings } from '@/features/data-entry/plu-settings'
import { useSuppliers } from '@/features/documents/api'
import { formatPercent, formatPrice } from '@/features/documents/format'
import { useSalesNomenclatures } from '@/features/sales/api'
import { ApiError } from '@/lib/api'
import { applyServerErrors } from '@/lib/form-errors'
import { marginOf } from '@/lib/margin'
import type { SaleUnit } from '@/lib/types'
import { cn } from '@/lib/utils'

import {
  draftInput,
  type NewArticleDraft,
  type NewArticleSource,
  useCreateNewArticle,
  type useNewArticleDraft,
  useSuggestedPrice,
} from './new-articles-api'

const NAME_LENGTH = 30
const NO_DEPOSIT = 'none'
const UNITS = [
  { value: 'szt.', label: 'szt.' },
  { value: 'kg', label: 'kg' },
  { value: 'L', label: 'L' },
]
const VAT_RATES = ['5', '8', '23'].map((value) => ({ value, label: `${value}%` }))
const SECTIONS = ['1', '2'].map((value) => ({ value, label: value }))
/** Zwykły termin spożycia: rejon 32 sery, 33 wędliny. */
const SHELF_LIFE: Record<string, string> = { '32': '4', '33': '10' }

/** Ciasta (rejon 35) mają swoją sekcję wagi. */
const isCake = (subfamily: string) => subfamily.startsWith('35')

const shelfLifeOf = (subfamily: string) => SHELF_LIFE[subfamily.slice(0, 2)] ?? ''
const inputNumber = (value: number | null) => (value === null ? '' : String(value).replace('.', ','))
/** Liczba większa od zera z pola albo null. */
const positive = (text: string) => {
  const value = parseNumber(text)
  return value != null && value > 0 ? value : null
}

type Values = {
  ean: string
  name: string
  brand: string
  unit: string
  netContent: string
  subfamilyCode: string
  vatPercent: string
  purchasePrice: string
  salePrice: string
  supplierId: string
  deposit: string
  weighed: boolean
  pluSection: string
  labelFormat: string
  shelfLifeDays: string
}

const FIELDS = [
  'ean',
  'name',
  'brand',
  'unit',
  'netContent',
  'subfamilyCode',
  'vatPercent',
  'purchasePrice',
  'salePrice',
  'supplierId',
  'deposit',
  'pluSection',
  'labelFormat',
  'shelfLifeDays',
] as const

const isCalculation = (source: NewArticleSource) => 'calculation' in source

/** Działy wyrobów kalkulatora cen; z innych kalkulacja nie weźmie artykułu. */
const FINISHED_REGIONS = ['24', '36', '46']

type Props = {
  storeId: string
  /** Propozycja asystenta albo kalkulacja nowego wyrobu (zawsze z kodem PLU, bez kaucji). */
  source: NewArticleSource
  /** Wypełnianie formularza, uruchomione kliknięciem „Załóż kartotekę”. */
  draft: ReturnType<typeof useNewArticleDraft>
  open: boolean
  onOpenChange: (open: boolean) => void
}

/** Założenie kartoteki z propozycji asystenta albo z kalkulacji: wypełniony formularz do sprawdzenia, z kaucją albo kodem PLU od razu. */
export function NewArticleDialog({ storeId, source, draft, open, onOpenChange }: Props) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>{isCalculation(source) ? 'Załóż artykuł i kod PLU' : 'Załóż kartotekę'}</DialogTitle>
          <DialogDescription>
            Sprawdź dane przed zapisaniem. Komputer sklepu założy artykuł w Mercalys, ustawi{' '}
            {isCalculation(source) ? 'kod PLU' : 'kaucję albo kod PLU'} i wyśle ceny na kasy.
          </DialogDescription>
        </DialogHeader>
        {draft.isError ? (
          <div className="flex flex-col items-center gap-3 py-8 text-center">
            <p className="max-w-md">
              {draft.error instanceof ApiError ? draft.error.message : 'Nie udało się przygotować danych artykułu.'}
            </p>
            <Button variant="outline" onClick={() => draft.mutate(draftInput(source))}>
              Spróbuj ponownie
            </Button>
          </div>
        ) : draft.data ? (
          <NewArticleForm storeId={storeId} source={source} draft={draft.data} onClose={() => onOpenChange(false)} />
        ) : (
          <LoadingPanel
            className="h-96 rounded-xl"
            label={
              isCalculation(source)
                ? 'Przygotowuję dane z kalkulacji…'
                : 'Szukam danych na fakturach i w innych sklepach…'
            }
          />
        )}
      </DialogContent>
    </Dialog>
  )
}

function NewArticleForm({
  storeId,
  source,
  draft,
  onClose,
}: {
  storeId: string
  source: NewArticleSource
  draft: NewArticleDraft
  onClose: () => void
}) {
  const fromCalculation = isCalculation(source)
  const nomenclatures = useSalesNomenclatures(storeId)
  const subfamilies = useMemo(
    () =>
      fromCalculation
        ? nomenclatures.data?.filter((item) => FINISHED_REGIONS.includes(item.code.slice(0, 2)))
        : nomenclatures.data,
    [fromCalculation, nomenclatures.data],
  )
  const suppliers = useSuppliers(storeId)
  const depositKinds = useDepositKinds(storeId, !fromCalculation)
  const create = useCreateNewArticle(storeId)
  const [plu] = useState(readPluSettings)
  const [formError, setFormError] = useState<string | null>(null)
  const { register, control, handleSubmit, setValue, setError, getFieldState, formState } = useForm<Values>({
    defaultValues: {
      ean: draft.ean ?? '',
      name: draft.name ?? '',
      brand: draft.brand ?? '',
      unit: draft.unit,
      netContent: inputNumber(draft.netContent),
      subfamilyCode: draft.subfamilyCode ?? '',
      vatPercent: draft.vatPercent === null ? '' : String(draft.vatPercent),
      purchasePrice: inputNumber(draft.purchasePrice),
      salePrice: inputNumber(draft.salePrice),
      supplierId: draft.supplierId ?? '',
      // Towar z kaucją, której rodzaju serwer nie poznał: trzeba wybrać, „Bez kaucji” nie jest domyślne.
      deposit: draft.depositCode !== null ? String(draft.depositCode) : draft.deposit ? '' : NO_DEPOSIT,
      weighed: draft.weighed,
      pluSection: isCake(draft.subfamilyCode ?? '') ? '2' : plu.section,
      labelFormat: plu.formats[isCake(draft.subfamilyCode ?? '') ? '2' : plu.section],
      shelfLifeDays: shelfLifeOf(draft.subfamilyCode ?? ''),
    },
  })
  const { errors } = formState
  const values = useWatch({ control }) as Values
  // Cena sugerowana liczy się po wyjściu z pola ceny zakupu, nie przy każdej cyfrze.
  const [purchase, setPurchase] = useState(draft.purchasePrice)
  const suggestedPrice = useSuggestedPrice(
    storeId,
    // Cenę sprzedaży wyrobu liczy kalkulacja, a nie marża wymagana podrodziny.
    !fromCalculation && values.subfamilyCode && values.vatPercent && purchase
      ? {
          supplierId: values.supplierId,
          subfamily: values.subfamilyCode,
          unitNet: purchase,
          vat: Number(values.vatPercent),
          name: draft.priceName,
        }
      : null,
  )
  const suggested = suggestedPrice.data?.suggested ?? null
  // Cena idzie za zmianą zakupu, podrodziny, dostawcy i VAT, dopóki osoba nie wpisze swojej.
  const inputsChanged =
    purchase !== draft.purchasePrice ||
    values.subfamilyCode !== (draft.subfamilyCode ?? '') ||
    values.supplierId !== (draft.supplierId ?? '') ||
    values.vatPercent !== (draft.vatPercent === null ? '' : String(draft.vatPercent))
  useEffect(() => {
    if (inputsChanged && suggested !== null && !getFieldState('salePrice').isDirty) {
      setValue('salePrice', inputNumber(suggested))
    }
  }, [inputsChanged, suggested, getFieldState, setValue])
  const sale = positive(values.salePrice)
  const typedPurchase = positive(values.purchasePrice)
  const margin =
    sale && typedPurchase && values.vatPercent ? marginOf(sale, Number(values.vatPercent), typedPurchase) : null

  const supplierOptions = (suppliers.data ?? [])
    .filter((supplier) => supplier.code)
    .map((supplier) => ({ value: supplier.id, label: `${supplier.name} (${supplier.code})` }))
  const depositOptions = [
    { value: NO_DEPOSIT, label: 'Bez kaucji' },
    ...(depositKinds.data ?? []).map((kind) => ({ value: String(kind.code), label: depositKindLabel(kind) })),
  ]

  const sources = draft.notes.filter((note) => !draft.checks.includes(note))

  const number = (message: string) => (text: string) => positive(text) !== null || message

  const submit = handleSubmit(async (form) => {
    setFormError(null)
    try {
      const article = await create.mutateAsync({
        proposalId: 'proposal' in source ? source.proposal.id : null,
        calculationId: 'calculation' in source ? source.calculation.id : null,
        ean: form.weighed ? null : form.ean.trim(),
        name: form.name.trim(),
        brand: form.brand.trim() || null,
        unit: form.weighed ? 'kg' : (form.unit as SaleUnit),
        netContent: form.weighed ? 1 : positive(form.netContent)!,
        subfamilyCode: form.subfamilyCode,
        vatPercent: Number(form.vatPercent),
        purchasePrice: positive(form.purchasePrice)!,
        salePrice: positive(form.salePrice)!,
        supplierId: form.supplierId,
        depositCode: form.deposit === NO_DEPOSIT ? null : Number(form.deposit),
        weighed: form.weighed,
        pluSection: form.weighed ? form.pluSection : null,
        labelFormat: form.weighed ? form.labelFormat.trim() : null,
        shelfLifeDays: form.weighed ? positive(form.shelfLifeDays) : null,
      })
      if (form.weighed) {
        const section = form.pluSection === '2' ? '2' : '1'
        writePluSettings({ section, formats: { ...plu.formats, [section]: form.labelFormat.trim() } })
      }
      toast.success('Kartoteka w trakcie zakładania', { description: `${article.name}, kod ${article.ean}` })
      onClose()
    } catch (error) {
      setFormError(applyServerErrors(error, setError, FIELDS, { depositCode: 'deposit' }))
    }
  })

  return (
    <Form onSubmit={submit} error={formError}>
      {draft.checks.length > 0 && (
        <div className="flex items-start gap-2.5 rounded-xl bg-amber-200 px-3 py-2.5 text-sm text-amber-950 dark:bg-amber-400/25 dark:text-amber-100">
          <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
          <div>
            <p className="font-medium">Do sprawdzenia</p>
            {draft.checks.map((check) => (
              <p key={check}>{check}</p>
            ))}
          </div>
        </div>
      )}
      {sources.length > 0 && (
        <FormNote icon={<InfoIcon aria-hidden />}>
          {sources.map((note) => (
            <span key={note} className="block">
              {note}
            </span>
          ))}
        </FormNote>
      )}

      {!fromCalculation && (
        <Controller
          control={control}
          name="weighed"
          render={({ field }) => (
            <SwitchField
              label="Towar na wagę"
              description="Dostanie wolny kod wagi i od razu kod PLU"
              checked={field.value}
              onCheckedChange={field.onChange}
            />
          )}
        />
      )}

      <div className="grid gap-4 sm:grid-cols-2">
        <TextField
          label="Nazwa"
          maxLength={NAME_LENGTH}
          error={errors.name?.message}
          hint={`${values.name.length}/${NAME_LENGTH} znaków`}
          {...register('name', { validate: (text) => text.trim() !== '' || 'Podaj nazwę' })}
        />
        <TextField label="Marka" maxLength={100} error={errors.brand?.message} {...register('brand')} />

        {!values.weighed && (
          <>
            <TextField
              label="Kod EAN z opakowania"
              inputMode="numeric"
              className="tabular-nums"
              error={errors.ean?.message}
              {...register('ean', {
                validate: (text, form) => form.weighed || /^\d{8,14}$/.test(text.trim()) || 'Podaj kod z opakowania',
              })}
            />
            <div className="grid grid-cols-2 gap-4">
              <TextField
                label="Masa lub objętość"
                inputMode="decimal"
                error={errors.netContent?.message}
                {...register('netContent', {
                  validate: (text, form) => form.weighed || number('Podaj liczbę większą od 0')(text),
                })}
              />
              <Controller
                control={control}
                name="unit"
                render={({ field }) => (
                  <SelectField label="Jednostka" options={UNITS} value={field.value} onChange={field.onChange} />
                )}
              />
            </div>
          </>
        )}

        <Controller
          control={control}
          name="subfamilyCode"
          rules={{ required: 'Wybierz podrodzinę' }}
          render={({ field, fieldState }) => (
            <div className="grid content-start gap-1.5">
              <SubfamilyTreePicker
                options={subfamilies}
                loading={nomenclatures.isPending}
                value={field.value || null}
                onChange={(code) => {
                  field.onChange(code)
                  if (!getFieldState('shelfLifeDays').isDirty) {
                    setValue('shelfLifeDays', shelfLifeOf(code))
                  }
                  if (!getFieldState('pluSection').isDirty) {
                    const section = isCake(code) ? '2' : plu.section
                    setValue('pluSection', section)
                    setValue('labelFormat', plu.formats[section])
                  }
                }}
                proposals={draft.subfamilyProposals}
                invalid={!!fieldState.error}
                aria-label="Podrodzina"
                className="h-12 rounded-xl px-3 text-sm"
              />
              <p className={cn('px-1 text-xs text-muted-foreground', fieldState.error && 'text-sm text-destructive')}>
                {fieldState.error?.message ?? 'Podrodzina'}
              </p>
            </div>
          )}
        />
        <Controller
          control={control}
          name="supplierId"
          rules={{ required: 'Wybierz dostawcę' }}
          render={({ field, fieldState }) => (
            <SearchableSelectField
              label="Dostawca"
              options={supplierOptions}
              value={field.value}
              onChange={field.onChange}
              hint={fieldState.error && <span className="text-sm text-destructive">{fieldState.error.message}</span>}
            />
          )}
        />
      </div>

      <div className="grid gap-4 sm:grid-cols-3">
        <TextField
          label="Cena zakupu netto"
          inputMode="decimal"
          error={errors.purchasePrice?.message}
          hint={values.weighed && !draft.byPiece ? 'Za kilogram' : 'Za sztukę'}
          {...register('purchasePrice', {
            validate: number('Podaj cenę zakupu netto'),
            onBlur: (event: { target: { value: string } }) => setPurchase(positive(event.target.value)),
          })}
        />
        <Controller
          control={control}
          name="vatPercent"
          rules={{ required: 'Wybierz stawkę' }}
          render={({ field, fieldState }) => (
            <SelectField
              label="VAT"
              options={VAT_RATES}
              value={field.value}
              onChange={field.onChange}
              error={fieldState.error?.message}
            />
          )}
        />
        <TextField
          label="Cena sprzedaży"
          inputMode="decimal"
          error={errors.salePrice?.message}
          hint={margin === null ? undefined : `Marża ${formatPercent(margin)}`}
          {...register('salePrice', { validate: number('Podaj cenę sprzedaży') })}
        />
      </div>
      {suggested !== null && suggested !== sale && (
        <p className="-mt-2 flex flex-wrap items-center justify-end gap-2 text-sm text-muted-foreground">
          Cena sugerowana <span className="font-medium text-foreground tabular-nums">{formatPrice(suggested)} zł</span>
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => setValue('salePrice', inputNumber(suggested), { shouldDirty: true, shouldValidate: true })}
          >
            Wstaw
          </Button>
        </p>
      )}

      {!fromCalculation && (
        <Controller
          control={control}
          name="deposit"
          rules={{ required: 'Towar ma kaucję: wybierz rodzaj opakowania' }}
          render={({ field, fieldState }) => (
            <SelectField
              label="Kaucja"
              options={depositOptions}
              value={field.value}
              onChange={field.onChange}
              error={fieldState.error?.message}
              hint={
                depositKinds.data?.length === 0
                  ? 'Sklep nie ma wgranej listy opakowań zwrotnych, więc kaucji nie da się ustawić.'
                  : undefined
              }
            />
          )}
        />
      )}

      {values.weighed && (
        <div className="grid gap-4 sm:grid-cols-3">
          <Controller
            control={control}
            name="pluSection"
            render={({ field }) => (
              <SelectField
                label="Sekcja wagi"
                options={SECTIONS}
                value={field.value}
                onChange={(section) => {
                  if (!section) return
                  field.onChange(section)
                  setValue('labelFormat', plu.formats[section === '2' ? '2' : '1'])
                }}
              />
            )}
          />
          <TextField
            label="Format etykiety"
            inputMode="numeric"
            maxLength={2}
            error={errors.labelFormat?.message}
            {...register('labelFormat', {
              validate: (text, form) => !form.weighed || /^\d{1,2}$/.test(text.trim()) || 'Wpisz 1-2 cyfry',
            })}
          />
          <TextField
            label="Termin spożycia (dni)"
            inputMode="numeric"
            maxLength={3}
            error={errors.shelfLifeDays?.message}
            hint="Puste: bez terminu"
            {...register('shelfLifeDays', {
              validate: (text, form) =>
                !form.weighed || text.trim() === '' || /^[1-9]\d{0,2}$/.test(text.trim()) || 'Podaj liczbę dni',
            })}
          />
        </div>
      )}

      <FormActions>
        <Button type="button" variant="outline" size="xl" onClick={onClose}>
          Anuluj
        </Button>
        <Button type="submit" size="xl" loading={create.isPending}>
          {fromCalculation ? 'Załóż artykuł' : 'Załóż kartotekę'}
        </Button>
      </FormActions>
    </Form>
  )
}

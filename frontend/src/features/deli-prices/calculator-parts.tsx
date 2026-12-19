import { useState } from 'react'
import { LoaderCircleIcon, PlusIcon } from 'lucide-react'

import { MultiComboboxField } from '@/components/form'
import { SearchInput } from '@/components/SearchInput'
import { Card } from '@/components/ui/card'
import { MIN_SEARCH_LENGTH, usePriceProductSearch } from '@/features/deli-prices/api'
import { formatDay, formatMoney } from '@/features/deli-prices/format'
import { displayCode, LEVEL_STYLES } from '@/features/sales/nomenclature-levels'
import { cleanName, laborCost, parseLaborHours, parseLaborRate } from '@/features/deli-prices/calculator-helpers'
import type { NomenclatureOption, PriceProduct } from '@/lib/types'
import { cn } from '@/lib/utils'

/*
 * Wspólne części kreatora kalkulacji cen i edytora receptur rzeźni (ten sam wygląd): pola liczb z jednostką, cena
 * składnika, nomenklatura, kartoteka składników po prawej i koszt pracy.
 */

/** "2,60 zł / kg · dostawa 23.10.2026" albo "· z kartoteki". */
export function PriceLabel({ product }: { product: PriceProduct }) {
  if (product.unitCost == null) {
    return <span className="text-amber-700 dark:text-amber-400">brak ceny</span>
  }
  return (
    <>
      {formatMoney(product.unitCost)} / {product.unit}
      <span className="text-muted-foreground/80">
        {product.priceSource === 'DELIVERY' && product.priceDate
          ? ` · dostawa ${formatDay(product.priceDate)}`
          : ' · z kartoteki'}
      </span>
    </>
  )
}

/** Kod podrodziny artykułu ze spacjami i nazwą, np. "36 60 02 SALATKI"; bez nomenklatury w kartotece - opis. */
export function NomenclatureLabel({ code, names }: { code: string | null; names: Map<string, string> }) {
  if (!code) {
    return <span className="text-amber-700 dark:text-amber-400">bez nomenklatury</span>
  }
  const name = names.get(code)
  const path = [code.slice(0, 2), code.slice(0, 4), code]
    .filter((part, index, all) => all.indexOf(part) === index)
    .map((part) => `${displayCode(part)} ${names.get(part) ?? ''}`.trim())
    .join(' › ')
  return (
    <span title={path}>
      NOM {displayCode(code)}
      {name && <span className="text-muted-foreground/80"> {name}</span>}
    </span>
  )
}

export function NumberInput({
  ref,
  size = 'default',
  label,
  unit,
  value,
  onChange,
  onBlur,
  onEnter,
  invalid,
  disabled,
}: {
  ref?: (element: HTMLInputElement | null) => void
  size?: 'default' | 'sm'
  label: string
  unit: string
  value: string
  onChange: (value: string) => void
  onBlur?: () => void
  onEnter?: () => void
  invalid?: boolean
  disabled?: boolean
}) {
  return (
    <label
      className={cn(
        'flex shrink-0 items-center border border-input bg-background dark:bg-input/30 transition-[border-color,box-shadow] duration-150',
        size === 'sm' ? 'h-7 w-24 rounded-lg pr-2' : 'h-10 w-32 rounded-xl pr-3',
        'focus-within:border-ring focus-within:ring-3 focus-within:ring-ring/30',
        invalid && 'border-destructive focus-within:border-destructive focus-within:ring-destructive/20',
        disabled && 'opacity-60',
      )}
    >
      <input
        ref={ref}
        type="text"
        inputMode="decimal"
        autoComplete="off"
        aria-label={`${label} (${unit})`}
        aria-invalid={invalid || undefined}
        placeholder="0"
        value={value}
        disabled={disabled}
        onChange={(event) => onChange(event.target.value)}
        onBlur={onBlur}
        onKeyDown={(event) => event.key === 'Enter' && onEnter?.()}
        className={cn(
          'h-full w-full min-w-0 bg-transparent text-right font-medium tabular-nums outline-none placeholder:text-muted-foreground/50',
          size === 'sm' ? 'pl-2 text-xs text-foreground' : 'pl-3 text-sm',
        )}
      />
      <span aria-hidden className={cn('text-xs text-muted-foreground', size === 'sm' ? 'ml-1 w-4' : 'ml-1.5 w-7')}>
        {unit}
      </span>
    </label>
  )
}

/** Kartoteka sklepu po prawej: wyszukiwanie składników z ceną (ostatnia dostawa albo kartoteka) i dodawanie ich. */
export function ProductPanel({
  storeId,
  nomenclatures,
  nomenclatureNames,
  addedIds,
  onAdd,
}: {
  storeId: string
  nomenclatures: NomenclatureOption[] | undefined
  nomenclatureNames: Map<string, string>
  addedIds: Set<string>
  onAdd: (product: PriceProduct) => void
}) {
  const [query, setQuery] = useState('')
  const [codes, setCodes] = useSearchNomenclatures(storeId)
  const { data: results = [], isFetching, isError, longEnough } = usePriceProductSearch(storeId, query, codes)
  const typedEnough = longEnough

  return (
    <Card className="gap-3 p-4">
      <div>
        <h2 className="text-base font-semibold">Składniki z kartoteki</h2>
        <p className="text-sm text-muted-foreground">
          Cena z ostatniej dostawy, a bez dostawy - z kartoteki. Najpierw ostatnio dostarczone.
        </p>
      </div>
      <MultiComboboxField
        label="Szukaj w nomenklaturze"
        description="Rejony, rodziny albo podrodziny. Puste = cała kartoteka."
        options={(nomenclatures ?? []).map((item) => ({
          value: item.code,
          label: `${displayCode(item.code)} ${cleanName(item.name)}`,
          hint: LEVEL_STYLES[item.level].label,
        }))}
        value={codes}
        onChange={setCodes}
        placeholder={nomenclatures?.length === 0 ? 'Brak wgranej nomenklatury' : 'Szukaj po kodzie albo nazwie…'}
      />
      <div className="relative">
        <SearchInput value={query} onChange={setQuery} placeholder="Szukaj: nazwa, marka, EAN, ITM8" />
        {isFetching && typedEnough && (
          <LoaderCircleIcon
            aria-hidden
            className="absolute top-1/2 right-9 size-4 -translate-y-1/2 animate-spin text-muted-foreground"
          />
        )}
      </div>
      <div aria-live="polite" className="-mx-1 max-h-[min(24rem,40vh)] overflow-y-auto overscroll-contain px-1">
        {!typedEnough || !longEnough ? (
          <p className="py-6 text-center text-sm text-muted-foreground">
            Wpisz co najmniej {MIN_SEARCH_LENGTH} znaki. Słowa w dowolnej kolejności, np. „smiet 30”.
            {codes.length > 0 && ' Z wybraną nomenklaturą pusty tekst pokazuje jej artykuły.'}
          </p>
        ) : isError ? (
          <p className="py-6 text-center text-sm text-muted-foreground">Nie udało się wyszukać produktów.</p>
        ) : results.length === 0 ? (
          <p className="py-6 text-center text-sm text-muted-foreground">
            {isFetching
              ? 'Szukam…'
              : codes.length > 0
                ? 'Nie ma takiego produktu w wybranej nomenklaturze.'
                : 'Nie ma takiego produktu w kartotece sklepu.'}
          </p>
        ) : (
          <ul className="grid gap-0.5">
            {results.map((product) => {
              const added = addedIds.has(product.productId)
              return (
                <li key={product.productId}>
                  <button
                    type="button"
                    disabled={added}
                    onClick={() => onAdd(product)}
                    className="grid w-full grid-cols-[minmax(0,1fr)_auto] items-center gap-x-3 rounded-lg px-2.5 py-2 text-left text-sm transition-colors outline-none hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/40 disabled:cursor-default disabled:opacity-50 disabled:hover:bg-transparent"
                  >
                    <span className="min-w-0">
                      {/* Ta sama nazwa bywa u kilku marek, więc marka nie może zniknąć przy długiej nazwie. */}
                      <span className="flex min-w-0 items-baseline gap-1.5">
                        <span className="truncate font-medium" title={product.name ?? undefined}>
                          {product.name ?? 'Bez nazwy'}
                        </span>
                        {product.brand && (
                          <span className="max-w-[45%] shrink-0 truncate text-muted-foreground" title={product.brand}>
                            {product.brand}
                          </span>
                        )}
                      </span>
                      <span className="block truncate text-xs text-muted-foreground tabular-nums">
                        <PriceLabel product={product} />
                      </span>
                      <span className="block truncate text-xs text-muted-foreground tabular-nums">
                        <NomenclatureLabel code={product.nomenclature} names={nomenclatureNames} />
                      </span>
                    </span>
                    <span className="text-xs text-muted-foreground">
                      {added ? 'dodany' : <PlusIcon aria-label="Dodaj do przepisu" className="size-4" />}
                    </span>
                  </button>
                </li>
              )
            })}
          </ul>
        )}
      </div>
    </Card>
  )
}

const NOMENCLATURES_KEY = 'intermanage.deliPriceNomenclatures'

/** Nomenklatura wyszukiwania składników: zapamiętana w przeglądarce osobno dla każdego sklepu. */
function useSearchNomenclatures(storeId: string) {
  const key = `${NOMENCLATURES_KEY}.${storeId}`
  const [codes, setCodes] = useState<string[]>(() => {
    try {
      const stored: unknown = JSON.parse(localStorage.getItem(key) ?? '[]')
      return Array.isArray(stored) ? stored.filter((code): code is string => typeof code === 'string') : []
    } catch {
      return []
    }
  })
  const update = (next: string[]) => {
    setCodes(next)
    try {
      if (next.length > 0) localStorage.setItem(key, JSON.stringify(next))
      else localStorage.removeItem(key)
    } catch {
      // Bez localStorage wybór działa do odświeżenia strony.
    }
  }
  return [codes, update] as const
}

/**
 * Koszt pracy człowieka (opcjonalny): czas w godzinach na przepis (przy składzie na 1 kg na 1 kg) i stawka zł/h.
 * Podpowiedź stawki z ostatnio użytej pojawia się przy pustym polu stawki, gdy wpisano czas.
 */
export function LaborFields({
  perKg = false,
  hours,
  rate,
  onHours,
  onRate,
  disabled,
  showErrors,
}: {
  perKg?: boolean
  hours: string
  rate: string
  onHours: (value: string) => void
  onRate: (value: string) => void
  disabled?: boolean
  showErrors?: boolean
}) {
  const parsedHours = parseLaborHours(hours)
  const parsedRate = parseLaborRate(rate)
  const cost = laborCost(parsedHours.value, parsedRate.value)
  const hoursError = (showErrors || hours.trim() !== '') && parsedHours.error
  const rateError = (showErrors || rate.trim() !== '') && parsedRate.error
  const half = (parsedHours.value != null) !== (parsedRate.value != null)
  return (
    <div className="flex flex-wrap items-center gap-x-3 gap-y-2 text-sm">
      <span className="text-muted-foreground">Praca</span>
      <NumberInput
        label={perKg ? 'Czas pracy na 1 kg' : 'Czas pracy na przepis'}
        unit="godz."
        value={hours}
        onChange={onHours}
        invalid={Boolean(hoursError)}
        disabled={disabled}
      />
      <span className="text-muted-foreground">×</span>
      <NumberInput
        label="Stawka za godzinę"
        unit="zł/h"
        value={rate}
        onChange={onRate}
        invalid={Boolean(rateError)}
        disabled={disabled}
      />
      <span className="tabular-nums">
        {cost != null ? (
          <>
            = <span className="font-medium">{formatMoney(cost)}</span>
            <span className="text-muted-foreground">{perKg ? ' na 1 kg' : ' na przepis'}</span>
          </>
        ) : (
          <span className="text-muted-foreground">opcjonalnie: czas i stawka, liczone razem</span>
        )}
      </span>
      {(hoursError || rateError) && <span className="text-destructive">{hoursError || rateError}.</span>}
      {!hoursError && !rateError && half && (
        <span className="text-amber-700 dark:text-amber-400">Podaj czas i stawkę, inaczej pracy nie liczymy.</span>
      )}
    </div>
  )
}

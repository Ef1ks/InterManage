import { parseAmount } from '@/features/documents/format'

/**
 * Filtry różnic inwentury. W adresie po polsku (`zakres`, `roznica`, `od`, `miara`, `nom`, `marka` i `dostawca` powtarzane, `sortuj`),
 * w API po angielsku. Domyślne wartości nie trafiają do adresu.
 */
export type Scope = 'COUNTED' | 'UNCOUNTED' | 'ALL'
export type Difference = 'ANY' | 'DIFFERENT' | 'SHORT' | 'OVER' | 'EQUAL'
export type Measure = 'VALUE' | 'QUANTITY'
export type Sort = 'VALUE' | 'QUANTITY' | 'NAME'

export type InventoryFilters = {
  scope: Scope
  difference: Difference
  measure: Measure
  nomenclatures: string[]
  brands: string[]
  /** Kody ostatniego dostawcy. */
  suppliers: string[]
  sort: Sort
}

type Param<T extends string> = Record<T, string | null>
const SCOPE: Param<Scope> = { COUNTED: null, UNCOUNTED: 'niepoliczone', ALL: 'wszystkie' }
const DIFFERENCE: Param<Difference> = {
  ANY: null,
  DIFFERENT: 'rozne',
  SHORT: 'brakuje',
  OVER: 'nadwyzka',
  EQUAL: 'zgodne',
}
const MEASURE: Param<Measure> = { VALUE: null, QUANTITY: 'ilosc' }
const SORT: Param<Sort> = { VALUE: null, QUANTITY: 'ilosc', NAME: 'nazwa' }

const read = <T extends string>(map: Param<T>, value: string | null) =>
  (Object.keys(map) as T[]).find((key) => map[key] === value) ?? (Object.keys(map)[0] as T)

export const readFilters = (params: URLSearchParams): InventoryFilters => ({
  scope: read(SCOPE, params.get('zakres')),
  difference: read(DIFFERENCE, params.get('roznica')),
  measure: read(MEASURE, params.get('miara')),
  nomenclatures: params.getAll('nom'),
  brands: params.getAll('marka'),
  suppliers: params.getAll('dostawca'),
  sort: read(SORT, params.get('sortuj')),
})

/** Pozostałe parametry adresu (zakładka, wyszukiwanie, próg) zostają. */
export function writeFilters(params: URLSearchParams, filters: InventoryFilters) {
  const next = new URLSearchParams(params)
  const set = (key: string, value: string | null) => (value ? next.set(key, value) : next.delete(key))
  set('zakres', SCOPE[filters.scope])
  set('roznica', DIFFERENCE[filters.difference])
  set('miara', MEASURE[filters.measure])
  set('sortuj', SORT[filters.sort])
  const setAll = (key: string, values: string[]) => {
    next.delete(key)
    values.forEach((value) => next.append(key, value))
  }
  setAll('nom', filters.nomenclatures)
  setAll('marka', filters.brands)
  setAll('dostawca', filters.suppliers)
  return next
}

/** Parametry API; zły próg jest pomijany (pole pokazuje błąd). */
export function filterQuery(filters: InventoryFilters, search: string, minimum: string) {
  const query = new URLSearchParams({
    scope: filters.scope,
    difference: filters.difference,
    measure: filters.measure,
    sort: filters.sort,
  })
  if (search) query.set('search', search)
  const amount = parseAmount(minimum)
  if (amount && amount > 0) query.set('minimum', String(amount))
  filters.nomenclatures.forEach((code) => query.append('nomenclatures', code))
  // Pusta wartość na początku: pojedynczą nazwę z przecinkiem serwer podzieliłby na dwie.
  if (filters.brands.length > 0) ['', ...filters.brands].forEach((brand) => query.append('brands', brand))
  filters.suppliers.forEach((code) => query.append('suppliers', code))
  return query.toString()
}

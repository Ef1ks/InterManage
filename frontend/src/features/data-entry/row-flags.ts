import {
  aboveHighMargin,
  activePromoPrice,
  belowRequiredMargin,
  type DataEntryRow,
  type Pricing,
  serviceKind,
} from './rows'

/**
 * Filtry „Filtry” na pasku Wprowadzania danych: każdy jest wyłączony (domyślnie), pokazuje tylko pasujące wiersze
 * albo je ukrywa. Dane z kartoteki (cadencier, promocja, stan) są z chwili wczytania wiersza.
 */
export type RowFlag = 'margin' | 'highMargin' | 'cadencier' | 'promo' | 'negativeStock'
export type FlagMode = 'show' | 'hide'
export type RowFlags = Partial<Record<RowFlag, FlagMode>>

export const ROW_FLAGS: { key: RowFlag; label: string; hint: string }[] = [
  {
    key: 'margin',
    label: 'Za mała marża',
    hint: 'Artykuły z marżą poniżej wymaganej na ich nomenklaturze (Ustawienia sklepu → Marża wymagana)',
  },
  {
    key: 'highMargin',
    label: 'Za wysoka marża',
    hint: 'Marża co najmniej 25 pkt ponad wymaganą (bez wymaganej od 60%): sprawdź cenę zakupu. Artykuły w promocji z kasy się nie liczą',
  },
  { key: 'cadencier', label: 'Cadencier', hint: 'Artykuły obecne w cadencier (z ceną CAD w kartotece)' },
  { key: 'promo', label: 'Promo', hint: 'Artykuły teraz na promocji w kasie' },
  { key: 'negativeStock', label: 'Stan < 0', hint: 'Artykuły ze stanem poniżej zera w kartotece' },
]

export const FLAG_MODES: { mode: FlagMode | null; label: string }[] = [
  { mode: null, label: 'Bez filtra' },
  { mode: 'show', label: 'Pokaż' },
  { mode: 'hide', label: 'Ukryj' },
]

/** Czy wiersz ma daną cechę; kaucje, dostawa i puste wiersze nie mają żadnej. */
export function rowFlagTests(pricing: Pricing): Record<RowFlag, (row: DataEntryRow) => boolean> {
  const article = (row: DataEntryRow) => (row.ean !== '' || row.name !== '') && serviceKind(row) === null
  return {
    margin: (row) => article(row) && belowRequiredMargin(row, pricing),
    highMargin: (row) => article(row) && aboveHighMargin(row, pricing),
    cadencier: (row) => article(row) && row.cadencier === true,
    promo: (row) => article(row) && activePromoPrice(row) !== null,
    negativeStock: (row) => article(row) && row.stock != null && row.stock < 0,
  }
}

export function activeFlagCount(flags: RowFlags) {
  return Object.values(flags).filter(Boolean).length
}

export function matchesFlags(
  row: DataEntryRow,
  flags: RowFlags,
  tests: Record<RowFlag, (row: DataEntryRow) => boolean>,
) {
  return ROW_FLAGS.every(({ key }) => {
    const mode = flags[key]
    if (!mode) return true
    return tests[key](row) === (mode === 'show')
  })
}

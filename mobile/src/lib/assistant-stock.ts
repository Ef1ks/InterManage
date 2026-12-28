import type { ArticleCandidate, StockItem } from './assistant-tasks'

// Poprawki osoby w propozycji przeniesienia stanu i protokołu, zasady jak w przeglądarce (stock-transfers.tsx,
// store-protocols.tsx).

export type ItemEdit = { article?: ArticleCandidate; quantity?: string; removed?: boolean }

/** Klucz: propozycja i miejsce artykułu na liście (przy przeniesieniu 0 = minus, dalej plusy). */
export type ItemEdits = Record<string, ItemEdit>

export const editKey = (proposalId: string, index: number) => `${proposalId}:${index}`

/** Ilość z pola: dodatnia, przecinek albo kropka, najwyżej 3 miejsca; `null` = nie da się jej wprowadzić. */
export function positiveQuantity(text: string, maxDigits: number) {
  const plain = text.trim().replace(',', '.')
  const [whole] = plain.split('.')
  const value = /^\d+(\.\d{1,3})?$/.test(plain) && whole.length <= maxDigits ? Number(plain) : 0
  return value > 0 ? value : null
}

/** Ilość protokołu, jak we Wprowadzaniu danych: też na minusie (wtedy 5 cyfr, bo znak zajmuje miejsce w pliku). */
export function signedQuantity(text: string, maxDigits: number) {
  const plain = text.trim().replace('−', '-')
  if (!plain.startsWith('-')) return positiveQuantity(plain, maxDigits)
  const value = positiveQuantity(plain.slice(1), 5)
  return value === null ? null : -value
}

/** Ilość do pola: przecinek, bez odstępów; nieczytelna = puste pole. */
export const quantityField = (value: number | null) => (value === null ? '' : String(value).replace('.', ','))

/** Artykuł z tym, co osoba zmieniła. Nowy nie ma znanego stanu ani ceny zakupu (`noPrice`). */
export function editedItem<T extends StockItem>(
  item: T,
  edit: ItemEdit | undefined,
  maxDigits: number,
  noPrice: Partial<T>,
  parse = positiveQuantity,
): T {
  if (!edit) return item
  const changed =
    edit.article && edit.article.itm8 !== item.itm8
      ? { ...item, ...edit.article, unit: null, stock: null, ...noPrice }
      : item
  return edit.quantity === undefined ? changed : { ...changed, quantity: parse(edit.quantity, maxDigits) }
}

export const isTouched = (edit: ItemEdit | undefined) =>
  !!edit && (!!edit.article || edit.quantity !== undefined || !!edit.removed)

/** Czego brakuje na liście przed zatwierdzeniem; `null` = wszystko jest. */
export function missingIn(items: { itm8: string | null; quantity: number | null }[], signed = false) {
  const open = items.filter(({ itm8 }) => itm8 === null).length
  if (open > 0) return `Wybierz artykuł albo usuń pozycję z listy (zostało: ${open}).`
  if (items.some(({ quantity }) => quantity === null)) {
    return signed
      ? 'Wpisz przy każdym artykule ilość różną od zera.'
      : 'Wpisz ilość większą od zera przy każdym artykule.'
  }
  if (new Set(items.map(({ itm8 }) => itm8)).size < items.length) {
    return 'Ten sam artykuł jest na liście dwa razy: wpisz sumę przy jednym, a drugi usuń.'
  }
  return null
}

/** Ilość z pola: dodatnia, przecinek albo kropka, najwyżej 3 miejsca; `null` = nie da się jej wprowadzić. */
export function parseQuantity(text: string, maxDigits = 6) {
  const plain = text.trim().replace(',', '.')
  const [whole] = plain.split('.')
  const value = /^\d+(\.\d{1,3})?$/.test(plain) && whole.length <= maxDigits ? Number(plain) : 0
  return value > 0 ? value : null
}

/** Ilość protokołu, jak we Wprowadzaniu danych: też na minusie (wtedy 5 cyfr, bo znak zajmuje miejsce w pliku). */
export function parseSignedQuantity(text: string) {
  const plain = text.trim().replace('−', '-')
  if (!plain.startsWith('-')) return parseQuantity(plain)
  const value = parseQuantity(plain.slice(1), 5)
  return value === null ? null : -value
}

/** Ilość do pola edycji, bez separatora tysięcy. */
export const quantityText = (value: number | null) =>
  value === null
    ? ''
    : value.toLocaleString('pl-PL', { maximumFractionDigits: 3, useGrouping: false }).replace('−', '-')

export const formatNumber = (value: number) => value.toLocaleString('pl-PL', { maximumFractionDigits: 3 })

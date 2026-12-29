export const quantityText = (value: number) =>
  value.toLocaleString('pl-PL', { maximumFractionDigits: 3, useGrouping: false })

/** Ilość z pola: przecinek albo kropka, najwyżej 3 miejsca; `null` = nie liczba. */
export function parseQuantity(text: string, signed = false): number | null {
  const plain = text.trim().replace('−', '-').replace(',', '.')
  return (signed ? /^-?\d{1,5}(\.\d{1,3})?$/ : /^\d{1,5}(\.\d{1,3})?$/).test(plain) ? Number(plain) : null
}

/** Zmiana ze znakiem: „+2”, „−1,5” albo „0”. */
export const signedText = (value: number) =>
  value === 0 ? '0' : `${value > 0 ? '+' : '−'}${quantityText(Math.abs(value))}`

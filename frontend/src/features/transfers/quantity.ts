export const quantityText = (value: number) =>
  value.toLocaleString('pl-PL', { maximumFractionDigits: 3, useGrouping: false })

/** Ilość z pola: przecinek albo kropka, najwyżej 3 miejsca; `null` = nie liczba. */
export function parseQuantity(text: string, signed = false): number | null {
  const plain = text.trim().replace('−', '-').replace(',', '.')
  return (signed ? /^-?\d{1,5}(\.\d{1,3})?$/ : /^\d{1,5}(\.\d{1,3})?$/).test(plain) ? Number(plain) : null
}

/** Mercalys zapisuje ilości z dwoma miejscami: 2,837 kg i 2,84 kg to ta sama ilość. Najpierw gramy, bo 1,005 * 100 < 100,5. */
const hundredths = (value: number) => Math.round(Math.round(value * 1000) / 10)

/** Różnica taka, jaką widać w Mercalys. */
export const quantityDifference = (received: number, issued: number) =>
  (hundredths(received) - hundredths(issued)) / 100

/** Zmiana ze znakiem: „+2”, „−1,5” albo „0”. */
export const signedText = (value: number) =>
  value === 0 ? '0' : `${value > 0 ? '+' : '−'}${quantityText(Math.abs(value))}`

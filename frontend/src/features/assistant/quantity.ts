/** Ilość z pola: dodatnia, przecinek albo kropka, najwyżej 3 miejsca; `null` = nie da się jej wprowadzić. */
export function parseQuantity(text: string, maxDigits = 6) {
  const plain = text.trim().replace(',', '.')
  const [whole] = plain.split('.')
  const value = /^\d+(\.\d{1,3})?$/.test(plain) && whole.length <= maxDigits ? Number(plain) : 0
  return value > 0 ? value : null
}

/** Ilość do pola edycji, bez separatora tysięcy. */
export const quantityText = (value: number | null) =>
  value === null ? '' : value.toLocaleString('pl-PL', { maximumFractionDigits: 3, useGrouping: false })

export const formatNumber = (value: number) => value.toLocaleString('pl-PL', { maximumFractionDigits: 3 })

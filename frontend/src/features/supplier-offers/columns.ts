import { useState } from 'react'

import type { OfferSort } from '@/features/supplier-offers/api'

export type OfferColumn = 'price' | 'last' | 'difference' | 'rotation' | 'stock' | 'sale' | 'margin' | 'purchases'

export const OFFER_COLUMNS: Record<OfferColumn, { label: string; title?: string; sort?: OfferSort; right?: boolean }> =
  {
    price: { label: 'Oferta', title: 'Najniższa cena netto za sztukę, zł', sort: 'NET_PRICE', right: true },
    last: {
      label: 'Ostatni zakup',
      title: 'Cena netto za sztukę z naszej ostatniej dostawy, zł',
      sort: 'LAST_PRICE',
      right: true,
    },
    difference: { label: 'Różnica', title: 'Oferta wobec ostatniego zakupu', sort: 'DIFFERENCE', right: true },
    rotation: {
      label: 'Rotacja',
      title: 'Sprzedaż na tydzień w dniach, gdy towar był na stanie',
      sort: 'ROTATION',
      right: true,
    },
    stock: { label: 'Stan', sort: 'STOCK', right: true },
    sale: { label: 'Sprzedaż', title: 'Nasza cena sprzedaży brutto, zł', sort: 'SALE_PRICE', right: true },
    margin: { label: 'Marża', title: 'Marża przy zakupie po cenie z oferty', sort: 'MARGIN', right: true },
    purchases: { label: 'Zakupy sklepów', title: 'Ostatnie dostawy różnych dostawców z 6 miesięcy, netto zł' },
  }

const DEFAULT_COLUMNS = Object.keys(OFFER_COLUMNS) as OfferColumn[]
const STORAGE_KEY = 'intermanage.offerColumns'

/** Zapisana kolejność; kolumna dodana później staje na końcu, a usunięta znika. */
function readColumns(): OfferColumn[] {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? 'null')
    if (Array.isArray(value)) {
      const known = DEFAULT_COLUMNS.filter((column) => value.includes(column))
      known.sort((a, b) => value.indexOf(a) - value.indexOf(b))
      return [...known, ...DEFAULT_COLUMNS.filter((column) => !known.includes(column))]
    }
  } catch {
    // Brak localStorage albo zepsuty JSON.
  }
  return DEFAULT_COLUMNS
}

/** Kolejność kolumn zamawiacza, zapamiętana w tej przeglądarce. */
export function useOfferColumns() {
  const [columns, setColumns] = useState(readColumns)
  const save = (next: OfferColumn[]) => {
    setColumns(next)
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(next))
    } catch {
      // Tryb prywatny: kolejność działa do odświeżenia strony.
    }
  }
  const custom = columns.some((column, index) => column !== DEFAULT_COLUMNS[index])
  return { columns, save, custom, reset: () => save(DEFAULT_COLUMNS) }
}

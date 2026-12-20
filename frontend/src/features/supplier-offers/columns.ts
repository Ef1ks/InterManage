import { useState } from 'react'

import type { OfferSort } from '@/features/supplier-offers/api'

export type OfferColumn = 'price' | 'last' | 'difference' | 'rotation' | 'stock' | 'sale' | 'margin' | 'purchases'

/**
 * Szerokości w rem sumują się tak, żeby cała tabela mieściła się obok menu od 1280 px. `wide`: kolumna tylko przy
 * szerszej tabeli (na węższej te dane są w rozwinięciu wiersza).
 */
export const OFFER_COLUMNS: Record<
  OfferColumn,
  { label: string; title: string; width: string; sort?: OfferSort; right?: boolean; wide?: boolean }
> = {
  price: {
    label: 'Oferta',
    title: 'Najniższa cena netto za sztukę, zł',
    width: 'w-[6.25rem]',
    sort: 'NET_PRICE',
    right: true,
  },
  last: {
    label: 'Zakup',
    title: 'Cena netto za sztukę z naszej ostatniej dostawy, zł',
    width: 'w-[6.25rem]',
    sort: 'LAST_PRICE',
    right: true,
  },
  difference: {
    label: 'Różnica',
    title: 'Oferta wobec ostatniego zakupu',
    width: 'w-[5rem]',
    sort: 'DIFFERENCE',
    right: true,
  },
  rotation: {
    label: 'Rotacja',
    title: 'Sprzedaż na tydzień w dniach, gdy towar był na stanie',
    width: 'w-[5rem]',
    sort: 'ROTATION',
    right: true,
  },
  stock: { label: 'Stan', title: 'Nasz stan', width: 'w-[4rem]', sort: 'STOCK', right: true },
  sale: {
    label: 'Cena',
    title: 'Nasza cena sprzedaży brutto za sztukę, zł',
    width: 'w-[4.75rem]',
    sort: 'SALE_PRICE',
    right: true,
  },
  margin: {
    label: 'Marża',
    title: 'Marża przy zakupie po cenie z oferty',
    width: 'w-[4.25rem]',
    sort: 'MARGIN',
    right: true,
  },
  purchases: {
    label: 'Zakupy sklepów',
    title: 'Ostatnie dostawy różnych dostawców z 6 miesięcy, netto zł',
    width: 'w-[9rem]',
    wide: true,
  },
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

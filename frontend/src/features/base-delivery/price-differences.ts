import type { DataEntryRow } from '@/features/data-entry/rows'
import { printPostedFile } from '@/lib/api'

import { documentPrice } from './base-rows'

/** Wiersz wydruku różnic cen: aktualna cena sprzedaży z kartoteki i Cena BL (cena dla klienta z bonu bazy). */
export type PriceDifferenceLine = {
  itm8: string | null
  ean: string
  name: string
  brand: string
  purchasePrice: number
  vatRate: number
  salePrice: number
  suggestedPrice: number
}

/**
 * Wiersze z bonu bazy (weryfikacja warzyw i mięsa pakowanego we wprowadzaniu danych), których aktualna cena sprzedaży
 * różni się od Ceny BL. Cena sprzedaży to cena z kartoteki z chwili wczytania, bo „Ustaw ceny sugerowane” podmienia
 * cenę w tabeli na cenę BL; nowe artykuły (bez ceny w kartotece) są pomijane.
 */
export function priceDifferenceLines(rows: DataEntryRow[]): PriceDifferenceLine[] {
  const lines: PriceDifferenceLine[] = []
  for (const row of rows) {
    if (!row.base || !row.known) continue
    const suggested = documentPrice(row)
    const sale = row.catalog ? row.catalog.salePrice : row.salePrice
    if (suggested === null || sale == null || sale <= 0) continue
    if (row.unitNet === null || row.vatPercent === null) continue
    if (Math.abs(sale - suggested) < 0.005) continue
    lines.push({
      itm8: row.itm8,
      ean: row.ean,
      name: row.name,
      brand: row.brand,
      purchasePrice: row.unitNet,
      vatRate: row.vatPercent,
      salePrice: sale,
      suggestedPrice: suggested,
    })
  }
  return lines
}

export function printPriceDifferences(
  storeId: string,
  document: { number: string | null; date: string | null },
  lines: PriceDifferenceLine[],
) {
  return printPostedFile(`/stores/${storeId}/base-deliveries/price-differences/pdf`, {
    number: document.number,
    date: document.date,
    title: 'Weryfikacja dostawy z bazy',
    lines,
  })
}

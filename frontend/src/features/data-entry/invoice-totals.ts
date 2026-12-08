import { formatMoney } from '@/features/documents/format'
import type { DraftInvoice } from '@/store/dataEntryDraftSlice'

import { type DataEntryRow, netValue, serviceKind } from './rows'

/** Różnica do 2 gr to zaokrąglenia cen jednostkowych, nie błąd ilości. */
export const TOTALS_TOLERANCE = 0.02

const round2 = (value: number) => Math.round((value + Number.EPSILON) * 100) / 100

/**
 * Sumy tabeli (wszystkie wiersze, z kaucjami i dostawą, bo są na fakturze) i, gdy jest faktura z sumami, różnice
 * tabela − faktura. Program sklepu nie przyjmie dokumentu z błędną ilością, więc różnicę widać od razu nad tabelą,
 * a zapis pliku XML o nią pyta (nie blokuje).
 */
export type InvoiceTotals = {
  net: number
  vat: number
  /** Netto + VAT tabeli i faktury (gdy faktura ma obie sumy). */
  gross: number
  invoiceGross: number | null
  grossDiff: number | null
  /** Ilość razem i wartość w cenach sprzedaży brutto: same artykuły, bez kaucji i dostawy. */
  quantity: number
  saleValue: number
  /** Marża % całej tabeli od sprzedaży brutto (artykuły z ilością, ceną netto, VAT i ceną sprzedaży). */
  margin: number | null
  invoiceNet: number | null
  invoiceVat: number | null
  netDiff: number | null
  vatDiff: number | null
  mismatch: boolean
}

export function invoiceTotals(rows: DataEntryRow[], invoice: DraftInvoice | null): InvoiceTotals {
  let net = 0
  let quantity = 0
  let saleValue = 0
  // Marża tabeli: sprzedaż netto − zakup, w procentach sprzedaży brutto (jak marża wiersza).
  let marginSaleGross = 0
  let marginSaleNet = 0
  let marginPurchase = 0
  // VAT liczony od sumy netto w każdej stawce, jak w podsumowaniu faktury.
  const byRate = new Map<number, number>()
  for (const row of rows) {
    if (serviceKind(row) === null && row.quantity !== null) {
      quantity += row.quantity
      if (row.salePrice !== null) saleValue += row.quantity * row.salePrice
      if (row.salePrice !== null && row.salePrice > 0 && row.unitNet !== null && row.vatPercent !== null) {
        marginSaleGross += row.quantity * row.salePrice
        marginSaleNet += (row.quantity * row.salePrice) / (1 + row.vatPercent / 100)
        marginPurchase += row.quantity * row.unitNet
      }
    }
    const value = netValue(row)
    if (value === null) continue
    net += value
    if (row.vatPercent !== null) byRate.set(row.vatPercent, (byRate.get(row.vatPercent) ?? 0) + value)
  }
  const vat = [...byRate].reduce((sum, [rate, value]) => sum + round2((value * rate) / 100), 0)
  const invoiceNet = invoice?.netTotal ?? null
  const invoiceVat = invoice?.vatTotal ?? null
  const netDiff = invoiceNet === null ? null : round2(net - invoiceNet)
  const vatDiff = invoiceVat === null ? null : round2(vat - invoiceVat)
  const gross = round2(round2(net) + vat)
  const invoiceGross = invoiceNet === null || invoiceVat === null ? null : round2(invoiceNet + invoiceVat)
  return {
    net: round2(net),
    vat: round2(vat),
    gross,
    invoiceGross,
    grossDiff: invoiceGross === null ? null : round2(gross - invoiceGross),
    quantity: Math.round(quantity * 1000) / 1000,
    saleValue: round2(saleValue),
    margin: marginSaleGross > 0 ? ((marginSaleNet - marginPurchase) / marginSaleGross) * 100 : null,
    invoiceNet,
    invoiceVat,
    netDiff,
    vatDiff,
    mismatch: differs(netDiff) || differs(vatDiff),
  }
}

export const differs = (diff: number | null) => diff !== null && Math.abs(diff) > TOTALS_TOLERANCE

/** Suma dwóch faktur w jednej tabeli (dopisanie); brak sumy w którejkolwiek daje brak. */
export const addTotals = (a: number | null | undefined, b: number | null) =>
  a === null || a === undefined || b === null ? null : round2(a + b)

/** Różnica ze znakiem (+ tabela ma więcej niż faktura). */
export const signedMoney = (value: number) => `${value > 0 ? '+' : ''}${formatMoney(value)}`

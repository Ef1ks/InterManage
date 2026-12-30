import { formatMacroQuantity } from './correction-macro'
import { mergedArticleLines } from './duplicates'
import { transferEanLines, transferFinishLines, transferQuantityLines, transferStartLines } from './mercalys-macro'
import type { DataEntryRow } from './rows'

/**
 * Makro „Przeniesienie” dla odtwarzacza AutoHotkey (InterClicker, Alt+E czyta schowek linia po linii, jak „Makro korekty”):
 * od otwarcia Mercalys, przez Przesunięcie stanu i wszystkie artykuły (EAN, Enter, ilość, Enter), do przycisku
 * przeniesienia, dwóch pytań i schowania programu. Czasy w ms, poprawiamy je tylko tutaj.
 */
export const TRANSFER_MACRO_CONFIG = {
  /** Po wczytaniu strony z artykułem (na samą stronę makro czeka osobno), przed ilością. */
  afterEan: 300,
  /** Po przyjęciu ilości, przed kolejnym EAN-em. */
  afterQuantity: 300,
} as const

/** `name` tylko do pokazania przed zleceniem. */
export type TransferMacroItem = { ean: string; quantity: number; name?: string }

/**
 * EAN-y i ilości z tabeli, po kolei, ze znakiem; ten sam artykuł w kilku wierszach zawsze jako jedna pozycja. Pominięty
 * jest tylko wiersz bez EAN-u, z kodem zastępczym z faktury, z kodem innym niż do 13 cyfr (tyle mieści pole) albo bez
 * ilości: kolejne klawisze trafiłyby w złe pola.
 */
export function planTransferMacro(rows: Pick<DataEntryRow, 'ean' | 'eanFallback' | 'itm8' | 'quantity' | 'name'>[]) {
  const items: (TransferMacroItem & Pick<DataEntryRow, 'itm8'>)[] = []
  for (const row of rows) {
    if (/^\d{1,13}$/.test(row.ean) && !row.eanFallback && row.quantity) {
      items.push({ ean: row.ean, itm8: row.itm8, quantity: row.quantity, name: row.name })
    }
  }
  return { items: mergedArticleLines(items), skipped: rows.length - items.length }
}

/** Skrypt makra; linie z `#` odtwarzacz pomija. CRLF jak w Windows. */
export function buildTransferMacro(items: TransferMacroItem[]) {
  const c = TRANSFER_MACRO_CONFIG
  const out = [`# Przeniesienie: ${items.length} poz.`, ...transferStartLines()]
  for (const item of items) {
    out.push(
      `# EAN ${item.ean}`,
      ...transferEanLines(item.ean),
      `SLEEP|${c.afterEan}`,
      ...transferQuantityLines(formatMacroQuantity(item.quantity)),
      `SLEEP|${c.afterQuantity}`,
    )
  }
  out.push(...transferFinishLines())
  return out.join('\r\n') + '\r\n'
}

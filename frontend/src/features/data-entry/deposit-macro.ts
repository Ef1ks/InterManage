import type { DepositKind } from '@/lib/types'

import type { DataEntryRow } from './rows'

/** `ai`: AI uznało artykuł za artykuł z kaucją (na start zaznaczony); `inCatalog`: artykuł z kartoteki. */
export type DepositItem = { ean: string; name: string; invoiceName: string | null; ai: boolean; inCatalog: boolean }

type DepositRow = Pick<DataEntryRow, 'ean' | 'eanFallback' | 'name' | 'invoiceName' | 'known' | 'itm8' | 'suggestion'>

/**
 * Artykuły z prawdziwym EAN-em, każdy raz, najpierw te, które AI oznaczyło kaucją. Kody zastępcze z faktury się nie
 * liczą (makro szuka karty po EAN-ie).
 */
export function depositItems(rows: DepositRow[]): DepositItem[] {
  const items = new Map<string, DepositItem>()
  for (const row of rows) {
    if (row.eanFallback || !/^\d{1,14}$/.test(row.ean)) continue
    const ai = row.suggestion?.deposit === true
    const current = items.get(row.ean)
    if (current) {
      current.ai ||= ai
      continue
    }
    items.set(row.ean, {
      ean: row.ean,
      name: row.name,
      invoiceName: row.invoiceName,
      ai,
      inCatalog: row.known && row.itm8 !== null,
    })
  }
  const all = [...items.values()]
  return [...all.filter((item) => item.ai), ...all.filter((item) => !item.ai)]
}

/** Słowa w nazwie z faktury i nazwie rodzaju kaucji z listy opakowań zwrotnych. */
const KIND_WORDS: { item: RegExp; kind: RegExp }[] = [
  { item: /PUSZ|\bCAN\b|\bPSZ\b/, kind: /PUSZ/ },
  { item: /\bPET\b|PLAST|\bBUT\.?\s*PL/, kind: /PET|PLAST/ },
  { item: /SZK[ŁL]|\bSZKL|\bBUT\.?\s*SZ|\bBZW\b|ZWROTN/, kind: /SZK[ŁL]|BUTELKA/ },
]

/**
 * Podpowiedź kodu kaucji z nazwy (z faktury i naszej): puszka, PET, szkło dopasowane do nazwy rodzaju z listy
 * opakowań zwrotnych; bez trafienia `fallback` (wybór dla całej listy).
 */
export function guessDeposit(item: DepositItem, kinds: DepositKind[], fallback: number | null): number | null {
  const name = `${item.invoiceName ?? ''} ${item.name}`.toUpperCase()
  for (const words of KIND_WORDS) {
    if (!words.item.test(name)) continue
    const kind = kinds.find((candidate) => words.kind.test(candidate.name.toUpperCase()) && candidate.value > 0)
    if (kind) return kind.code
  }
  return fallback
}

/** Etykieta kodu kaucji: „70 · KAUCJA PUSZKA METALOWA · 0,50 zł”. */
export function depositKindLabel(kind: DepositKind) {
  return `${kind.code} · ${kind.name} · ${kind.value.toLocaleString('pl-PL', { minimumFractionDigits: 2 })} zł`
}

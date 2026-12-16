import { type ProFile, type ProLine, uniqueProFileName } from '@/features/leaflet/leaflet-rows'
import type { PromoRow, PromoSetupDraft, PromoTile } from '@/store/promoSetupDraftSlice'
import { marginOf } from '@/lib/margin'

export const codeKey = (code: string) => code.replace(/^0+/, '')

/** Cena po przecenie o {@code discount} % od ceny zwykłej, do grosza; {@code null} bez ceny zwykłej. */
export function discountedPrice(regularPrice: number | null, discount: number) {
  return regularPrice === null ? null : Math.round(regularPrice * (100 - discount)) / 100
}

/** Cena zakupu netto artykułu: z faktury, z której go wczytano, a bez niej z ostatniego przyjęcia. */
export const purchasePriceOf = ({ article, invoicePurchase }: PromoRow) =>
  invoicePurchase?.price ?? article?.lastPurchasePrice ?? null

/** Marża % od sprzedaży brutto przy cenie promocji i cenie zakupu ({@link purchasePriceOf}). */
export function promoMargin(row: PromoRow) {
  const { article, price } = row
  const purchase = purchasePriceOf(row)
  if (!article || price === null || price <= 0 || article.vatPercent === null || purchase === null) return null
  return marginOf(price, article.vatPercent, purchase)
}

/** Kafelek z artykułami i pełnym okresem daje plik. */
export const hasPeriod = (tile: PromoTile) => tile.dateTo !== '' && tile.dateTo >= tile.dateFrom

/** Tryb makra: początek operacji, nie wcześniej niż dziś ({@code today} RRRR-MM-DD). */
export const macroStartOf = (tile: PromoTile, today: string) =>
  tile.macroStart && tile.macroStart > today ? tile.macroStart : today

/** Tryb makra: błąd końca promocji artykułu, {@code null} gdy koniec jest i nie wypada przed początkiem. */
export function rowEndError(tile: PromoTile, row: PromoRow) {
  if (!row.dateTo) return 'Wybierz koniec promocji'
  return row.dateTo < tile.dateFrom ? 'Koniec przed początkiem promocji' : null
}

/** Tryb makra: powód, dla którego promocji nie da się jeszcze ustawić, albo {@code null}. */
/** Wiersze, które trafiają do makra, w jego kolejności (numer artykułu w makrze = miejsce na tej liście). */
export const macroRows = (tile: PromoTile) =>
  tile.rows.filter((row) => row.article?.ean && row.price !== null && row.dateTo)

export function macroBlocked(tile: PromoTile) {
  const articles = tile.rows.filter((row) => row.article)
  if (articles.length === 0) return 'Dodaj artykuły do promocji'
  if (!tile.dateFrom) return 'Wybierz początek promocji'
  const unknown = tile.rows.length - articles.length
  if (unknown > 0) return `Usuń kody spoza kartoteki: ${unknown}`
  const withoutPrice = articles.filter((row) => row.price === null || row.price <= 0).length
  if (withoutPrice > 0) return `Bez ceny promocji: ${withoutPrice}`
  const badEnd = articles.filter((row) => rowEndError(tile, row)).length
  if (badEnd > 0) return `Bez poprawnego końca promocji: ${badEnd}`
  return null
}

const tariff = (operation: string, tile: PromoTile) => `${operation}${String(tile.number).padStart(2, '0')}`

export const tileTariff = (draft: PromoSetupDraft, tile: PromoTile) => tariff(draft.operation, tile)

function tileFile(operation: string, tile: PromoTile, names: Set<string>): ProFile {
  const byEan = new Map<string, ProLine>()
  const conflicts = new Set<string>()
  const withoutProduct: { name: string }[] = []
  const withoutPrice: { name: string }[] = []
  for (const row of tile.rows) {
    const { article, price } = row
    if (!article?.ean) withoutProduct.push({ name: article?.name ?? row.code })
    else if (price === null || price <= 0) withoutPrice.push({ name: article.name ?? article.ean })
    else {
      const key = codeKey(article.ean)
      const known = byEan.get(key)
      if (!known) byEan.set(key, { ean: article.ean.slice(-13), price, name: article.name ?? article.ean })
      else if (Math.abs(known.price - price) >= 0.005) conflicts.add(known.name)
    }
  }
  return {
    dateFrom: tile.dateFrom,
    dateTo: tile.dateTo,
    fileName: uniqueProFileName(tile.dateFrom, tile.dateTo, names),
    tariff: tariff(operation, tile),
    lines: [...byEan.values()],
    withoutProduct,
    withoutPrice,
    conflicts: [...conflicts],
  }
}

/**
 * Pliki .PRO kafelków z artykułami i okresem, pod id kafelka. Nazwy liczone razem dla wszystkich, żeby kafelki
 * z tym samym okresem nie nadpisały sobie pliku także przy zapisie po jednym.
 */
export function promoFiles(draft: PromoSetupDraft) {
  const names = new Set<string>()
  return new Map(
    draft.tiles
      .filter((tile) => tile.rows.length > 0 && hasPeriod(tile))
      .map((tile) => [tile.id, tileFile(draft.operation, tile, names)]),
  )
}

/** Kod z pola: tekst z pierwszej kolumny każdej wklejonej linii (Excel), bez pustych. */
export const pastedCodes = (text: string) =>
  text
    .split(/\r?\n/)
    .map((line) => line.split('\t')[0].trim())
    .filter(Boolean)

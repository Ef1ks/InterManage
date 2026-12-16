import { isInvoicedPerKg, withoutMeasure } from '@/lib/loose-goods'
import type { NomenclatureItem, PriceRoundingRule, SaleUnit } from '@/lib/types'

import {
  type DataEntryRow,
  type Pricing,
  blMargin,
  blMarginDiff,
  blPriceDiff,
  depositLabel,
  isLooseRow,
  marginPercent,
  netValue,
  normalizeBrand,
  normalizeName,
  paddedScaleCode,
  priceForMargin,
  purchasePerPiece,
  roundUnitNet,
  suggestedPrice,
  withCatalogProduct,
  withMeasure,
} from './rows'

export type ColumnKey =
  | 'ean'
  | 'quantity'
  | 'unitNet'
  | 'name'
  | 'brand'
  | 'value'
  | 'vat'
  | 'salePrice'
  | 'margin'
  | 'suggestedPrice'
  | 'region'
  | 'family'
  | 'subfamily'
  | 'unit'
  | 'netContent'
  | 'stock'
  | 'rotation'
  | 'itm8'
  | 'deposit'
  | 'blMargin'
  | 'blPriceDiff'
  | 'blMarginDiff'

/** text/number: edycja w komórce; nomenclature/unit: lista do wyboru; computed: tylko do odczytu. */
export type ColumnKind = 'text' | 'number' | 'nomenclature' | 'unit' | 'computed'

export type Column = {
  key: ColumnKey
  header: string
  /** Pełna nazwa kolumny, gdy nagłówek jest skrócony. */
  title?: string
  /** Szerokość w em czcionki tabeli: tabela zmniejsza czcionkę, żeby zmieścić się na szerokość ekranu. */
  width: number
  align?: 'right'
  kind: ColumnKind
}

/** Kolumny w kolejności z pliku Excel. Nazwa mieści 30 znaków, nomenklatura skraca się (pełna w podpowiedzi). */
export const COLUMNS: Column[] = [
  // 13 cyfr (8em) i przycisk przypięcia w rem, więc zapas liczony dla najmniejszej czcionki tabeli.
  { key: 'ean', header: 'EAN', width: 11.5, kind: 'text' },
  { key: 'quantity', header: 'Ilość', width: 4.5, align: 'right', kind: 'number' },
  { key: 'unitNet', header: 'Cena netto', width: 6, align: 'right', kind: 'number' },
  { key: 'name', header: 'Nazwa', width: 21.5, kind: 'text' },
  { key: 'brand', header: 'Marka', width: 8, kind: 'text' },
  {
    key: 'value',
    header: 'Wartość',
    title: 'Wartość netto: wpisana zmienia cenę netto (wartość / ilość)',
    width: 7,
    align: 'right',
    kind: 'number',
  },
  { key: 'vat', header: 'VAT', width: 7, align: 'right', kind: 'number' },
  { key: 'salePrice', header: 'Cena sprz.', title: 'Cena sprzedaży brutto', width: 7, align: 'right', kind: 'number' },
  {
    key: 'margin',
    header: 'Marża',
    title: 'Marża % od sprzedaży brutto: wpisana ustawia cenę sprzedaży (z zaokrągleniem cen z ustawień)',
    width: 7,
    align: 'right',
    kind: 'number',
  },
  {
    key: 'suggestedPrice',
    header: 'Cena sug.',
    title:
      'Cena sugerowana: cena sprzedaży brutto, przy której artykuł osiąga marżę wymaganą na nomenklaturze albo stałą marżę dostawcy',
    width: 6,
    align: 'right',
    kind: 'computed',
  },
  { key: 'region', header: 'Rejon', width: 4.5, kind: 'nomenclature' },
  { key: 'family', header: 'Rodzina', width: 5, kind: 'nomenclature' },
  { key: 'subfamily', header: 'Podrodz.', title: 'Podrodzina', width: 6, kind: 'nomenclature' },
  { key: 'unit', header: 'Rodzaj', title: 'Rodzaj sprzedaży', width: 4.5, kind: 'unit' },
  { key: 'netContent', header: 'Waga', width: 5, align: 'right', kind: 'number' },
  // Na końcu, żeby wklejanie kolumn z Excela trafiało tam, gdzie wcześniej.
  {
    key: 'stock',
    header: 'Stan',
    title: 'Stan magazynowy z ostatniego raportu kartoteki',
    width: 5,
    align: 'right',
    kind: 'computed',
  },
  {
    key: 'rotation',
    header: 'Rotacja',
    title: 'Rotacja z ostatniego raportu kartoteki',
    width: 5,
    align: 'right',
    kind: 'computed',
  },
]

/**
 * Kolumny „Dostawy z bazy”: jak we wprowadzaniu danych, a do tego ITM8 z pliku (za EAN-em) i kaucja z pliku (za
 * VAT-em). EAN zostaje pierwszy, bo tabela przykleja pierwszą kolumnę i skanuje w niej kody.
 */
export const BASE_COLUMNS: Column[] = COLUMNS.flatMap((column) => {
  if (column.key === 'ean')
    return [column, { key: 'itm8', header: 'ITM8', title: 'ITM8 z dokumentu bazy', width: 5.5, kind: 'computed' }]
  if (column.key === 'vat')
    return [column, { key: 'deposit', header: 'Kaucja', title: 'Kaucja z dokumentu bazy', width: 5, kind: 'computed' }]
  return [column]
})

/**
 * Kolumny wprowadzania danych z wierszami z bonu bazy (weryfikacja warzyw i mięsa pakowanego): cena sugerowana to
 * Cena BL (cena dla klienta z bonu), a za nią marża przy Cenie BL i różnice ceny oraz marży (tabela − BL).
 */
export const VERIFY_COLUMNS: Column[] = COLUMNS.flatMap((column) => {
  if (column.key !== 'suggestedPrice') return [column]
  return [
    { ...column, header: 'Cena BL', title: 'Cena BL: cena dla klienta z dokumentu bazy (sugerowana)' },
    {
      key: 'blMargin',
      header: 'Marża BL',
      title: 'Marża % przy Cenie BL (od sprzedaży brutto)',
      width: 6.5,
      align: 'right',
      kind: 'computed',
    },
    {
      key: 'blPriceDiff',
      header: 'Różn. ceny',
      title: 'Cena sprzedaży − Cena BL: czerwona, gdy sprzedajemy taniej, niż sugeruje baza',
      width: 6.5,
      align: 'right',
      kind: 'computed',
    },
    {
      key: 'blMarginDiff',
      header: 'Różn. marży',
      title: 'Marża − marża przy Cenie BL, w punktach procentowych',
      width: 6.5,
      align: 'right',
      kind: 'computed',
    },
  ]
})

/**
 * Kolumny „Protokołów”: okrojona tabela dla pracowników, bez cen i nomenklatury do zmiany. Edytuje się tylko EAN
 * i ilość; nazwa i rejon są z kartoteki (tylko do odczytu), stan i rotacja jak we wprowadzaniu danych.
 */
export const PROTOCOL_COLUMNS: Column[] = [
  { key: 'ean', header: 'EAN', width: 10, kind: 'text' },
  { key: 'quantity', header: 'Ilość', width: 5, align: 'right', kind: 'number' },
  { key: 'name', header: 'Nazwa', width: 24, kind: 'computed' },
  { key: 'region', header: 'Rejon', title: 'Rejon nomenklatury', width: 4.5, kind: 'computed' },
  ...COLUMNS.filter((column) => column.key === 'stock' || column.key === 'rotation'),
]

export const UNITS: SaleUnit[] = ['kg', 'L', 'szt.']

export type NomenclatureKey = 'region' | 'family' | 'subfamily'

/** Długość kodu na poziomie: rejon 2, rodzina 4, podrodzina 6 cyfr. */
export const LEVEL_LENGTH: Record<NomenclatureKey, number> = { region: 2, family: 4, subfamily: 6 }

/** Kod nomenklatury kolumny dla wiersza: z podrodziny albo z wybranego wcześniej rejonu / rodziny. */
export function levelCode(row: DataEntryRow, key: ColumnKey) {
  const length = LEVEL_LENGTH[key as NomenclatureKey]
  const code = row.subfamilyCode ?? row.nomenclaturePrefix ?? null
  return code !== null && code.length >= length ? code.slice(0, length) : null
}

/**
 * Własne cyfry poziomu w kolumnie: rejon 66, rodzina 10, podrodzina 17 (z kodu 661017). Tylko je widać w komórce
 * i kopiuje się je do schowka, jak w arkuszach sklepu.
 */
export function levelDigits(row: DataEntryRow, key: NomenclatureKey) {
  const code = levelCode(row, key)
  return code === null ? null : code.slice(-2)
}

/** Kod wyższego poziomu, którego dzieci pokazuje lista kolumny ({@code null} = cała nomenklatura). */
export function levelScope(row: DataEntryRow, key: NomenclatureKey) {
  return key === 'region' ? null : levelCode(row, key === 'family' ? 'region' : 'family')
}

export type Names = Map<string, string>

export function nomenclatureNames(items: NomenclatureItem[] | undefined): Names {
  return new Map((items ?? []).map((item) => [item.code, item.name]))
}

export function pricingOf(
  items: NomenclatureItem[] | undefined,
  rounding: PriceRoundingRule[] | undefined,
  supplierPrice: number | null = null,
): Pricing {
  return {
    required: new Map(
      (items ?? []).flatMap((item) =>
        item.requiredMargin === null ? [] : [[item.code, item.requiredMargin] as const],
      ),
    ),
    rounding: rounding ?? [],
    supplierPrice,
  }
}

// Formatery są drogie w tworzeniu, a filtry i sortowanie wołają cellText dla każdej komórki tabeli.
const plainFormats = new Map<number, Intl.NumberFormat>()
const plainNumber = (value: number | null, digits = 4) => {
  if (value === null) return ''
  let format = plainFormats.get(digits)
  if (!format) {
    format = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: digits, useGrouping: false })
    plainFormats.set(digits, format)
  }
  return format.format(value)
}
const netContentFormat = new Intl.NumberFormat('pl-PL', {
  minimumFractionDigits: 3,
  maximumFractionDigits: 3,
  useGrouping: false,
})

/** Wartość komórki jako tekst: do kopiowania (TSV dla Excela) i jako start edycji. */
export function cellText(row: DataEntryRow, key: ColumnKey, pricing: Pricing): string {
  switch (key) {
    case 'ean':
      return row.ean
    case 'quantity':
      return plainNumber(row.quantity, 3)
    case 'unitNet':
      // Pełna cena (do 8 miejsc), żeby skopiowana i wklejona z powrotem nie traciła groszy w wartości.
      return plainNumber(row.unitNet, 8)
    case 'name':
      return row.name
    case 'brand':
      return row.brand
    case 'value':
      return plainNumber(netValue(row), 2)
    case 'vat':
      return plainNumber(row.vatPercent, 2)
    case 'salePrice':
      return plainNumber(row.salePrice, 2)
    case 'margin': {
      const margin = marginPercent(row)
      return plainNumber(margin === null ? null : Math.round(margin * 10) / 10, 1)
    }
    case 'suggestedPrice':
      return plainNumber(suggestedPrice(row, pricing), 2)
    case 'stock':
      return plainNumber(row.stock ?? null, 3)
    case 'rotation':
      return plainNumber(row.rotation ?? null, 3)
    case 'itm8':
      return row.base?.itm8 ?? row.itm8 ?? ''
    case 'deposit':
      return depositLabel(row.base?.deposit) ?? ''
    case 'blMargin': {
      const margin = blMargin(row)
      return plainNumber(margin === null ? null : Math.round(margin * 10) / 10, 1)
    }
    case 'blPriceDiff':
      return plainNumber(blPriceDiff(row), 2)
    case 'blMarginDiff': {
      const diff = blMarginDiff(row)
      return plainNumber(diff === null ? null : Math.round(diff * 10) / 10, 1)
    }
    case 'region':
    case 'family':
    case 'subfamily': {
      return levelDigits(row, key) ?? ''
    }
    case 'unit':
      return row.unit
    case 'netContent':
      return netContentFormat.format(row.netContent)
  }
}

/** Liczba wpisana albo wklejona: przecinek lub kropka, spacje, "zł" i "%" pomijane; pusta = null, błędna = undefined. */
export function parseNumber(text: string): number | null | undefined {
  const normalized = text.replace(/[\s ]/g, '').replace(/zł|%/gi, '').replace(',', '.')
  if (normalized === '') return null
  return /^-?\d+(\.\d+)?$/.test(normalized) ? Number(normalized) : undefined
}

export function parseUnit(text: string): SaleUnit | undefined {
  const value = text.trim().toLowerCase()
  if (value === 'kg' || value === 'a.wa') return 'kg'
  if (value === 'l' || value === 'litr' || value === 'litry') return 'L'
  if (value.startsWith('szt')) return 'szt.'
  return undefined
}

export type CellResult = { row: DataEntryRow; eanChanged?: boolean } | { error: string }

/** Wpisany albo wklejony tekst w komórce; zmiana rodzaju albo wagi przepisuje miarę w nazwie nowego artykułu. */
/**
 * Wpisany tekst do wiersza. {@code rounding}: przedziały zaokrąglania cen, z którymi marża wpisana w tabeli zamienia
 * się w cenę sprzedaży.
 */
export function applyText(
  row: DataEntryRow,
  key: ColumnKey,
  text: string,
  names: Names,
  rounding: PriceRoundingRule[] = [],
): CellResult {
  const trimmed = text.trim()
  switch (key) {
    case 'ean': {
      // Kod spoza EAN-u z faktury (indeks, nazwa) zatwierdzony bez zmian zostaje, choć nie jest liczbą.
      if (trimmed === row.ean) return { row }
      const digits = paddedScaleCode(trimmed.replace(/[\s-]/g, ''))
      if (digits !== '' && !/^\d{1,14}$/.test(digits)) return { error: 'EAN to do 14 cyfr' }
      if (digits === row.ean) return { row }
      return {
        row:
          digits === ''
            ? withCatalogProduct({ ...row, ean: '', eanFallback: null }, null)
            : { ...row, ean: digits, eanFallback: null },
        eanChanged: true,
      }
    }
    case 'quantity':
    case 'unitNet':
    case 'vat':
    case 'salePrice': {
      const value = parseNumber(trimmed)
      if (value === undefined) return { error: 'Wpisz liczbę' }
      if (value !== null && value < 0 && key !== 'quantity') return { error: 'Wartość nie może być ujemna' }
      if (key === 'vat' && value !== null && value > 100) return { error: 'Stawka VAT to 0-100%' }
      const field = key === 'vat' ? 'vatPercent' : key
      return { row: { ...row, [field]: value } }
    }
    case 'netContent': {
      const value = parseNumber(trimmed)
      if (value === undefined || value === null || value <= 0) return { error: 'Waga musi być większa od zera' }
      if (row.unit === 'szt.' && value !== 1) return { error: 'Przy sztukach waga to zawsze 1' }
      const netContent = Math.round(value * 1000) / 1000
      return { row: remeasured({ ...row, netContent, edited: { ...row.edited, netContent: true } }) }
    }
    case 'unit': {
      const unit = parseUnit(trimmed)
      if (!unit) return { error: 'Rodzaj sprzedaży: kg, L albo szt.' }
      return { row: withUnit(row, unit) }
    }
    case 'name':
      return {
        row: { ...row, name: normalizeName(trimmed), nameFromInvoice: false, edited: { ...row.edited, name: true } },
      }
    case 'brand':
      return { row: { ...row, brand: normalizeBrand(trimmed), edited: { ...row.edited, brand: true } } }
    case 'region':
    case 'family':
    case 'subfamily': {
      if (trimmed === '') return { row: withSubfamily(row, null) }
      // Dwie cyfry to własny numer poziomu (rodzina 10 w rejonie z wiersza); pełny kod też przechodzi. Wklejone
      // „66 10 17” w trzy kolumny składa się po kolei: rejon, potem jego rodzina, potem jej podrodzina.
      const length = LEVEL_LENGTH[key]
      const digits = /^\d+/.exec(trimmed.replace(/\s/g, ''))?.[0]
      const scope = levelScope(row, key)
      if (digits?.length === 2 && key !== 'region' && scope === null) {
        return { error: `Najpierw wybierz ${key === 'family' ? 'rejon' : 'rodzinę'}` }
      }
      const code =
        digits?.length === 2 && scope !== null
          ? scope + digits
          : digits && digits.length >= length
            ? digits.slice(0, length)
            : undefined
      if (!code || !names.has(code)) {
        return {
          error: `Nieznany kod: wpisz 2 cyfry ${key === 'region' ? 'rejonu' : key === 'family' ? 'rodziny' : 'podrodziny'}`,
        }
      }
      return { row: withNomenclature(row, code) }
    }
    case 'value': {
      // Wartość z faktury przepisana wprost: cena netto = wartość / ilość, do 8 miejsc (jak w pliku XML).
      const value = parseNumber(trimmed)
      if (value === undefined || value === null) return { error: 'Wpisz liczbę' }
      if (row.quantity === null || row.quantity === 0) return { error: 'Najpierw wpisz ilość' }
      const unitNet = roundUnitNet(value / row.quantity)
      if (unitNet < 0) return { error: 'Wartość musi mieć ten sam znak co ilość' }
      return { row: { ...row, unitNet } }
    }
    case 'margin': {
      // Marża wpisana ręcznie daje cenę sprzedaży z tą marżą, zaokrągloną jak cena sugerowana (więc marża po
      // zaokrągleniu bywa trochę wyższa od wpisanej).
      if (trimmed === '') return { row }
      const margin = parseNumber(trimmed)
      if (margin === undefined || margin === null) return { error: 'Wpisz marżę w %' }
      if (purchasePerPiece(row) === null) return { error: 'Najpierw wpisz cenę netto' }
      if (row.vatPercent === null) return { error: 'Najpierw wpisz VAT' }
      const salePrice = priceForMargin(row, margin, rounding)
      if (salePrice === null || salePrice <= 0) return { error: 'Takiej marży nie da się osiągnąć' }
      return { row: { ...row, salePrice } }
    }
    case 'suggestedPrice':
    case 'stock':
    case 'rotation':
    case 'itm8':
    case 'deposit':
    case 'blMargin':
    case 'blPriceDiff':
    case 'blMarginDiff':
      return { row }
  }
}

/** Podrodzina wybrana przez człowieka: propozycja AI zostaje zatwierdzona. */
export function withSubfamily(row: DataEntryRow, code: string | null): DataEntryRow {
  return withLooseName({
    ...row,
    subfamilyCode: code,
    nomenclaturePrefix: null,
    edited: { ...row.edited, subfamilyCode: true },
    suggestion: row.suggestion ? { ...row.suggestion, confirmed: code !== null } : null,
  })
}

/** Nowy artykuł na luz traci gramaturę z nazwy, której nikt nie poprawiał; z faktury w kg sprzedaje się kilogram. */
function withLooseName(row: DataEntryRow): DataEntryRow {
  if (row.known || row.nameFromInvoice || row.edited.name || row.name === '' || !isLooseRow(row)) return row
  const perKg = isInvoicedPerKg(row.invoiceUnit) && !row.edited.unit && !row.edited.netContent
  return { ...row, name: withoutMeasure(row.name), ...(perKg ? { unit: 'kg', netContent: 1 } : {}) }
}

/**
 * Kod wybrany w kolumnie nomenklatury. Podrodzina jest ostateczna; rejon albo rodzina zgodne z obecną nomenklaturą
 * niczego nie zmieniają, a inne czyszczą podrodzinę i zawężają kolejną listę.
 */
export function withNomenclature(row: DataEntryRow, code: string): DataEntryRow {
  if (code.length === 6) return withSubfamily(row, code)
  if ((row.subfamilyCode ?? row.nomenclaturePrefix ?? '').startsWith(code)) return row
  return { ...withSubfamily(row, null), nomenclaturePrefix: code }
}

export function withUnit(row: DataEntryRow, unit: SaleUnit): DataEntryRow {
  if (unit === row.unit) return row
  const netContent = unit === 'szt.' ? 1 : row.netContent
  return remeasured({ ...row, unit, netContent, edited: { ...row.edited, unit: true, netContent: true } })
}

/**
 * Miara w nazwie idzie za rodzajem i wagą tylko w nazwie, której nikt nie poprawiał, i nie przy sztukach: chleb
 * 500G sprzedawany na sztuki zostaje z gramaturą, a zła miara od AI nie przestawia nazwy przy poprawianiu rodzaju.
 */
function remeasured(row: DataEntryRow): DataEntryRow {
  if (row.known || row.name === '' || row.edited.name || row.unit === 'szt.' || isLooseRow(row)) return row
  return { ...row, name: withMeasure(row.name, row.unit, row.netContent) }
}

/** Czy komórkę da się wyczyścić klawiszem Delete (rodzaju, wagi, wartości netto i wartości liczonych nie). */
export function clearable(key: ColumnKey) {
  return (
    COLUMNS.find((column) => column.key === key)?.kind !== 'computed' &&
    key !== 'unit' &&
    key !== 'itm8' &&
    key !== 'deposit' &&
    key !== 'netContent' &&
    key !== 'value' &&
    key !== 'margin'
  )
}

// ---------- schowek: TSV jak w Excelu

export function parseTsv(text: string): string[][] {
  const rows: string[][] = []
  let row: string[] = []
  let cell = ''
  let quoted = false
  for (let index = 0; index < text.length; index++) {
    const char = text[index]
    if (quoted) {
      if (char === '"' && text[index + 1] === '"') {
        cell += '"'
        index++
      } else if (char === '"') {
        quoted = false
      } else {
        cell += char
      }
    } else if (char === '"' && cell === '') {
      quoted = true
    } else if (char === '\t') {
      row.push(cell)
      cell = ''
    } else if (char === '\n') {
      row.push(cell)
      rows.push(row)
      row = []
      cell = ''
    } else if (char !== '\r') {
      cell += char
    }
  }
  if (cell !== '' || row.length > 0) {
    row.push(cell)
    rows.push(row)
  }
  return rows
}

export function toTsv(cells: string[][]) {
  const quote = (value: string) => (/[\t\n"]/.test(value) ? `"${value.replace(/"/g, '""')}"` : value)
  return cells.map((row) => row.map(quote).join('\t')).join('\r\n')
}

import { todayIso } from '@/lib/dates'
import { isLooseGoods } from '@/lib/loose-goods'
import { isMarginTooHigh, marginOf, salePriceFor } from '@/lib/margin'
import type {
  DataEntryCatalogProduct,
  DataEntryLine,
  PriceBenchmark,
  PriceRoundingRule,
  SaleUnit,
  Suggestion,
  SuggestionProposal,
  SuggestionStatus,
} from '@/lib/types'

/** Pola, które AI może uzupełnić; wpisane ręcznie zostają nietknięte przy kolejnym „Uzupełnij z AI”. */
export type AiField = 'name' | 'brand' | 'subfamilyCode' | 'unit' | 'netContent'

/** Propozycja AI przy wierszu; {@code confirmed}: człowiek ją zatwierdził albo wybrał podrodzinę z propozycji. */
export type RowSuggestion = {
  id: string
  status: SuggestionStatus
  proposals: SuggestionProposal[]
  confidence: number | null
  unitMismatch: boolean
  confirmed: boolean
  /** Model odpowiedział (bez tego propozycje są tylko z kartoteki i warto zapytać ponownie). */
  modelAnswered: boolean
  /** Artykuł z kaucją. Brak w starszych szkicach. */
  deposit?: boolean
}

/** Wiersz tabeli wprowadzania danych (jedna pozycja faktury albo wiersz dopisany ręcznie). */
export type DataEntryRow = {
  id: string
  /** EAN albo, gdy faktura go nie ma, inny kod z faktury lub nazwa (wtedy {@code eanFallback}). */
  ean: string
  /** Skąd wziął się kod zamiast EAN-u (np. „Indeks dostawcy”); {@code null}/brak = prawdziwy EAN albo wpisany. */
  eanFallback?: string | null
  /** EAN, dla którego skończyło się szukanie w kartotece (do tego czasu błędny EAN nie jest oznaczany). Brak w starszych szkicach. */
  eanChecked?: string | null
  /** Indeks dostawcy i kod CN z pozycji faktury (do pliku CADBEZP). Brak w starszych szkicach i wierszach ręcznych. */
  supplierCode?: string | null
  cn?: string | null
  quantity: number | null
  unitNet: number | null
  name: string
  brand: string
  /** Stawka z dokumentu (faktura, plik XML): jedyne źródło prawdy, kartoteka jej nie nadpisuje. */
  vatPercent: number | null
  /** Stawka VAT artykułu z kartoteki: inna niż w dokumencie = błędny VAT w kartotece. Brak w starszych szkicach. */
  catalogVat?: number | null
  salePrice: number | null
  subfamilyCode: string | null
  /** Rejon (2 cyfry) albo rodzina (4) wybrane bez podrodziny: zawęża kolejną listę. Brak w starszych szkicach. */
  nomenclaturePrefix?: string | null
  unit: SaleUnit
  netContent: number
  /** Nazwa i jednostka z faktury (podpowiedź przy wierszu i dane dla AI). */
  invoiceName: string | null
  invoiceUnit: string | null
  /** Artykuł z kartoteki sklepu; {@code false} = nowy. */
  known: boolean
  /** Artykuł z kartoteki z CENA_CAD: cena sprzedaży na niebiesko. Brak w starszych szkicach. */
  cadencier?: boolean
  /** CENA_CAD z kartoteki: cena sugerowana bez liczenia. Brak w starszych szkicach. */
  cadencierPrice?: number | null
  /** Promocja z kasy (plik TRACEART) w chwili wczytania: cena brutto i ostatni dzień. Brak w starszych szkicach. */
  promoPrice?: number | null
  promoTo?: string | null
  itm8: string | null
  /**
   * Artykuł z kartoteki, którego nie było w najnowszym raporcie kartoteki (zwykle ITM8 usunięty albo połączony
   * z innym w systemie sklepu): w tabeli oznaczony. Brak w starszych szkicach.
   */
  notInLastReport?: boolean
  /** Stan i rotacja z kartoteki w chwili wczytania. Brak w starszych szkicach. */
  stock?: number | null
  rotation?: number | null
  /** Nazwa jest jeszcze tą z faktury: do poprawy (AI albo ręcznie). */
  nameFromInvoice: boolean
  edited: Partial<Record<AiField, true>>
  suggestion: RowSuggestion | null
  /** Dane artykułu z kartoteki w chwili wczytania: z nimi porównujemy zmiany. Brak w starszych szkicach. */
  catalog?: CatalogSnapshot | null
  /** Pozycja przypięta do artykułu u tego dostawcy (kod z kolumny EAN, np. nazwa bez EAN-u). Brak w starszych szkicach. */
  link?: RowLink | null
  /** Linia dokumentu dostawy z bazy, z której jest wiersz (tylko w „Dostawie z bazy”). */
  base?: BaseLineInfo | null
  /** Stan z wiersza „przed korektą” faktury korygującej. Brak przy pozycji bez takiego wiersza. */
  before?: { quantity: number | null; unitNet: number | null } | null
}

export type RowLink = { id: string; code: string }

/**
 * Dane linii pliku z bazy przy wierszu: ITM8 z pliku (kartoteka bywa pod innym), nośnik, kartony, kaucja z pliku
 * i z kartoteki, termin i cena sprzedaży dla klienta (C_Publi).
 */
export type BaseLineInfo = {
  lineId: string
  itm8: string
  carrier: string
  supplierCode: string
  coliOrdered: number
  coliPrepared: number
  pack: number
  deposit: string | null
  catalogDeposit: number | null
  retailPrice: number | null
  bestBefore: string | null
  requiredBestBefore: string | null
  shortDated: boolean
  regionCode: string | null
  /** EAN karty nowego towaru na wagę; brak w szkicach sprzed 22.12.2026. */
  newScaleEan?: string | null
}

/** Kaucja z pliku bazy (PLA, PUS, SZK) i kody kartoteki, które jej odpowiadają (sprawdzone na kartotece 10023). */
const DEPOSIT_CODES: Record<string, number[]> = { PLA: [80], PUS: [70], SZK: [1, 2, 60, 92] }
const DEPOSIT_LABELS: Record<string, string> = { PLA: 'PET', PUS: 'puszka', SZK: 'szkło' }
const CATALOG_DEPOSITS: Record<number, string> = {
  1: 'butelka zwrotna',
  2: 'szkło',
  60: 'szkło',
  70: 'puszka',
  80: 'PET',
  92: 'szkło',
}

/** Kaucja z pliku bazy do wyświetlenia: PET, puszka, szkło; bez kaucji pusta. */
export function depositLabel(deposit: string | null | undefined) {
  return deposit ? (DEPOSIT_LABELS[deposit] ?? null) : null
}

/**
 * Kaucja z dokumentu bazy niezgodna z kartoteką: dokument ma kaucję, a artykuł w kartotece nie (albo inny rodzaj),
 * albo kartoteka ma kaucję, a dokument nie. Poważny błąd: blokuje pliki z tabeli. Nowy artykuł z kaucją to tylko
 * {@code depositNotice} (kaucję ustawia się przy zakładaniu).
 */
export function depositError(row: DataEntryRow): string | null {
  const base = row.base
  if (!base || !row.known) return null
  const file = base.deposit && base.deposit !== 'NIE' ? base.deposit : null
  const catalog = base.catalogDeposit ?? 0
  const catalogLabel = CATALOG_DEPOSITS[catalog] ?? null
  if (file) {
    const expected = DEPOSIT_CODES[file]
    if (!expected) return null
    if (catalogLabel === null) return `Dokument: kaucja (${DEPOSIT_LABELS[file]}), w kartotece artykuł bez kaucji`
    if (!expected.includes(catalog)) return `Dokument: kaucja (${DEPOSIT_LABELS[file]}), w kartotece: ${catalogLabel}`
    return null
  }
  return catalogLabel === null ? null : `Dokument bez kaucji, w kartotece kaucja (${catalogLabel})`
}

/** Nowy artykuł z kaucją w dokumencie: przy zakładaniu trzeba ustawić kaucję w Mercalys. */
export function depositNotice(row: DataEntryRow): string | null {
  const base = row.base
  if (!base || row.known || !base.deposit || base.deposit === 'NIE') return null
  const label = depositLabel(base.deposit)
  return label ? `Nowy artykuł z kaucją (${label}): ustaw kaucję przy zakładaniu w Mercalys` : null
}

/** Nowy artykuł z kaucją wskazany przez „Uzupełnij z AI”: kaucji jeszcze nie ma w kartotece. */
export function missingDeposit(row: DataEntryRow) {
  return !row.known && row.suggestion?.deposit === true
}

/** Pola artykułu, które pochodzą z kartoteki (ilość, cena zakupu i VAT są z faktury). */
const CATALOG_FIELDS = ['name', 'brand', 'salePrice', 'subfamilyCode', 'unit', 'netContent'] as const

export type CatalogField = (typeof CATALOG_FIELDS)[number]

export type CatalogSnapshot = Pick<DataEntryRow, CatalogField>

function snapshot(row: DataEntryRow): DataEntryRow {
  return {
    ...row,
    catalog: Object.fromEntries(CATALOG_FIELDS.map((field) => [field, row[field]])) as CatalogSnapshot,
  }
}

/**
 * Stawka VAT z dokumentu inna niż w kartotece: w tabeli i pliku zostaje stawka z dokumentu, a komórka jest czerwona,
 * bo poprawić trzeba kartotekę.
 */
export function vatMismatch(row: DataEntryRow) {
  return (
    row.known &&
    serviceKind(row) === null &&
    row.vatPercent !== null &&
    row.catalogVat != null &&
    Math.abs(row.vatPercent - row.catalogVat) > 0.001
  )
}

/** Pola artykułu z kartoteki zmienione w tabeli (powrót do wartości z kartoteki zdejmuje zmianę). */
export function catalogChanges(row: DataEntryRow): CatalogField[] {
  const catalog = row.catalog
  if (!row.known || !catalog) return []
  return CATALOG_FIELDS.filter((field) => row[field] !== catalog[field])
}

/**
 * Artykuł do pliku CADBEZP: nowy albo z kartoteki ze zmienioną nazwą, marką, nomenklaturą, rodzajem sprzedaży albo
 * wagą. Zmieniona cena sprzedaży idzie tylko do pliku CTRLPRIX.
 */
export function needsProductFile(row: DataEntryRow) {
  return !row.known || catalogChanges(row).some((field) => field !== 'salePrice')
}

export const NAME_LIMIT = 30

export function newRowId() {
  return crypto.randomUUID()
}

export function emptyRow(): DataEntryRow {
  return {
    id: newRowId(),
    ean: '',
    eanFallback: null,
    eanChecked: null,
    quantity: null,
    unitNet: null,
    name: '',
    brand: '',
    vatPercent: null,
    salePrice: null,
    subfamilyCode: null,
    nomenclaturePrefix: null,
    unit: 'szt.',
    netContent: 1,
    invoiceName: null,
    invoiceUnit: null,
    known: false,
    itm8: null,
    nameFromInvoice: false,
    edited: {},
    suggestion: null,
    catalog: null,
  }
}

/** Pozycja faktury jako wiersz: znany artykuł z danymi z kartoteki, nowy z tym, co wiadomo z faktury. */
export function rowFromLine(line: DataEntryLine): DataEntryRow {
  const product = line.product
  // Ciąg 8-14 cyfr z innego pola faktury to EAN z błędem dostawcy (np. Indeks 59010058003643 z dodatkową cyfrą):
  // idzie do kolumny jako EAN, żeby tabela pokazała błędny EAN i nie dała zapisać pliku, zamiast zer w pliku.
  const digitFallback = !line.ean && line.fallbackCode !== null && /^\d{8,14}$/.test(line.fallbackCode)
  // Multikod i dawny EAN z faktury zamieniają się na EAN priorytetowy z kartoteki jak wpisany kod, więc kilka kodów
  // jednego artykułu (bułki w kilku smakach pod jednym ITM8) to jeden artykuł: „Ten sam EAN” i zapis je łączą.
  const priorityEan = line.ean && product?.itm8 && product.catalogEan && !keepTypedEan() ? product.catalogEan : null
  // Bez EAN-u kolumna dostaje inny kod z faktury albo nazwę, żeby pozycję dało się rozpoznać.
  const ean = priorityEan ?? line.ean ?? line.fallbackCode ?? ''
  const row: DataEntryRow = {
    ...emptyRow(),
    ean,
    eanFallback: line.ean || digitFallback ? null : line.fallbackSource,
    // Pozycje faktury backend sprawdził już w kartotece.
    eanChecked: ean,
    supplierCode: line.supplierCode,
    cn: line.cn,
    quantity: line.quantity,
    unitNet: line.unitNet,
    name: product?.name ?? line.invoiceName ?? '',
    brand: product?.brand ?? '',
    vatPercent: line.vatPercent,
    catalogVat: product?.catalogVat ?? null,
    salePrice: product?.salePrice ?? null,
    subfamilyCode: product?.subfamilyCode ?? null,
    unit: line.unit,
    netContent: line.netContent,
    invoiceName: line.invoiceName,
    invoiceUnit: line.invoiceUnit,
    known: product !== null,
    cadencier: product?.cadencier ?? false,
    cadencierPrice: product?.cadencierPrice ?? null,
    promoPrice: product?.promoPrice ?? null,
    promoTo: product?.promoTo ?? null,
    itm8: product?.itm8 ?? null,
    notInLastReport: product ? !product.inLastReport : false,
    stock: product?.stock ?? null,
    rotation: product?.rotation ?? null,
    nameFromInvoice: product === null && Boolean(line.invoiceName),
    link: line.linkId && line.linkedCode ? { id: line.linkId, code: line.linkedCode } : null,
    before: line.beforeQuantity !== null ? { quantity: line.beforeQuantity, unitNet: line.beforeUnitNet } : null,
  }
  return product ? snapshot(row) : row
}

/** Wpisany EAN znaleziony w kartotece: dane artykułu zastępują wiersz, ilość i ceny z faktury zostają. */
export function withCatalogProduct(row: DataEntryRow, product: DataEntryCatalogProduct | null): DataEntryRow {
  if (!product) {
    return {
      ...row,
      known: false,
      catalogVat: null,
      cadencier: false,
      cadencierPrice: null,
      promoPrice: null,
      promoTo: null,
      itm8: null,
      notInLastReport: false,
      stock: null,
      rotation: null,
      catalog: null,
    }
  }
  return snapshot({
    ...row,
    known: true,
    catalogVat: product.catalogVat,
    cadencier: product.cadencier,
    cadencierPrice: product.cadencierPrice,
    promoPrice: product.promoPrice,
    promoTo: product.promoTo,
    itm8: product.itm8,
    notInLastReport: !product.inLastReport,
    stock: product.stock,
    rotation: product.rotation,
    name: product.name ?? row.name,
    brand: product.brand ?? '',
    salePrice: product.salePrice,
    subfamilyCode: product.subfamilyCode,
    nomenclaturePrefix: null,
    unit: product.unit,
    netContent: product.netContent,
    nameFromInvoice: false,
    suggestion: null,
    edited: {},
  })
}

// ---------- EAN wpisany albo zeskanowany

/**
 * Kod z etykiety wagi sklepu: 2 + cyfra 1-9, 5 cyfr artykułu (razem 7 cyfr jak w EAN-ie z kartoteki, np.
 * 2404140000000), w cyfrach 8-12 cena (prefiks 24, w groszach) albo waga (21-23, 25-29, w gramach), na końcu cyfra
 * kontrolna (bywa pominięta). Z zerami w miejscu ceny to zwykły EAN artykułu.
 * Z {@code weightIn24} (przełącznik „Kody 24 = waga” w pasku) prefiks 24 też niesie wagę w gramach: 24…05000 = 5 kg.
 */
export function scaleCode(ean: string, weightIn24 = false): { kind: 'price' | 'weight'; value: number } | null {
  const digits = ean.replace(/^0+/, '')
  if (!/^2[1-9]\d{10,11}$/.test(digits)) return null
  const value = Number(digits.slice(7, 12))
  if (value === 0) return null
  return digits[1] === '4' && !weightIn24
    ? { kind: 'price', value: value / 100 }
    : { kind: 'weight', value: value / 1000 }
}

/**
 * Kod z etykiety wagi wpisany bez końca (np. 24213300: 7 cyfr artykułu i część ceny) dostaje zera do 13 cyfr jak EAN
 * z kartoteki (2421330000000). Poprawny EAN-8 zostaje, bo kartoteka ma kilka takich zaczynających się od 2.
 */
export function paddedScaleCode(ean: string) {
  if (!/^2[1-9]\d{5,9}$/.test(ean) || (ean.length === 8 && validGtin(ean))) return ean
  return ean.padEnd(13, '0')
}

/**
 * EAN z samych cyfr o długości 7, 9-11 albo ponad 14 (kod zastępczy z faktury się nie liczy). Krótki kod do 6 cyfr
 * nie jest błędem: to kod wewnętrzny artykułu, a Mercalys go przyjmuje.
 */
export function incompleteEan(row: DataEntryRow) {
  return !row.eanFallback && /^\d+$/.test(row.ean) && !/^(\d{1,6}|\d{8}|\d{12,14})$/.test(row.ean)
}

/** Krótki kod wewnętrzny (do 6 cyfr): nie ma cyfry kontrolnej do sprawdzenia. */
export function shortCode(ean: string) {
  return /^\d{1,6}$/.test(ean)
}

/** Cyfra kontrolna GTIN (EAN-8, UPC-12, EAN-13, GTIN-14), jak {@code ProductCodeSources.validGtin}. */
export function validGtin(code: string) {
  if (!/^(\d{8}|\d{12,14})$/.test(code)) return false
  let sum = 0
  for (let i = 0; i < code.length - 1; i++) {
    const digit = Number(code[code.length - 2 - i])
    sum += i % 2 === 0 ? digit * 3 : digit
  }
  return (10 - (sum % 10)) % 10 === Number(code[code.length - 1])
}

/**
 * Błąd EAN-u: niepełny (zła długość) w każdym wierszu, także z kartoteki (jej EAN-y mają zawsze 13 cyfr), a w nowym
 * artykule też zła cyfra kontrolna. Cyfry kontrolnej nie sprawdzamy w artykułach z kartoteki (ok. 4% ich EAN-ów to
 * kody wewnętrzne bez poprawnej cyfry kontrolnej), w kodach z etykiety wagi (2 + cyfra 1-9, cyfra kontrolna bywa
 * pominięta), kodach zastępczych z faktury ani kaucjach i dostawie. W tabeli dopiero po sprawdzeniu w kartotece
 * ({@code checkedOnly}), żeby kod wewnętrzny nie mignął na czerwono w trakcie szukania.
 */
export function eanError(row: DataEntryRow, checkedOnly = true): string | null {
  if (row.ean === '' || row.eanFallback || serviceKind(row)) return null
  if (checkedOnly && row.eanChecked !== undefined && row.eanChecked !== row.ean) return null
  if (incompleteEan(row)) return `Niepełny EAN: ${row.ean.length} cyfr (EAN ma 8 albo 13 cyfr, kod wewnętrzny do 6)`
  if (row.known || shortCode(row.ean)) return null
  const digits = row.ean.replace(/^0+/, '')
  if (/^2[1-9]\d{10,11}$/.test(digits)) return null
  if (!/^\d+$/.test(row.ean)) return 'EAN to same cyfry'
  return validGtin(row.ean) ? null : 'Błędny EAN: zła cyfra kontrolna'
}

const KEEP_TYPED_EAN_KEY = 'intermanage.keepTypedEanUntil'

/** Do kiedy (ms) wpisany EAN zostaje taki, jak wpisany, zamiast EAN-u priorytetowego; {@code null} = tryb włączony. */
export function keepTypedEanUntil(): number | null {
  try {
    const until = Number(localStorage.getItem(KEEP_TYPED_EAN_KEY))
    return until > Date.now() ? until : null
  } catch {
    return null
  }
}

export function keepTypedEan() {
  return keepTypedEanUntil() !== null
}

/** Wyłącza zamianę na EAN priorytetowy na {@code minutes} minut albo (0) od razu ją przywraca. */
export function setKeepTypedEan(minutes: number) {
  try {
    if (minutes > 0) localStorage.setItem(KEEP_TYPED_EAN_KEY, String(Date.now() + minutes * 60_000))
    else localStorage.removeItem(KEEP_TYPED_EAN_KEY)
  } catch {
    // bez localStorage tryb zostaje włączony
  }
}

/**
 * Artykuł z kartoteki dla EAN-u wpisanego w tabeli: dane jak przy fakturze, a do tego cena zakupu i VAT, gdy wiersz
 * ich nie ma, i ilość: z kodu etykiety wagi (waga w kg albo cena z etykiety / cena sprzedaży 1 kg; z {@code weightIn24}
 * kod 24 też jako waga), inaczej 1 (także przy EAN-ie spoza kartoteki).
 * Kod z etykiety zamienia się na EAN artykułu z kartoteki, więc kilka etykiet jednego artykułu łączy się w pary.
 * Wpisany ITM8 też, bo do pliku XML idzie kod kreskowy.
 */
export function withScannedProduct(
  row: DataEntryRow,
  product: DataEntryCatalogProduct | null,
  weightIn24 = false,
): DataEntryRow {
  const next = withCatalogProduct(row, product)
  const scale = scaleCode(row.ean, weightIn24)
  let quantity = row.quantity ?? 1
  if (scale?.kind === 'weight') quantity = scale.value
  if (scale?.kind === 'price' && product?.salePrice)
    quantity = Math.round((scale.value / product.salePrice) * 1000) / 1000
  // Nowy artykuł też przyszedł w sztuce; tylko etykiety z ceną nie da się przeliczyć bez ceny 1 kg z kartoteki.
  if (!product)
    return scale?.kind === 'price' ? { ...next, eanChecked: row.ean } : { ...next, eanChecked: row.ean, quantity }
  // Kod artykułu z etykiety wagi dopełniony zerami (paddedScaleCode) też bierze EAN z kartoteki.
  const scaleArticle = /^2[1-9]\d{5}0{6}$/.test(row.ean)
  // Multikod i dawny EAN też zamieniają się na EAN priorytetowy z kartoteki, więc kilka kodów jednego artykułu to
  // jeden artykuł; w ustawieniach zapisu da się to wyłączyć na 5 minut (poprawa błędu w kodach).
  const replace = scale || scaleArticle || product.byItm8 || !keepTypedEan()
  const ean = replace && product.catalogEan ? product.catalogEan : next.ean
  return {
    ...next,
    ean,
    eanChecked: ean,
    quantity,
    unitNet: row.unitNet ?? product.purchasePrice,
    vatPercent: row.vatPercent ?? product.vatPercent,
  }
}

/**
 * Pozycja przypięta do artykułu z kartoteki (z okna „Przypisz do artykułu”): kolumna EAN dostaje EAN artykułu zamiast
 * kodu z faktury, dane z kartoteki jak po wpisaniu EAN-u, ilość i cena zakupu z faktury zostają (bez ceny - z
 * kartoteki). Bez przeliczania kodu z etykiety wagi: EAN z kartoteki ma zera w miejscu ceny.
 */
export function withLinkedProduct(
  row: DataEntryRow,
  product: DataEntryCatalogProduct,
  link: RowLink | null,
): DataEntryRow {
  const ean = product.catalogEan ?? product.ean
  return {
    ...withCatalogProduct({ ...row, ean, eanFallback: null, eanChecked: ean, link }, product),
    unitNet: row.unitNet ?? product.purchasePrice,
    vatPercent: row.vatPercent ?? product.vatPercent,
  }
}

/** Wiersz dopisany do tabeli (np. z listy towarów): nad pustym wierszem na kolejny EAN, gdy jest na końcu. */
export function withAddedRow(rows: DataEntryRow[], row: DataEntryRow) {
  const last = rows.length - 1
  const at = last >= 0 && rows[last].ean === '' && rows[last].name === '' ? last : rows.length
  return [...rows.slice(0, at), row, ...rows.slice(at)]
}

// ---------- kaucje i dostawa

/** Pozycja faktury, która nie jest artykułem: kaucja za opakowanie albo koszt dostawy. */
export type ServiceKind = 'deposit' | 'delivery'

export const SERVICE_LABELS: Record<ServiceKind, string> = {
  deposit: 'kaucja',
  delivery: 'dostawa',
}

const DEPOSIT_PRICE = 0.5

const near = (value: number, target: number) => Math.abs(value - target) < 0.005

/**
 * Kaucja (nazwa z „kaucja” albo DRS, 50 gr za sztukę netto albo brutto) i dostawa (nazwa z „dostawa” / „transport”, dowolna
 * kwota) idą na dół tabeli i nie trafiają do Excela. Artykuł z kartoteki nigdy nią nie jest.
 */
export function serviceKind(row: DataEntryRow): ServiceKind | null {
  if (row.known) return null
  const name = plain(row.invoiceName ?? row.name)
  if ((/KAUCJ/.test(name) || /(?<![A-Z0-9])DRS(?![A-Z0-9])/.test(name)) && row.unitNet !== null) {
    const gross = row.vatPercent === null ? null : row.unitNet * (1 + row.vatPercent / 100)
    if (near(row.unitNet, DEPOSIT_PRICE) || (gross !== null && near(gross, DEPOSIT_PRICE))) return 'deposit'
  }
  if (/\bDOSTAW[AYE]?\b|\bTRANSPORT\b/.test(name)) return 'delivery'
  return null
}

/** Kolejność w tabeli: artykuły, a pod nimi kaucje i dostawa (bez zmiany kolejności w obu grupach). */
export function withServicesLast(rows: DataEntryRow[]) {
  const services = rows.filter((row) => serviceKind(row) !== null)
  if (services.length === 0) return rows
  const items = rows.filter((row) => serviceKind(row) === null)
  const ordered = [...items, ...services]
  return ordered.every((row, index) => row === rows[index]) ? rows : ordered
}

/** Wiersze widoczne po filtrze zastąpione nowymi z tabeli, każdy na swoim miejscu między ukrytymi. */
export function mergeVisible(all: DataEntryRow[], visible: DataEntryRow[], next: DataEntryRow[]) {
  const slots = new Set(visible.map((row) => row.id))
  const result: DataEntryRow[] = []
  let index = 0
  let lastSlot = -1
  for (const row of all) {
    if (!slots.has(row.id)) {
      result.push(row)
      continue
    }
    if (index < next.length) result.push(next[index++])
    lastSlot = result.length
  }
  const rest = next.slice(index)
  return lastSlot < 0 ? [...result, ...rest] : [...result.slice(0, lastSlot), ...rest, ...result.slice(lastSlot)]
}

/**
 * Pod artykułami zawsze jest pusty wiersz na kolejny EAN (po wczytaniu faktury, po zatwierdzeniu kodu kliknięciem
 * obok). Pusta tabela zostaje pusta.
 */
export function withTrailingEmptyRow(rows: DataEntryRow[]) {
  const items = rows.filter((row) => serviceKind(row) === null)
  if (items.length === 0) return rows
  const last = items[items.length - 1]
  return last.ean === '' && last.name === '' ? rows : [...rows, emptyRow()]
}

/** Czy wiersz potrzebuje AI: nowy artykuł bez nomenklatury, z nazwą z faktury albo bez marki. */
export function needsAi(row: DataEntryRow) {
  // Wiersz z odpowiedzią modelu ma już swoje propozycje - ponowne pytanie dałoby to samo.
  if (row.known || (!row.name && !row.invoiceName) || row.suggestion?.modelAnswered || serviceKind(row)) return false
  return (
    (row.subfamilyCode === null && !row.edited.subfamilyCode) ||
    (row.nameFromInvoice && !row.edited.name) ||
    (!row.brand && !row.edited.brand)
  )
}

/** Propozycja AI wpisana w wiersz; pól poprawionych ręcznie nie rusza. */
export function withSuggestion(row: DataEntryRow, suggestion: Suggestion): DataEntryRow {
  const next: DataEntryRow = {
    ...row,
    suggestion: {
      id: suggestion.id,
      status: suggestion.status,
      proposals: suggestion.proposals,
      confidence: suggestion.confidence,
      unitMismatch: suggestion.unitMismatch,
      confirmed: false,
      modelAnswered: suggestion.name !== null,
      deposit: suggestion.deposit,
    },
  }
  if (!row.edited.name && suggestion.name) {
    next.name = suggestion.name
    next.nameFromInvoice = false
  }
  if (!row.edited.brand && suggestion.brand) next.brand = suggestion.brand
  if (!row.edited.unit && !row.edited.netContent) {
    next.unit = suggestion.unit
    next.netContent = suggestion.netContent
  }
  if (!row.edited.subfamilyCode) next.subfamilyCode = suggestion.subfamilyCode
  return next
}

// ---------- miara w nazwie

const PLAIN_FROM = 'ĄĆĘŁŃÓŚŹŻ'
const PLAIN_TO = 'ACELNOSZZ'

/** Wielkie litery bez polskich znaków (jak nazwy i marki w kartotece). */
export function plain(text: string) {
  return text
    .toUpperCase()
    .split('')
    .map((char) => {
      const index = PLAIN_FROM.indexOf(char)
      return index >= 0 ? PLAIN_TO[index] : char
    })
    .join('')
    .normalize('NFD')
    .replace(/\p{M}/gu, '')
}

const decimalFormat = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 3, useGrouping: false })
const decimal = (value: number) => decimalFormat.format(value)

/** Miara do nazwy: 250G, 1,5KG, 330ML, 1,5L; przy sztukach pusta. */
export function measureLabel(unit: SaleUnit, netContent: number) {
  if (unit === 'szt.' || !(netContent > 0)) return ''
  const [small, large] = unit === 'kg' ? ['G', 'KG'] : ['ML', 'L']
  if (netContent < 1) return `${Math.max(1, Math.round(netContent * 1000))}${small}`
  return `${decimal(netContent)}${large}`
}

const TRAILING_MEASURE = /\s*(?:\d{1,3}\s*X\s*)?\d+(?:[.,]\d+)?\s*(?:KG|GR|G|ML|LTR|CL|L)\s*$/

/** Nazwa z nową miarą na końcu (stara miara z końca nazwy znika). */
export function withMeasure(name: string, unit: SaleUnit, netContent: number) {
  const base = name.replace(TRAILING_MEASURE, '').trim()
  const label = measureLabel(unit, netContent)
  return [base, label].filter(Boolean).join(' ')
}

/** Miara z końca nazwy jako [rodzaj, waga]; {@code null}, gdy nazwa jej nie ma. */
function trailingMeasure(name: string): [SaleUnit, number] | null {
  const match = /(?:(\d{1,3})\s*X\s*)?(\d+(?:[.,]\d+)?)\s*(KG|GR|G|ML|LTR|CL|L)\s*$/.exec(name)
  if (!match) return null
  const count = match[1] ? Number(match[1]) : 1
  const value = Number(match[2].replace(',', '.'))
  const unit = match[3]
  const content = unit === 'G' || unit === 'GR' || unit === 'ML' ? value / 1000 : unit === 'CL' ? value / 100 : value
  return [unit === 'KG' || unit === 'G' || unit === 'GR' ? 'kg' : 'L', content * count]
}

/** Miara na końcu nazwy nie zgadza się z rodzajem sprzedaży i wagą. */
export function measureMismatch(row: DataEntryRow) {
  // Kartoteka i surowa nazwa z faktury mają miarę w różnych miejscach - sprawdzamy tylko nazwy nowych artykułów.
  if (row.known || row.nameFromInvoice || row.name === '') return false
  // Sztuka może mieć gramaturę w nazwie (chleb 500G na sztuki).
  if (row.unit === 'szt.') return false
  const found = trailingMeasure(row.name)
  // Towar na luz nie ma gramatury w nazwie.
  if (!found) return !isLooseRow(row)
  return found[0] !== row.unit || Math.abs(found[1] - row.netContent) > 0.0005
}

/** Nowy artykuł na luz (nazwa z „luz” albo nomenklatura na wagę): nazwa bez gramatury. */
export function isLooseRow(row: DataEntryRow) {
  return isLooseGoods(row.subfamilyCode, row.invoiceUnit, row.name, row.invoiceName)
}

/** Nazwa po edycji: wielkie litery bez polskich znaków, bez kropek (ułamek z przecinkiem). */
export function normalizeName(text: string) {
  return plain(text)
    .replace(/(\d)\.(\d)/g, '$1,$2')
    .replace(/\./g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
}

export function normalizeBrand(text: string) {
  return plain(text).replace(/\s+/g, ' ').trim()
}

// ---------- marża

/**
 * Cena zakupu netto sprzedawanej sztuki: cena za jedną sztukę z kolumny Ilość bez względu na jednostkę na fakturze
 * (szt., op., pak, karton, kg), więc opakowanie zbiorcze rozbija się podziałem ilości. Waga (miara) nie zmienia ceny
 * zakupu, marży ani ceny sugerowanej.
 */
export function purchasePerPiece(row: DataEntryRow) {
  return row.unitNet
}

/** Wiersz pliku CADBEZP; kod zastępczy z faktury nie jest EAN-em, a PAK znamy tylko z dostawy z bazy. */
export function productFileRow(row: DataEntryRow) {
  return {
    ean: (!row.eanFallback && row.ean) || null,
    name: row.name,
    brand: row.brand || null,
    unit: row.unit,
    netContent: row.netContent,
    purchasePrice: purchasePerPiece(row),
    vatPercent: row.vatPercent,
    salePrice: row.salePrice,
    subfamilyCode: row.subfamilyCode,
    supplierCode: row.supplierCode ?? null,
    cn: row.cn ?? null,
    pack: row.base?.pack ?? null,
  }
}

/** Marża % od sprzedaży brutto przy obecnej cenie sprzedaży (jak w raportach sprzedaży). */
export function marginPercent(row: DataEntryRow) {
  const purchase = purchasePerPiece(row)
  if (purchase === null || row.salePrice === null || row.salePrice <= 0 || row.vatPercent === null) return null
  return marginOf(row.salePrice, row.vatPercent, purchase)
}

/** Cena BL: cena dla klienta z dokumentu bazy (C_Publi), tylko w wierszach z bonu. */
export function blPrice(row: DataEntryRow) {
  const price = row.base?.retailPrice
  return price != null && price > 0 ? price : null
}

/** Marża % przy Cenie BL (od sprzedaży brutto, jak cała tabela). */
export function blMargin(row: DataEntryRow) {
  const price = blPrice(row)
  const purchase = purchasePerPiece(row)
  if (price === null || purchase === null || row.vatPercent === null) return null
  return marginOf(price, row.vatPercent, purchase)
}

/** Cena sprzedaży z tabeli minus Cena BL: ujemna = sprzedajemy taniej, niż sugeruje baza. */
export function blPriceDiff(row: DataEntryRow) {
  const price = blPrice(row)
  if (price === null || row.salePrice === null || row.salePrice <= 0) return null
  return Math.round((row.salePrice - price) * 100) / 100
}

/** Marża z tabeli minus marża przy Cenie BL, w punktach procentowych. */
export function blMarginDiff(row: DataEntryRow) {
  const margin = marginPercent(row)
  const base = blMargin(row)
  return margin === null || base === null ? null : margin - base
}

// ---------- marża wymagana i zaokrąglanie cen (Ustawienia sklepu)

/**
 * Ustawienia cen sugerowanych: kod nomenklatury -> marża wymagana, która na nim obowiązuje (serwer liczy ją już
 * z rodziny i rejonu), przedziały zaokrąglania i stała cena sprzedaży dostawcy dokumentu (Ustawienia sklepu).
 */
export type Pricing = {
  required: Map<string, number>
  rounding: PriceRoundingRule[]
  supplierPrice: number | null
  /**
   * Stała marża dostawcy dokumentu (Dostawcy, Ustawienia sklepu): zastępuje marżę wymaganą na nomenklaturze. Kod
   * nomenklatury (rejon, rodzina, podrodzina) -> marża, najbardziej szczegółowy wygrywa, bez kodu domyślna.
   */
  supplierMargin?: SupplierMarginRules | null
  /** Cena sugerowana wprost z dokumentu (np. cena dla klienta z pliku bazy przy warzywach); ma pierwszeństwo. */
  rowPrice?: (row: DataEntryRow) => number | null
  /** Mediany ceny zakupu jednostki w podrodzinach kartoteki, klucz {@link benchmarkKey}. */
  benchmarks?: Map<string, PriceBenchmark>
}

export const benchmarkKey = (subfamilyCode: string, unit: SaleUnit) => `${subfamilyCode}|${unit}`

/**
 * Nowy artykuł jest „tańszy od podobnych”, gdy cena zakupu jednostki (kg, L, sztuki) jest poniżej tej części mediany
 * jego podrodziny w kartotece: zwykle towar z krótkim terminem kupiony na własną promocję.
 */
export const CHEAP_SHARE = 0.5

/**
 * Cena zakupu nowego artykułu dużo niższa od typowej w podrodzinie: cena jednostki, mediana i ich stosunek; null, gdy
 * nie jest tani, nie ma podrodziny, ceny, wagi albo mediany (podrodzina z mniej niż 5 artykułami).
 */
export function cheapPurchase(row: DataEntryRow, pricing: Pricing) {
  if (row.known || serviceKind(row) !== null || row.subfamilyCode === null) return null
  const purchase = purchasePerPiece(row)
  if (purchase === null || purchase <= 0) return null
  const content = row.unit === 'szt.' ? 1 : row.netContent
  if (!(content > 0)) return null
  const benchmark = pricing.benchmarks?.get(benchmarkKey(row.subfamilyCode, row.unit))
  if (!benchmark || !(benchmark.median > 0)) return null
  const perUnit = purchase / content
  const share = perUnit / benchmark.median
  return share < CHEAP_SHARE
    ? { perUnit, median: benchmark.median, share, unit: row.unit, articles: benchmark.articles }
    : null
}

/** Stała cena dostawcy dokumentu dla artykułu (nowego i z kartoteki; bez kaucji i dostawy). */
export function supplierPriceOf(row: DataEntryRow, pricing: Pricing) {
  return pricing.supplierPrice !== null && serviceKind(row) === null ? pricing.supplierPrice : null
}

/**
 * Artykuły (bez kaucji, dostawy i pustych wierszy) ze stałą ceną dostawcy jako ceną sprzedaży. Te same wiersze,
 * gdy nic się nie zmienia.
 */
export function withSupplierPrice(rows: DataEntryRow[], price: number | null) {
  if (price === null) return rows
  let changed = false
  const next = rows.map((row) => {
    if ((row.ean === '' && row.name === '') || serviceKind(row) !== null || row.salePrice === price) return row
    changed = true
    return { ...row, salePrice: price }
  })
  return changed ? next : rows
}

/** Stała marża dostawcy: domyślna i wyjątki na kodach nomenklatury. */
export type SupplierMarginRules = { defaultPercent: number | null; byCode: Map<string, number> }

/** Marża dostawcy dla kodu nomenklatury: podrodzina, rodzina, rejon, potem domyślna dostawcy. */
export function supplierMarginFor(rules: SupplierMarginRules, code: string | null) {
  for (const length of [6, 4, 2]) {
    if (code && code.length >= length) {
      const margin = rules.byCode.get(code.slice(0, length))
      if (margin !== undefined) return margin
    }
  }
  return rules.defaultPercent
}

/**
 * Marża wymagana wiersza: stała marża dostawcy dokumentu, jeśli ją ma, a inaczej marża wymagana na nomenklaturze
 * (podrodzina albo wybrany dopiero rejon / rodzina). Kaucje i dostawa nie mają marży dostawcy.
 */
export function requiredMargin(row: DataEntryRow, pricing: Pricing) {
  const code = row.subfamilyCode ?? row.nomenclaturePrefix
  if (pricing.supplierMargin && serviceKind(row) === null) {
    const margin = supplierMarginFor(pricing.supplierMargin, code ?? null)
    if (margin !== null) return margin
  }
  return code ? (pricing.required.get(code) ?? null) : null
}

/**
 * Cena w górę do końcówki przedziału, w którym jest (krok = końcówka + 1 gr: 0,49 daje ,49 i ,99, 0,99 zawsze ,99);
 * poza przedziałami bez zmian. Ten sam wzór w {@code PriceRoundingRule.round}.
 */
export function roundPrice(price: number, rules: PriceRoundingRule[]) {
  const rule = rules.find((item) => price >= item.priceFrom && (item.priceTo === null || price < item.priceTo))
  if (!rule) return price
  // W groszach, żeby uniknąć błędów liczb zmiennoprzecinkowych.
  const cents = Math.round(price * 100)
  const step = Math.round(rule.ending * 100) + 1
  return (Math.ceil((cents + 1) / step) * step - 1) / 100
}

/**
 * Cena sugerowana: stała cena dostawcy dokumentu, jeśli ją ma; artykuł z CENA_CAD ma ją bez liczenia. Inaczej cena brutto, przy której artykuł osiąga marżę
 * wymaganą (% od sprzedaży brutto), w górę do grosza, potem do końcówki z przedziałów zaokrąglania; ten sam wzór
 * w eksporcie ({@code DataEntryService.suggestedPrice}).
 */
export function suggestedPrice(row: DataEntryRow, pricing: Pricing) {
  const fromDocument = pricing.rowPrice?.(row) ?? null
  if (fromDocument !== null) return fromDocument
  const fixed = supplierPriceOf(row, pricing)
  if (fixed !== null) return fixed
  const cadencier = cadencierPrice(row)
  if (cadencier !== null) return cadencier
  const required = requiredMargin(row, pricing)
  return required === null ? null : priceForMargin(row, required, pricing.rounding)
}

/**
 * Cena brutto, przy której wiersz ma marżę {@code margin} % (od sprzedaży brutto) z ceny zakupu sztuki, w górę do
 * grosza, potem do końcówki z przedziałów zaokrąglania. Null bez ceny zakupu, VAT-u albo przy marży nie do
 * osiągnięcia. Też przy marży wpisanej w tabeli.
 */
export function priceForMargin(row: DataEntryRow, margin: number, rounding: PriceRoundingRule[]) {
  const purchase = purchasePerPiece(row)
  if (purchase === null || row.vatPercent === null) return null
  const gross = salePriceFor(purchase, row.vatPercent, margin)
  return gross === null ? null : roundPrice(Math.ceil(gross * 100 - 1e-6) / 100, rounding)
}

/**
 * Nowy artykuł po potwierdzeniu nomenklatury dostaje cenę sugerowaną jako cenę sprzedaży. Cenę wpisaną ręcznie
 * zostawia: zmienia tylko pustą albo równą cenie sugerowanej sprzed zmiany ({@code before}).
 */
export function withAutoSalePrice(before: DataEntryRow, after: DataEntryRow, pricing: Pricing) {
  if (after.known || serviceKind(after) !== null || after.subfamilyCode === null) return after
  if (after.salePrice !== null && after.salePrice !== suggestedPrice(before, pricing)) return after
  const price = suggestedPrice(after, pricing)
  return price === null || price === after.salePrice ? after : { ...after, salePrice: price }
}

/** CENA_CAD artykułu z kartoteki (cena narzucona przez centralę); {@code null}, gdy jej nie ma. */
/**
 * Cena z kasy z bieżącej kartoteki: plik TRACEART wczytany po dodaniu wiersza zmienia promocję i cenę sprzedaży
 * (w promocji to cena promocyjna), cenę zmienioną w tabeli zostawia. Ten sam wiersz, gdy nic się nie zmieniło.
 */
export function withCurrentPromo(row: DataEntryRow, product: DataEntryCatalogProduct | null): DataEntryRow {
  const promoPrice = product?.promoPrice ?? null
  const promoTo = product?.promoTo ?? null
  const catalog = row.catalog
  const salePrice = product && catalog && row.salePrice === catalog.salePrice ? product.salePrice : row.salePrice
  if (row.promoPrice === promoPrice && row.promoTo === promoTo && row.salePrice === salePrice) return row
  return {
    ...row,
    promoPrice,
    promoTo,
    salePrice,
    catalog: catalog && salePrice !== row.salePrice ? { ...catalog, salePrice } : catalog,
  }
}

/**
 * Wiersz z zapisu tymczasowego po sprawdzeniu w bieżącej kartotece: artykuł założony od czasu zapisu przestaje być
 * nowy (dane jak po wpisaniu EAN-u, ilość i cena zakupu zostają), a znany dostaje stan, cadencier i ceny z kasy
 * z poprawkami z tabeli. Wiersza bez artykułu w kartotece nie zmienia.
 */
export function withRefreshedCatalog(
  row: DataEntryRow,
  product: DataEntryCatalogProduct | null,
  weightIn24 = false,
): DataEntryRow {
  if (!product) return row
  if (!row.known) return withScannedProduct(row, product, weightIn24)
  return withCurrentPromo(
    {
      ...row,
      itm8: product.itm8,
      notInLastReport: !product.inLastReport,
      stock: product.stock,
      rotation: product.rotation,
      catalogVat: product.catalogVat,
      cadencier: product.cadencier,
      cadencierPrice: product.cadencierPrice,
    },
    product,
  )
}

/** Cena promocyjna z kasy, póki promocja trwa (szkic z localStorage bywa z poprzednich dni). */
export function activePromoPrice(row: DataEntryRow) {
  if (!row.known || row.promoPrice == null || !row.promoTo || row.promoTo < todayIso()) return null
  return row.promoPrice
}

export function cadencierPrice(row: DataEntryRow) {
  return row.known && row.cadencierPrice != null && row.cadencierPrice > 0 ? row.cadencierPrice : null
}

/** Marża, od której (w dół) podpowiadamy podział ilości. */
export const SMALLER_QUANTITIES_MARGIN = -20

/**
 * Marża -20% i niższa: cena zakupu jest zwykle za opakowanie (karton 10 szt., worek 10 kg), a cena sprzedaży za
 * sztukę, więc przy marży jest podpowiedź podziału ilości.
 */
export function canSellSmaller(row: DataEntryRow) {
  if (serviceKind(row) !== null) return false
  const margin = marginPercent(row)
  return margin !== null && margin <= SMALLER_QUANTITIES_MARGIN + 1e-9
}

/** Marża artykułu poniżej wymaganej na jego nomenklaturze. */
export function belowRequiredMargin(row: DataEntryRow, pricing: Pricing) {
  const required = requiredMargin(row, pricing)
  const margin = marginPercent(row)
  return required !== null && margin !== null && margin < required - 1e-9
}

/**
 * Za wysoka marża (próg w {@code lib/margin.ts}): zwykle zła cena zakupu albo ilość w opakowaniu. Artykuł teraz w
 * promocji z kasy jest w porządku (cena zakupu z promocji dostawcy), więc się nie liczy. Bez kaucji i dostawy.
 */
export function aboveHighMargin(row: DataEntryRow, pricing: Pricing) {
  if (serviceKind(row) !== null || activePromoPrice(row) !== null) return false
  return isMarginTooHigh(marginPercent(row), requiredMargin(row, pricing))
}

export function netValue(row: DataEntryRow) {
  return row.quantity !== null && row.unitNet !== null ? Math.round(row.quantity * row.unitNet * 100) / 100 : null
}

// ---------- podział ilości (opakowanie na sztuki)

export type QuantitySplit = {
  quantity: number
  /** Cena po podziale: wartość netto / nowa ilość, do 8 miejsc ({@link roundUnitNet}). */
  unitNet: number
  /** Wartość netto przed podziałem (jak w kolumnie „Wartość netto”). */
  value: number
  /** Wartość w pliku XML: ilość × cena po podziale (przy zaokrągleniu ceny może różnić się od {@code value} o grosz). */
  xmlValue: number
}

/** Pozycję da się podzielić: ma dodatnią ilość i cenę zakupu (kaucje i dostawa nie). */
export function canSplitQuantity(row: DataEntryRow) {
  return serviceKind(row) === null && row.quantity !== null && row.quantity > 0 && row.unitNet !== null
}

/**
 * Cena netto liczona z wartości (wartość / ilość): do 8 miejsc, jak w pliku XML. Program sklepu liczy wartość z ilości
 * × ceny z pliku, więc cena ucięta do groszy albo 4 miejsc dawała przy dużych ilościach inną sumę niż na fakturze.
 */
export function roundUnitNet(price: number) {
  return Math.round(price * 1e8) / 1e8
}

/**
 * Podział każdej sztuki pozycji na {@code factor} części (worek 10 kg na 10 × 1 kg): ilość × factor, a cena to
 * wartość netto / nowa ilość, więc pozycja zostaje jednym wierszem z tą samą wartością (10 × 25,55 zł na
 * 100 × 2,555 zł).
 */
export function splitQuantity(row: DataEntryRow, factor: number): QuantitySplit | null {
  if (!canSplitQuantity(row) || !(factor > 0)) return null
  const quantity = Math.round((row.quantity ?? 0) * factor * 1000) / 1000
  if (quantity <= 0) return null
  const value = netValue(row) ?? 0
  const unitNet = roundUnitNet(value / quantity)
  const xmlValue = Math.round(quantity * unitNet * 100) / 100
  return { quantity, unitNet, value, xmlValue }
}

/** Wiersz po podziale; {@code invoiceUnit} to jednostka ilości po podziale (kg albo szt.), z niej liczy się marża. */
export function withSplitQuantity(rows: DataEntryRow[], rowId: string, split: QuantitySplit, invoiceUnit: string) {
  return rows.map((row) =>
    row.id === rowId
      ? {
          ...row,
          quantity: split.quantity,
          unitNet: split.unitNet,
          invoiceUnit,
        }
      : row,
  )
}

// ---------- walidacja przed eksportem

export type RowProblem = 'invalid-ean' | 'no-ean' | 'name-too-long' | 'no-subfamily'

export function rowProblems(row: DataEntryRow): RowProblem[] {
  const problems: RowProblem[] = []
  if (serviceKind(row)) return problems
  if (eanError(row, false)) problems.push('invalid-ean')
  // Artykuł bez EAN-u albo z kodem zastępczym z faktury (nazwa, indeks dostawcy) poszedłby do pliku z zerami.
  if ((row.ean === '' && row.name !== '') || (row.ean !== '' && row.eanFallback)) problems.push('no-ean')
  if (row.name.length > NAME_LIMIT) problems.push('name-too-long')
  if (!row.known && row.subfamilyCode === null && (row.ean !== '' || row.name !== '')) problems.push('no-subfamily')
  return problems
}

/** Status nomenklatury do koloru komórki: z kartoteki, propozycja AI albo wpisana ręcznie. */
export function nomenclatureState(row: DataEntryRow): 'known' | 'manual' | 'confirmed' | SuggestionStatus | 'empty' {
  if (row.known) return 'known'
  if (row.suggestion && !row.suggestion.confirmed && !row.edited.subfamilyCode) return row.suggestion.status
  if (row.subfamilyCode === null) return 'empty'
  return row.suggestion?.confirmed ? 'confirmed' : 'manual'
}

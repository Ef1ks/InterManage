import { formatPrice } from '@/features/documents/format'
import type { DepositKind, EntryProposal, EntryProposalLine } from '@/lib/types'

/** Spadek ceny zakupu do sprawdzenia, dopóki ustawienia sklepu się nie wczytały. */
const DEFAULT_PRICE_DROP = 30
/** Wzrost ceny zakupu do sprawdzenia (jak `DeliveryEntryService.PRICE_RISE_PERCENT`). */
const PRICE_RISE = 50
/** Różnica kaucji do pominięcia (jak `DepositCheck.TOLERANCE`), z zapasem na błąd liczb zmiennoprzecinkowych. */
const DEPOSIT_TOLERANCE = 0.0201

const BELOW_PURCHASE_FLAG = 'Cena sprzedaży poniżej ceny zakupu'

/** Koniec uwagi serwera o nowym EAN-ie, który dopisze makro (`DeliveryEntryService.newEanFlag`). */
const MACRO_ADDS_CODE = ': po zatwierdzeniu makro dopisze ten kod w Mercalys'

/** Początek uwagi serwera o za wysokiej marży (`DeliveryEntryService.highMargin`). */
export const HIGH_MARGIN_FLAG = 'Za wysoka marża'

/** Uwaga serwera przy nowym artykule, który AI uznało za produkt na kuchnię (`DeliveryEntryService.KITCHEN_FLAG`). */
const KITCHEN_FLAG = 'Nowy artykuł: AI uznało go za produkt na kuchnię'

/** Pozycja po zmianach wpisanych w podglądzie. */
type Edited = {
  /** Wpisano poprawną liczbę sztuk w opakowaniu. */
  packSize: boolean
  /** Sztuk w opakowaniu po zmianie. */
  pack: number | null
  /** Wybrano podrodzinę. */
  subfamily: boolean
  /** Pozycja oznaczona „Na kuchnię”. */
  kitchen: boolean
  unitNet: number | null
  salePrice: number | null
  subfamilyCode: string | null
  margin: number | null
  highMargin: boolean
  /** Cenę ustala Kontrola cen zakupów świeżych: bez uwag o cenie sprzedaży. */
  keepsPrice: boolean
}

/**
 * Uwagi pozycji po zmianach wpisanych w podglądzie: załatwione znikają od razu (podrodzina, sztuk w opakowaniu, cena,
 * marża), a porównanie z ceną ostatnich dostaw liczy się od nowej ceny sztuki. Bez zmian zostają uwagi z serwera.
 */
export function liveFlags(line: EntryProposalLine, edited: Edited, priceDrop = DEFAULT_PRICE_DROP) {
  const flags: string[] = []
  for (const flag of line.flags) {
    if (edited.packSize && /^(Jednostka|Sztuk w opakowaniu|Cena zakupu (niższa|wyższa))/.test(flag)) continue
    if (flag.startsWith('Nowy artykuł: wybierz podrodzinę') && edited.subfamilyCode) continue
    if (flag.startsWith('Nowy artykuł: podrodzinę') && edited.subfamily && edited.subfamilyCode) continue
    if (flag.startsWith(KITCHEN_FLAG) && !edited.kitchen) continue
    if (flag.startsWith('Brak ceny sprzedaży') && edited.salePrice !== null) continue
    if (flag === BELOW_PURCHASE_FLAG) continue
    // Kod opakowania zbiorczego nie idzie do makra (`DeliveryEntryService.accept`).
    if (edited.packSize && (edited.pack ?? 1) > 1 && flag.endsWith(MACRO_ADDS_CODE)) {
      flags.push(
        flag.slice(0, -MACRO_ADDS_CODE.length) +
          `: makro go nie dopisze, bo w opakowaniu jest ${edited.pack} szt. Jeśli tak się sprzedaje, dopisz go w Mercalys z opakowaniem ${edited.pack}`,
      )
      continue
    }
    if (flag.startsWith(HIGH_MARGIN_FLAG)) {
      if (!edited.highMargin || edited.margin === null) continue
      const margin = edited.margin.toLocaleString('pl-PL', { maximumFractionDigits: 2 })
      flags.push(flag.replace(/^Za wysoka marża [\d.,]+%/, `${HIGH_MARGIN_FLAG} ${margin}%`))
      continue
    }
    flags.push(flag)
  }
  const missing = 'Nowy artykuł: wybierz podrodzinę'
  if (!line.known && !line.manual && !edited.subfamilyCode && !flags.includes(missing)) flags.push(missing)
  const previous = line.previousPurchase
  if (edited.packSize && previous !== null && previous > 0 && edited.unitNet !== null) {
    const change = ((edited.unitNet - previous) / previous) * 100
    const text = Math.abs(change).toLocaleString('pl-PL', { maximumFractionDigits: 1 })
    if (-change >= priceDrop) flags.push(`Cena zakupu niższa o ${text}% (było ${formatPrice(previous)} zł): sprawdź`)
    else if (change >= PRICE_RISE) flags.push(`Cena zakupu wyższa o ${text}% (było ${formatPrice(previous)} zł)`)
  }
  if (edited.margin !== null && edited.margin < 0 && !edited.keepsPrice) flags.push(BELOW_PURCHASE_FLAG)
  return flags
}

type HeaderLine = Pick<
  EntryProposalLine,
  'known' | 'manual' | 'quantity' | 'subfamilyCode' | 'catalogDepositCode' | 'depositCode'
>

/**
 * Nagłówek podglądu po zmianach: kaucja z kart artykułów (sztuki × kwota kodu, jak `DepositCheck`) i uwagi do całej
 * faktury. `edited`: zmieniono kaucję albo liczbę sztuk; bez tego (i bez listy opakowań) zostaje wynik serwera.
 */
export function liveHeader(
  data: EntryProposal,
  lines: HeaderLine[],
  kinds: DepositKind[] | undefined,
  edited: boolean,
) {
  const missingSubfamily = lines.some((line) => !line.known && !line.manual && !line.subfamilyCode)
  const flags = data.flags.filter((flag) => missingSubfamily || !flag.startsWith('Propozycje nowych artykułów'))
  if (!edited || data.invoiceDeposit === null || !kinds || kinds.length === 0)
    return { flags, expectedDeposit: data.expectedDeposit }

  const values = new Map(kinds.map((kind) => [kind.code, kind.value]))
  let expected = 0
  let unknownKind = false
  for (const line of lines) {
    const code = line.depositCode || line.catalogDepositCode
    if (line.manual || !code || line.quantity === null) continue
    const value = values.get(code)
    if (value == null) unknownKind = true
    else expected += line.quantity * value
  }
  // Kod z kartoteki bez kwoty: suma nie powie, czy kaucja się zgadza, więc zostaje uwaga serwera.
  if (unknownKind) return { flags, expectedDeposit: expected }
  const rest = flags.filter((flag) => !flag.startsWith('Kaucja'))
  if (Math.abs(expected - data.invoiceDeposit) > DEPOSIT_TOLERANCE)
    rest.push(
      `Kaucja z faktury ${formatPrice(data.invoiceDeposit)} zł nie zgadza się z kaucją z kart artykułów i nowych artykułów ${formatPrice(expected)} zł: sprawdź kody kaucji`,
    )
  return { flags: rest, expectedDeposit: expected }
}

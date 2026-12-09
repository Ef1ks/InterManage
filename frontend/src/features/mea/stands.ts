import type { MeaDocumentLine } from '@/lib/types'

/**
 * Standy w formularzu MEA. Formularz z nowego API portalu mówi to wprost: pozycja standu ma `stand` (cena 0,01 zł),
 * a jego towary `standItm8` = ITM8 standu (np. „ST.G.X.STEND WALI…”, „ST.PZ.STAND KREATYWNY”).
 *
 * Starsze formularze (z pliku, MEA 71347) tego nie mają: tam pozycja standu ma nazwę „ST.STAND …” (1 sztuka
 * w kartonie), a zaraz za nią idą towary tego standu („ST. …”, 999 opakowań na palecie) aż do następnego standu albo
 * pierwszej pozycji spoza standu.
 */
const STAND_NAME = /^ST\.?\s*STAND\b/i

function isStandByName(line: MeaDocumentLine) {
  return STAND_NAME.test(line.name?.trim() ?? '')
}

function isStandItemByName(line: MeaDocumentLine) {
  return /^ST\./i.test(line.name?.trim() ?? '') || line.packsPerPallet === 999
}

/** Stand → ITM8 MEA jego towarów, oraz towar → stand, do którego należy. */
export function standsOf(lines: MeaDocumentLine[]) {
  const items = new Map<string, string[]>()
  const standOf = new Map<string, MeaDocumentLine>()
  if (lines.some((line) => line.stand || line.standItm8)) {
    const byItm8 = new Map(lines.map((line) => [line.meaItm8, line]))
    for (const line of lines) {
      if (line.stand) items.set(line.meaItm8, items.get(line.meaItm8) ?? [])
    }
    for (const line of lines) {
      const stand = line.standItm8 ? byItm8.get(line.standItm8) : undefined
      if (!stand || line.stand) continue
      if (!items.has(stand.meaItm8)) items.set(stand.meaItm8, [])
      items.get(stand.meaItm8)!.push(line.meaItm8)
      standOf.set(line.meaItm8, stand)
    }
    return { items, standOf }
  }
  let current: MeaDocumentLine | null = null
  for (const line of lines) {
    if (isStandByName(line)) {
      current = line
      items.set(line.meaItm8, [])
    } else if (current && isStandItemByName(line)) {
      items.get(current.meaItm8)!.push(line.meaItm8)
      standOf.set(line.meaItm8, current)
    } else {
      current = null
    }
  }
  return { items, standOf }
}

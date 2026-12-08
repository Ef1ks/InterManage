/** Wspólne dla pól nomenklatury: kody bez spacji, po dwie cyfry na poziom (rejon, rodzina, podrodzina). */

export const LEVEL_NAMES = ['Rejon', 'Rodzina', 'Podrodzina']

/** "250401" -> "25 04 01" jak w kartotece. */
export const displayCode = (code: string) => code.match(/\d{2}/g)?.join(' ') ?? code

/** Nazwa bez przedrostka z raportu ("12_KAWA" -> "KAWA"). */
export const cleanName = (name: string) => name.replace(/^\d+_/, '')

/** Wielkie litery bez polskich znaków, do szukania po nazwie. */
export const plain = (text: string) => text.toUpperCase().replace(/Ł/g, 'L').normalize('NFD').replace(/\p{M}/gu, '')

/** Kody nadrzędne: dla 250401 to 25 i 2504. */
export const ancestorsOf = (code: string) => {
  const result: string[] = []
  for (let length = 2; length < code.length; length += 2) result.push(code.slice(0, length))
  return result
}

export const parentOf = (code: string) => (code.length > 2 ? code.slice(0, -2) : '')

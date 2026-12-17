/** Fragment tekstu: zwykły albo link (`href` gotowy do otwarcia: adres strony albo `tel:`). */
export type TextPart = { text: string; href?: string; phone?: boolean }

const URL_PATTERN = /\b(?:https?:\/\/|www\.)[^\s<>"]+/gi
// Znaki, którymi zdanie zwykle kończy się po linku, a nie należą do adresu.
const TRAILING = /[.,;:!?'"]+$/
// Polski numer: komórkowy 3-3-3 albo stacjonarny 2-3-2-2, ze spacjami, myślnikami albo bez, z +48 / 0048 / (+48) lub bez.
const PHONE_PATTERN =
  /(?:(?:\+|00)48[ -]?|\(\+?48\)[ -]?)?(?:\d{3}[ -]?\d{3}[ -]?\d{3}|\d{2}[ -]\d{3}[ -]\d{2}[ -]\d{2})/g

/** Dzieli tekst na zwykłe fragmenty, linki `http(s)://…` / `www.…` i numery telefonów. */
export function linkParts(text: string): TextPart[] {
  const parts: TextPart[] = []
  let last = 0
  for (const match of text.matchAll(URL_PATTERN)) {
    const index = match.index ?? 0
    let url = match[0].replace(TRAILING, '')
    // Nawias zamykający bez otwierającego w adresie to nawias zdania: „(zobacz https://a.pl)”.
    while (url.endsWith(')') && (url.match(/\(/g)?.length ?? 0) < (url.match(/\)/g)?.length ?? 0)) {
      url = url.slice(0, -1).replace(TRAILING, '')
    }
    if (!url) continue
    if (index > last) parts.push(...phoneParts(text.slice(last, index)))
    parts.push({ text: url, href: /^https?:\/\//i.test(url) ? url : `https://${url}` })
    last = index + url.length
  }
  if (last < text.length) parts.push(...phoneParts(text.slice(last)))
  return parts
}

function phoneParts(text: string): TextPart[] {
  const parts: TextPart[] = []
  let last = 0
  for (const match of text.matchAll(PHONE_PATTERN)) {
    const index = match.index ?? 0
    const end = index + match[0].length
    // Część dłuższego ciągu cyfr (EAN, numer dokumentu, kwota) to nie telefon.
    if (/[\p{L}\d,.+]/u.test(text[index - 1] ?? '') || /^(?:[\p{L}\d]|[,.]\d)/u.test(text.slice(end, end + 2))) continue
    const digits = match[0].replace(/\D/g, '')
    const national = digits.length > 9 ? digits.slice(-9) : digits
    if (index > last) parts.push({ text: text.slice(last, index) })
    parts.push({ text: match[0], href: `tel:+48${national}`, phone: true })
    last = end
  }
  if (last < text.length) parts.push({ text: text.slice(last) })
  return parts
}

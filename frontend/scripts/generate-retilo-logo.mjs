// Generator grafik Retilo: z SVG w frontend/public/retilo robi dane liter (web, components/retilo-logo-data.ts),
// kawałki PNG z logo-pieces.ts (mobile, kiosk), ikony (PWA, mobile, kiosk) i logo kolektora (PNG do folderu z 2. argumentu).
// Uruchamiać po zmianie plików w public/retilo, poza projektem (biblioteka nie jest zależnością frontu):
//   npm i @resvg/resvg-js   (w osobnym folderze), potem node generate-retilo-logo.mjs <repo> <folder na collector-logo.png>
// collector-logo.png zamienić na 24-bitowy BMP w collector/res/logo.bmp (np. Pillow: Image.open(...).convert('RGB').save(...)).
import { Resvg } from '@resvg/resvg-js'
import fs from 'node:fs'
import path from 'node:path'

const repo = process.argv[2]
const src = path.join(repo, 'frontend/public/retilo')
const read = (f) => fs.readFileSync(path.join(src, f), 'utf8')

const full = read('retilo-logo-black-full.svg')
const text = read('retilo-logo-black-text.svg')

const lettersD = full.match(/<path d="(M17\.3[^"]+)" fill="#0B0C0E"/)[1]
const appD = full.match(/id="retilo-app-light" d="([^"]+)"/)[1]
const swoopD = full.match(/<path d="(M276 144[^"]+)"/)[1]
const taglineD = text.match(/fill-rule="evenodd" d="([^"]+)"/)[1]

const split = (d) => d.split(/ (?=M)/)
const [r, e, t, i, l, o] = split(lettersD)
const [a, p1, p2] = split(appD)
const circle = (cx, cy, rad) => `M${cx - rad} ${cy}a${rad} ${rad} 0 1 0 ${2 * rad} 0a${rad} ${rad} 0 1 0 ${-2 * rad} 0Z`

// Kolejność: litery bliżej środka napisu wjeżdżają pierwsze („ret” z lewej, „ilo” z prawej).
const pieces = [
  { id: 'r', d: r, tone: 'ink', motion: 'left', order: 2, in: ['plain', 'text', 'full'] },
  { id: 'e', d: e, tone: 'ink', motion: 'left', order: 1, in: ['plain', 'text', 'full'] },
  { id: 't', d: t, tone: 'ink', motion: 'left', order: 0, in: ['plain', 'text', 'full'] },
  { id: 'i', d: i, tone: 'ink', motion: 'right', order: 0, in: ['plain', 'text', 'full'] },
  { id: 'l', d: l, tone: 'ink', motion: 'right', order: 1, in: ['plain', 'text', 'full'] },
  { id: 'o', d: o, tone: 'ink', motion: 'right', order: 2, in: ['plain', 'text', 'full'] },
  { id: 'swoop', d: swoopD, tone: 'ink', motion: 'bar', order: 0, in: ['full'], masked: true },
  { id: 'a', d: a, tone: 'muted', motion: 'rise', order: 0, in: ['full'] },
  { id: 'p1', d: p1, tone: 'muted', motion: 'rise', order: 1, in: ['full'] },
  { id: 'p2', d: p2, tone: 'muted', motion: 'rise', order: 2, in: ['full'] },
  { id: 'tagline', d: taglineD, tone: 'muted', motion: 'rise', order: 0, in: ['text'], evenodd: true },
  { id: 'dot', d: circle(215.3, 33.5, 10.5), tone: 'brand', motion: 'accent', order: 0, in: ['plain', 'text', 'full'] },
  { id: 'period', d: circle(338.2, 109.8, 8.8), tone: 'brand', motion: 'accent', order: 1, in: ['full'] },
]

const MASK = `<mask id="m" maskUnits="userSpaceOnUse" x="0" y="0" width="500" height="172"><rect width="500" height="172" fill="#fff"/><path d="${appD}" fill="#000" stroke="#000" stroke-width="7" stroke-linejoin="round"/></mask>`

function pieceSvg(piece, viewBox, fill = '#fff') {
  const rule = piece.evenodd ? ' fill-rule="evenodd"' : ''
  const mask = piece.masked ? ' mask="url(#m)"' : ''
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="${viewBox}"><defs>${MASK}</defs><g${mask}><path d="${piece.d}" fill="${fill}"${rule}/></g></svg>`
}

const round = (n) => Math.round(n * 100) / 100
for (const piece of pieces) {
  const box = new Resvg(pieceSvg(piece, '0 0 500 172')).getBBox()
  // Zapas na wygładzanie krawędzi.
  piece.box = { x: round(box.x - 1), y: round(box.y - 1), w: round(box.width + 2), h: round(box.height + 2) }
}

function frameOf(variant) {
  const inside = pieces.filter((p) => p.in.includes(variant))
  const x0 = Math.min(...inside.map((p) => p.box.x))
  const y0 = Math.min(...inside.map((p) => p.box.y))
  const x1 = Math.max(...inside.map((p) => p.box.x + p.box.w))
  const y1 = Math.max(...inside.map((p) => p.box.y + p.box.h))
  return { x: round(x0), y: round(y0), w: round(x1 - x0), h: round(y1 - y0) }
}
const frames = { plain: frameOf('plain'), text: frameOf('text'), full: frameOf('full') }

// ---- web: ścieżki do SVG w kodzie ----
const header = '// Wygenerowane z frontend/public/retilo (retilo-logo-black-full.svg i -text.svg). Nie edytować ręcznie.\n'
const web =
  header +
  `
export type LogoTone = 'ink' | 'muted' | 'brand'
export type LogoMotion = 'left' | 'right' | 'bar' | 'rise' | 'accent'
export type LogoVariant = 'plain' | 'text' | 'full'

export type LogoPiece = {
  id: string
  d: string
  tone: LogoTone
  motion: LogoMotion
  order: number
  variants: LogoVariant[]
  /** Pas pod „.app” ma wycięcie wokół liter (maska z \`LOGO_APP_PATH\`). */
  masked?: boolean
  evenOdd?: boolean
}

/** Kadr każdego wariantu w jednostkach SVG (x, y, szerokość, wysokość). */
export const LOGO_FRAMES: Record<LogoVariant, { x: number; y: number; w: number; h: number }> = ${JSON.stringify(frames)}

/** Litery „app” do maski wycinającej pas. */
export const LOGO_APP_PATH = ${JSON.stringify(appD)}

export const LOGO_PIECES: LogoPiece[] = [
${pieces
  .map(
    (p) =>
      `  { id: '${p.id}', d: ${JSON.stringify(p.d)}, tone: '${p.tone}', motion: '${p.motion}', order: ${p.order}, variants: ${JSON.stringify(p.in).replaceAll('"', "'")}${p.masked ? ', masked: true' : ''}${p.evenodd ? ', evenOdd: true' : ''} },`,
  )
  .join('\n')}
]
`
fs.writeFileSync(path.join(repo, 'frontend/src/components/retilo-logo-data.ts'), web)

// ---- mobile i kiosk: białe kawałki PNG (kolor daje tintColor) ----
const SCALE = 3
for (const app of ['mobile', 'kiosk']) {
  const dir = path.join(repo, app, 'assets/logo')
  fs.rmSync(dir, { recursive: true, force: true })
  fs.mkdirSync(dir, { recursive: true })
  for (const piece of pieces) {
    const { x, y, w, h } = piece.box
    const png = new Resvg(pieceSvg(piece, `${x} ${y} ${w} ${h}`), { fitTo: { mode: 'width', value: Math.ceil(w * SCALE) } })
      .render()
      .asPng()
    fs.writeFileSync(path.join(dir, `${piece.id}.png`), png)
  }
  const rn =
    header +
    `import type { ImageSourcePropType } from 'react-native'

export type LogoTone = 'ink' | 'muted' | 'brand'
export type LogoMotion = 'left' | 'right' | 'bar' | 'rise' | 'accent'
export type LogoVariant = 'plain' | 'text' | 'full'

export type LogoPiece = {
  id: string
  /** Biały kształt na przezroczystym tle, kolor nadaje \`tintColor\`. */
  source: ImageSourcePropType
  /** Położenie w jednostkach SVG (x, y, szerokość, wysokość). */
  box: { x: number; y: number; w: number; h: number }
  tone: LogoTone
  motion: LogoMotion
  order: number
  variants: LogoVariant[]
}

export const LOGO_FRAMES: Record<LogoVariant, { x: number; y: number; w: number; h: number }> = ${JSON.stringify(frames)}

export const LOGO_PIECES: LogoPiece[] = [
${pieces
  .map(
    (p) =>
      `  { id: '${p.id}', source: require('../../assets/logo/${p.id}.png'), box: ${JSON.stringify(p.box)}, tone: '${p.tone}', motion: '${p.motion}', order: ${p.order}, variants: ${JSON.stringify(p.in).replaceAll('"', "'")} },`,
  )
  .join('\n')}
]
`
  fs.writeFileSync(path.join(repo, app, 'src/components/logo-pieces.ts'), rn)
}

// ---- ikony ----
const appIcon = read('reitlo-logo-app.svg')
const favicon = read('favicon.svg')
const render = (svg, size) => new Resvg(svg, { fitTo: { mode: 'width', value: size } }).render().asPng()
const write = (file, data) => fs.writeFileSync(path.join(repo, file), data)

write('frontend/public/app-icon-192.png', render(appIcon, 192))
write('frontend/public/app-icon-512.png', render(appIcon, 512))
fs.copyFileSync(path.join(src, 'favicon.svg'), path.join(repo, 'frontend/public/favicon.svg'))

// iOS i sklep z aplikacjami same zaokrąglają rogi: ikona pełna, bez przezroczystości.
const square = appIcon.replace('rx="112"', 'rx="0"')
const mark = appIcon.replace(/<rect[^>]*\/>/, '')
const markWhite = mark.replace(/fill="#[0-9A-Fa-f]{6}"/g, 'fill="#FFFFFF"')
const solid = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512"><rect width="512" height="512" fill="#111315"/></svg>'
for (const app of ['mobile', 'kiosk']) {
  write(`${app}/assets/icon.png`, render(square, 1024))
  write(`${app}/assets/android-icon-background.png`, render(solid, 1024))
  write(`${app}/assets/android-icon-foreground.png`, render(mark, 1024))
  write(`${app}/assets/android-icon-monochrome.png`, render(markWhite, 1024))
  write(`${app}/assets/favicon.png`, render(favicon, 48))
}

// ---- kolektor: biały napis na kolorze paska (Theme.Ink), 24 px wysokości ----
const plain = frames.plain
const collectorSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="${plain.x} ${plain.y} ${plain.w} ${plain.h}"><rect x="${plain.x}" y="${plain.y}" width="${plain.w}" height="${plain.h}" fill="#111111"/>${pieces
  .filter((p) => p.in.includes('plain'))
  .map((p) => `<path d="${p.d}" fill="${p.tone === 'brand' ? '#D62839' : '#FFFFFF'}"/>`)
  .join('')}</svg>`
fs.writeFileSync(path.join(process.argv[3], 'collector-logo.png'), new Resvg(collectorSvg, { fitTo: { mode: 'height', value: 22 } }).render().asPng())

console.log(JSON.stringify(frames))

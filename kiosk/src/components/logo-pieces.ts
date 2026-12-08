// Wygenerowane z frontend/public/retilo (retilo-logo-black-full.svg i -text.svg). Nie edytować ręcznie.
import type { ImageSourcePropType } from 'react-native'

export type LogoTone = 'ink' | 'muted' | 'brand'
export type LogoMotion = 'left' | 'right' | 'bar' | 'rise' | 'accent'
export type LogoVariant = 'plain' | 'text' | 'full'

export type LogoPiece = {
  id: string
  /** Biały kształt na przezroczystym tle, kolor nadaje `tintColor`. */
  source: ImageSourcePropType
  /** Położenie w jednostkach SVG (x, y, szerokość, wysokość). */
  box: { x: number; y: number; w: number; h: number }
  tone: LogoTone
  motion: LogoMotion
  order: number
  variants: LogoVariant[]
}

export const LOGO_FRAMES: Record<LogoVariant, { x: number; y: number; w: number; h: number }> = {
  plain: { x: 16.3, y: 22, w: 310.9, h: 98.2 },
  text: { x: 16.3, y: 22, w: 310.9, h: 136.7 },
  full: { x: 16.3, y: 22, w: 468.6, h: 123 },
}

export const LOGO_PIECES: LogoPiece[] = [
  {
    id: 'r',
    source: require('../../assets/logo/r.png'),
    box: { x: 16.3, y: 49.4, w: 58.2, h: 69.6 },
    tone: 'ink',
    motion: 'left',
    order: 2,
    variants: ['plain', 'text', 'full'],
  },
  {
    id: 'e',
    source: require('../../assets/logo/e.png'),
    box: { x: 68.9, y: 49.4, w: 63.9, h: 70.8 },
    tone: 'ink',
    motion: 'left',
    order: 1,
    variants: ['plain', 'text', 'full'],
  },
  {
    id: 't',
    source: require('../../assets/logo/t.png'),
    box: { x: 135.1, y: 37.3, w: 54.4, h: 82.9 },
    tone: 'ink',
    motion: 'left',
    order: 0,
    variants: ['plain', 'text', 'full'],
  },
  {
    id: 'i',
    source: require('../../assets/logo/i.png'),
    box: { x: 185.1, y: 50.6, w: 38.8, h: 68.4 },
    tone: 'ink',
    motion: 'right',
    order: 0,
    variants: ['plain', 'text', 'full'],
  },
  {
    id: 'l',
    source: require('../../assets/logo/l.png'),
    box: { x: 222.1, y: 25.8, w: 44, h: 93.2 },
    tone: 'ink',
    motion: 'right',
    order: 1,
    variants: ['plain', 'text', 'full'],
  },
  {
    id: 'o',
    source: require('../../assets/logo/o.png'),
    box: { x: 262.2, y: 49.4, w: 65, h: 70.8 },
    tone: 'ink',
    motion: 'right',
    order: 2,
    variants: ['plain', 'text', 'full'],
  },
  {
    id: 'swoop',
    source: require('../../assets/logo/swoop.png'),
    box: { x: 275, y: 124.45, w: 209.9, h: 20.55 },
    tone: 'ink',
    motion: 'bar',
    order: 0,
    variants: ['full'],
  },
  {
    id: 'a',
    source: require('../../assets/logo/a.png'),
    box: { x: 352.1, y: 74.2, w: 44.2, h: 45.6 },
    tone: 'muted',
    motion: 'rise',
    order: 0,
    variants: ['full'],
  },
  {
    id: 'p1',
    source: require('../../assets/logo/p1.png'),
    box: { x: 390.6, y: 74.2, w: 48, h: 63 },
    tone: 'muted',
    motion: 'rise',
    order: 1,
    variants: ['full'],
  },
  {
    id: 'p2',
    source: require('../../assets/logo/p2.png'),
    box: { x: 435.2, y: 74.2, w: 48.1, h: 63 },
    tone: 'muted',
    motion: 'rise',
    order: 2,
    variants: ['full'],
  },
  {
    id: 'tagline',
    source: require('../../assets/logo/tagline.png'),
    box: { x: 16.3, y: 135.5, w: 310.9, h: 23.2 },
    tone: 'muted',
    motion: 'rise',
    order: 0,
    variants: ['text'],
  },
  {
    id: 'dot',
    source: require('../../assets/logo/dot.png'),
    box: { x: 203.8, y: 22, w: 23, h: 23 },
    tone: 'brand',
    motion: 'accent',
    order: 0,
    variants: ['plain', 'text', 'full'],
  },
  {
    id: 'period',
    source: require('../../assets/logo/period.png'),
    box: { x: 328.4, y: 100, w: 19.6, h: 19.6 },
    tone: 'brand',
    motion: 'accent',
    order: 1,
    variants: ['full'],
  },
]

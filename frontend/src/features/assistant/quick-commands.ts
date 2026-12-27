import {
  BadgePercentIcon,
  BanIcon,
  BarcodeIcon,
  ChartColumnIcon,
  type LucideIcon,
  PackageSearchIcon,
  ScaleIcon,
  ScanBarcodeIcon,
  Trash2Icon,
  ShoppingBasketIcon,
  TagIcon,
  TruckIcon,
} from 'lucide-react'

import type { AssistantMessage, QuickCommand, QuickRequest } from './api'

/** Dodatkowe pola polecenia poza kodem. */
type Extra = 'price' | 'to' | 'soldBy'

export type QuickCommandInfo = {
  label: string
  icon: LucideIcon
  /** Nagłówek, od którego serwer zaczyna zapis polecenia w rozmowie (`AssistantQuickCommands`). */
  asked: string
  fields: Extra[]
}

export const QUICK_COMMANDS: Record<QuickCommand, QuickCommandInfo> = {
  ARTICLE: { label: 'Sprawdź artykuł', icon: PackageSearchIcon, asked: 'Sprawdź artykuł', fields: [] },
  SALES: { label: 'Sprzedaż z 30 dni', icon: ChartColumnIcon, asked: 'Sprzedaż z 30 dni', fields: [] },
  PURCHASES: { label: 'Ostatnie dostawy', icon: TruckIcon, asked: 'Ostatnie dostawy', fields: [] },
  LINK: { label: 'Kod się nie czyta', icon: ScanBarcodeIcon, asked: 'Kod się nie czyta', fields: [] },
  DELETE_CODE: { label: 'Usuń kod EAN', icon: Trash2Icon, asked: 'Usuń kod EAN', fields: [] },
  PROMO_CODES: { label: 'Kody przeceny 30/50/70', icon: BarcodeIcon, asked: 'Kody przeceny', fields: [] },
  PLU: { label: 'Załóż kod PLU', icon: ScaleIcon, asked: 'Kod PLU', fields: [] },
  PRICE: { label: 'Zmień cenę', icon: TagIcon, asked: 'Zmiana ceny', fields: ['price'] },
  PROMOTION: { label: 'Ustaw promocję', icon: BadgePercentIcon, asked: 'Promocja', fields: ['price', 'to'] },
  SALE_FIX: {
    label: 'Nie przechodzi przez kasę',
    icon: ShoppingBasketIcon,
    asked: 'Nie przechodzi przez kasę',
    fields: ['soldBy'],
  },
  BLOCK: { label: 'Zablokuj sprzedaż', icon: BanIcon, asked: 'Zablokuj sprzedaż', fields: [] },
}

export const QUICK_GROUPS: { label: string; commands: QuickCommand[] }[] = [
  { label: 'Sprawdź', commands: ['ARTICLE', 'SALES', 'PURCHASES'] },
  { label: 'Kody', commands: ['LINK', 'DELETE_CODE', 'PROMO_CODES', 'PLU'] },
  { label: 'Cena i kasa', commands: ['PRICE', 'PROMOTION', 'SALE_FIX', 'BLOCK'] },
]

/** Otwarte polecenie: to, co osoba wpisała; `id` odróżnia kolejne otwarcia (pole kodu dostaje wtedy fokus). */
export type QuickDraft = {
  id: number
  command: QuickCommand
  code: string
  target: string
  price: string
  to: string
  soldBy: 'catalog' | 'weight' | 'piece'
}

let nextId = 0

export const quickDraft = (command: QuickCommand, code = ''): QuickDraft => ({
  id: ++nextId,
  command,
  code,
  target: '',
  price: '',
  to: '',
  soldBy: 'catalog',
})

/** Cena wpisana z przecinkiem albo kropką, do grosza; `null` = zła. */
export function quickPrice(text: string): number | null {
  const clean = text.replace(/\s|zł/g, '').replace(',', '.')
  return /^\d+(\.\d{1,2})?$/.test(clean) && Number(clean) > 0 ? Number(clean) : null
}

/** Czego brakuje do wykonania: nazwa pola do ustawienia kursora i komunikat. */
export function missingField(draft: QuickDraft): { field: 'code' | 'price' | 'to'; message: string } | null {
  if (!/^\d{4,14}$/.test(draft.code.replace(/\s/g, ''))) {
    return { field: 'code', message: 'Podaj kod EAN albo ITM8 (same cyfry)' }
  }
  const { fields } = QUICK_COMMANDS[draft.command]
  if (fields.includes('price') && quickPrice(draft.price) === null) {
    return { field: 'price', message: 'Podaj cenę, np. 12,99' }
  }
  if (fields.includes('to') && !draft.to) return { field: 'to', message: 'Podaj ostatni dzień promocji' }
  return null
}

export function quickRequest(draft: QuickDraft): QuickRequest {
  const { fields } = QUICK_COMMANDS[draft.command]
  return {
    command: draft.command,
    code: draft.code.replace(/\s/g, ''),
    ...(draft.target.trim() && { target: draft.target.replace(/\s/g, '') }),
    ...(fields.includes('price') && { price: quickPrice(draft.price) ?? undefined }),
    ...(fields.includes('to') && { to: draft.to }),
    ...(draft.soldBy !== 'catalog' && { weighed: draft.soldBy === 'weight' }),
  }
}

/** Czy polecenie było już w tej rozmowie dla tego artykułu (serwer zapisuje je z kodem w nawiasie). */
export const alreadyAsked = (messages: AssistantMessage[], command: QuickCommand, codes: (string | null)[]) =>
  messages.some(
    ({ role, content }) =>
      role === 'USER' &&
      content.startsWith(`${QUICK_COMMANDS[command].asked}: `) &&
      codes.some((code) => code && content.includes(code)),
  )

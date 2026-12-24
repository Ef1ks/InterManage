import { useColorScheme } from 'react-native'

import type { ChatTheme } from './types'

/** Kolory czatu jak w przeglądarce (tokeny `chat-*` w frontend/src/index.css): moje dymki zielone, cudze białe. */
const light = {
  out: '#d9fdd3',
  in: '#ffffff',
  text: '#111b21',
  meta: '#54656f',
  tick: '#0277b5',
  accent: '#00805f',
  accentText: '#ffffff',
  /** Cytat i dokument na dymku. */
  insetOut: 'rgba(0,70,40,0.08)',
  insetIn: 'rgba(17,27,33,0.05)',
  wallpaper: '#efeae2',
  doodle: 'rgba(92,72,40,0.1)',
}

const dark: typeof light = {
  out: '#144d37',
  in: '#23272b',
  text: '#e9edef',
  meta: '#a9b8b1',
  tick: '#53bdeb',
  accent: '#21c063',
  accentText: '#0b0c0e',
  insetOut: 'rgba(0,0,0,0.18)',
  insetIn: 'rgba(255,255,255,0.06)',
  wallpaper: '#0f1214',
  doodle: 'rgba(255,255,255,0.05)',
}

export type ChatColors = typeof light

export function useChatColors(): ChatColors {
  return useColorScheme() === 'dark' ? dark : light
}

/** Kolory imion w grupie (jak w WhatsAppie): ten sam kolor osoby na każdym urządzeniu, z jej identyfikatora. */
const NAMES = {
  light: ['#be123c', '#c2410c', '#047857', '#0f766e', '#0369a1', '#4338ca', '#6d28d9', '#a21caf'],
  dark: ['#fda4af', '#fdba74', '#6ee7b7', '#5eead4', '#7dd3fc', '#a5b4fc', '#c4b5fd', '#f0abfc'],
}

export function nameColor(id: string | null, dark: boolean): string {
  let hash = 0
  for (const char of id ?? '') hash = (hash * 31 + char.charCodeAt(0)) >>> 0
  return NAMES[dark ? 'dark' : 'light'][hash % NAMES.light.length]
}

/** Motywy czatu (tło rozmowy): te same klucze i kolory co w przeglądarce (features/chat/themes.ts). */
export const CHAT_THEMES: { key: ChatTheme; label: string; light: string; dark: string }[] = [
  { key: 'DEFAULT', label: 'Domyślny', light: '#efeae2', dark: '#0f1214' },
  { key: 'DOODLE', label: 'Gładki', light: '#efeae2', dark: '#0f1214' },
  { key: 'SAND', label: 'Piasek', light: '#f3e6c8', dark: '#2b2418' },
  { key: 'PEACH', label: 'Brzoskwinia', light: '#fbd9c2', dark: '#2f1f14' },
  { key: 'ROSE', label: 'Róż', light: '#f5d3da', dark: '#2f181d' },
  { key: 'LAVENDER', label: 'Lawenda', light: '#ddd2f2', dark: '#221a33' },
  { key: 'SKY', label: 'Niebo', light: '#c9dff2', dark: '#132233' },
  { key: 'MINT', label: 'Mięta', light: '#c9e6d6', dark: '#14261d' },
  { key: 'SLATE', label: 'Grafit', light: '#d3d9e0', dark: '#1c2128' },
]

/** Tło motywu i kolor rysunków (`null` przy „Gładkim”). */
export function chatThemeColors(theme: ChatTheme | undefined, isDark: boolean) {
  const found = CHAT_THEMES.find((item) => item.key === theme) ?? CHAT_THEMES[0]
  return {
    background: isDark ? found.dark : found.light,
    doodle: found.key === 'DOODLE' ? null : (isDark ? dark : light).doodle,
  }
}

/*
 * Przejście do wiadomości z wyniku szukania: ekran informacji zostawia prośbę i wraca, a rozmowa doczytuje starsze
 * porcje, aż ją znajdzie, przewija i na chwilę ją podświetla.
 */
let pendingJump: { conversationId: string; messageId: string } | null = null

export function requestJump(conversationId: string, messageId: string) {
  pendingJump = { conversationId, messageId }
}

export function takeJump(conversationId: string) {
  if (pendingJump?.conversationId !== conversationId) return null
  const jump = pendingJump
  pendingJump = null
  return jump.messageId
}

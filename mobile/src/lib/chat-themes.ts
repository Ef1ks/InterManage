import { useColorScheme } from 'react-native'

import type { ChatTheme } from './types'

/**
 * Kolory czatu z motywu aplikacji (`lib/theme.ts`, na stronie tokeny `chat-*`): moje dymki i przyciski w kolorze
 * `primary`, cudze na karcie. Treść mojego dymka bierze kolory z `mineColors`, bo jego tło jest odwrócone.
 */
const light = {
  out: '#1c1917',
  in: '#ffffff',
  text: '#1c1917',
  meta: '#6b6661',
  tick: '#0277b5',
  link: '#1e3a8a',
  danger: '#b91c1c',
  accent: '#1c1917',
  accentText: '#ffffff',
  /** Cytat, dokument, kod i kreski na dymku. */
  inset: 'rgba(28,25,23,0.08)',
  wallpaper: '#f5f5f4',
  doodle: 'rgba(28,25,23,0.06)',
}

const dark: typeof light = {
  out: '#f5f5f4',
  in: '#292524',
  text: '#f5f5f4',
  meta: '#a8a29e',
  tick: '#53bdeb',
  link: '#93c5fd',
  danger: '#f87171',
  accent: '#f5f5f4',
  accentText: '#1c1917',
  inset: 'rgba(255,255,255,0.08)',
  wallpaper: '#0c0a09',
  doodle: 'rgba(255,255,255,0.05)',
}

export type ChatColors = typeof light

/** Na moim dymku tekst, cytat, ankieta, ptaszki i linki mają kolory drugiego motywu. */
const lightMine: ChatColors = {
  ...light,
  text: '#ffffff',
  meta: '#b8b2ad',
  tick: dark.tick,
  link: dark.link,
  danger: dark.danger,
  accent: '#ffffff',
  accentText: '#1c1917',
  inset: 'rgba(255,255,255,0.15)',
}

const darkMine: ChatColors = {
  ...dark,
  text: '#1c1917',
  meta: '#57534e',
  tick: light.tick,
  link: light.link,
  danger: light.danger,
  accent: '#1c1917',
  accentText: '#ffffff',
  inset: 'rgba(28,25,23,0.1)',
}

export function mineColors(colors: ChatColors): ChatColors {
  return colors === dark ? darkMine : lightMine
}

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

/** Motywy czatu (tło rozmowy): te same klucze co w przeglądarce (features/chat/themes.ts). */
export const CHAT_THEMES: { key: ChatTheme; label: string; light: string; dark: string }[] = [
  { key: 'DEFAULT', label: 'Domyślny', light: light.wallpaper, dark: dark.wallpaper },
  { key: 'DOODLE', label: 'Gładki', light: light.wallpaper, dark: dark.wallpaper },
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

import type { CSSProperties } from 'react'

import type { ChatTheme } from '@/lib/types'

/**
 * Motywy czatu (tło rozmowy) jak w WhatsAppie. Te same klucze w aplikacji mobilnej (mobile/src/lib/chat-themes.ts);
 * „Domyślny” i „Gładki” mają tam tło z jej motywu.
 * Kolory są stonowane, żeby dymki (moje w kolorze primary, cudze białe) dalej się odróżniały, osobno dla jasnego i ciemnego motywu.
 */
export const CHAT_THEMES: { key: ChatTheme; label: string; light: string; dark: string }[] = [
  { key: 'DEFAULT', label: 'Domyślny', light: '#f1f3f5', dark: '#111315' },
  { key: 'DOODLE', label: 'Gładki', light: '#f1f3f5', dark: '#111315' },
  { key: 'SAND', label: 'Piasek', light: '#f3e6c8', dark: '#2b2418' },
  { key: 'PEACH', label: 'Brzoskwinia', light: '#fbd9c2', dark: '#2f1f14' },
  { key: 'ROSE', label: 'Róż', light: '#f5d3da', dark: '#2f181d' },
  { key: 'LAVENDER', label: 'Lawenda', light: '#ddd2f2', dark: '#221a33' },
  { key: 'SKY', label: 'Niebo', light: '#c9dff2', dark: '#132233' },
  { key: 'MINT', label: 'Mięta', light: '#c9e6d6', dark: '#14261d' },
  { key: 'SLATE', label: 'Grafit', light: '#d3d9e0', dark: '#1c2128' },
]

/** Tapeta rozmowy: kolor motywu w wariancie jasnym albo ciemnym aplikacji i rysunki (klasa `chat-wallpaper`). */
export function chatThemeStyle(theme: ChatTheme | undefined, dark: boolean): CSSProperties {
  const found = CHAT_THEMES.find((item) => item.key === theme) ?? CHAT_THEMES[0]
  return {
    '--chat-wallpaper': dark ? found.dark : found.light,
    ...(found.key === 'DOODLE' && { '--chat-doodle': 'transparent' }),
  } as CSSProperties
}

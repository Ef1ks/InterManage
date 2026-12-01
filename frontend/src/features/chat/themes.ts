import type { CSSProperties } from 'react'

import type { ChatTheme } from '@/lib/types'

/**
 * Motywy czatu (tło rozmowy) jak w WhatsAppie. Te same klucze i kolory w aplikacji mobilnej (mobile/src/lib/chat-themes.ts).
 * Kolory są stonowane, żeby dymki (bg-muted, bg-primary) dalej się odróżniały, osobno dla jasnego i ciemnego motywu.
 */
export const CHAT_THEMES: { key: ChatTheme; label: string; light: string; dark: string }[] = [
  { key: 'DEFAULT', label: 'Domyślny', light: 'transparent', dark: 'transparent' },
  { key: 'DOODLE', label: 'Kropki', light: '#efe7dd', dark: '#1b1a18' },
  { key: 'SAND', label: 'Piasek', light: '#f3ead8', dark: '#2b2418' },
  { key: 'PEACH', label: 'Brzoskwinia', light: '#fbe3d2', dark: '#2f1f14' },
  { key: 'ROSE', label: 'Róż', light: '#f6e0e4', dark: '#2f181d' },
  { key: 'LAVENDER', label: 'Lawenda', light: '#e8e1f5', dark: '#221a33' },
  { key: 'SKY', label: 'Niebo', light: '#dbe9f6', dark: '#132233' },
  { key: 'MINT', label: 'Mięta', light: '#dcefe3', dark: '#14261d' },
  { key: 'SLATE', label: 'Grafit', light: '#dfe3e8', dark: '#1c2128' },
]

/** Tło listy wiadomości: kolor motywu w wariancie jasnym albo ciemnym aplikacji, przy „Kropkach” wzór. */
export function chatThemeStyle(theme: ChatTheme | undefined, dark: boolean): CSSProperties | undefined {
  const found = CHAT_THEMES.find((item) => item.key === theme)
  if (!found || found.key === 'DEFAULT') return undefined
  const style: CSSProperties = { backgroundColor: dark ? found.dark : found.light }
  if (found.key === 'DOODLE') {
    style.backgroundImage = `radial-gradient(${dark ? 'rgba(255,255,255,0.07)' : 'rgba(110,90,60,0.14)'} 1.2px, transparent 1.6px)`
    style.backgroundSize = '18px 18px'
  }
  return style
}

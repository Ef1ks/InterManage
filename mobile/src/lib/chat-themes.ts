import type { ChatTheme } from './types'

/** Motywy czatu (tło rozmowy) jak w WhatsAppie: te same klucze i kolory co w przeglądarce (features/chat/themes.ts). */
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

/** Kolor tła motywu (`null` = tło ekranu) i kolor kropek przy „Kropkach”. */
export function chatThemeColors(theme: ChatTheme | undefined, dark: boolean) {
  const found = CHAT_THEMES.find((item) => item.key === theme)
  if (!found || found.key === 'DEFAULT') return null
  return {
    background: dark ? found.dark : found.light,
    dots: found.key === 'DOODLE' ? (dark ? 'rgba(255,255,255,0.07)' : 'rgba(110,90,60,0.16)') : null,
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

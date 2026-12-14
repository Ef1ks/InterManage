import Constants from 'expo-constants'

import { readStored, writeStored } from './storage'
import type { UsbFormat } from './uid'

const SERVER_KEY = 'kiosk.server'
const READER_KEY = 'kiosk.readerKey'
const USB_FORMAT_KEY = 'kiosk.usbFormat'
const SCREENSAVER_KEY = 'kiosk.screensaver'

export const DEFAULT_SERVER: string =
  (Constants.expoConfig?.extra as { apiUrl?: string } | undefined)?.apiUrl ?? 'https://retilo.app'

/**
 * Ustawienia urządzenia: serwer, klucz czytnika z Ustawień Czasu pracy, format czytnika USB i zdjęcie wygaszacza (tło
 * konta kierownika ustawione w trybie kart, `null` = bez wygaszacza).
 */
export type KioskConfig = {
  server: string
  readerKey: string | null
  usbFormat: UsbFormat
  screensaverUrl: string | null
}

let current: KioskConfig = { server: DEFAULT_SERVER, readerKey: null, usbFormat: 'AUTO', screensaverUrl: null }

export const config = () => current

export async function loadConfig() {
  const [server, readerKey, usbFormat, screensaverUrl] = await Promise.all([
    readStored(SERVER_KEY),
    readStored(READER_KEY),
    readStored(USB_FORMAT_KEY),
    readStored(SCREENSAVER_KEY),
  ])
  // Produkcja przeszła z intermanage.pl na retilo.app (ten sam backend, klucz czytnika zostaje ważny).
  const migrated = server === 'https://intermanage.pl' ? 'https://retilo.app' : server
  if (migrated && migrated !== server) void writeStored(SERVER_KEY, migrated)
  current = {
    server: migrated || DEFAULT_SERVER,
    readerKey: readerKey || null,
    usbFormat: (usbFormat as UsbFormat | null) ?? 'AUTO',
    screensaverUrl: screensaverUrl || null,
  }
  return current
}

export async function saveConfig(next: KioskConfig) {
  current = next
  await Promise.all([
    writeStored(SERVER_KEY, next.server),
    writeStored(READER_KEY, next.readerKey),
    writeStored(USB_FORMAT_KEY, next.usbFormat),
    writeStored(SCREENSAVER_KEY, next.screensaverUrl),
  ])
}

export function normalizeServer(url: string) {
  let value = url.trim().replace(/\/+$/, '')
  if (value && !/^https?:\/\//i.test(value)) {
    // Adres w sieci lokalnej to zwykle backend bez HTTPS.
    const local = /^(localhost|127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/i.test(value)
    value = `${local ? 'http' : 'https'}://${value}`
  }
  return value
}

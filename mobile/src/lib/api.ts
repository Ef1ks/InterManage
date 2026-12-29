import Constants from 'expo-constants'
import { File, Paths } from 'expo-file-system'
import * as SecureStore from 'expo-secure-store'

const TOKEN_KEY = 'intermanage.token'
const SERVER_KEY = 'intermanage.server'

/** `EXPO_PUBLIC_API_URL=http://192.168.1.10:8080 npx expo start` podmienia domyślny serwer bez zmiany app.json. */
export const DEFAULT_SERVER: string =
  process.env.EXPO_PUBLIC_API_URL ||
  ((Constants.expoConfig?.extra as { apiUrl?: string } | undefined)?.apiUrl ?? 'https://retilo.app')

const DEFAULT_PRODUCTION = 'https://retilo.app'
const OLD_PRODUCTION = 'https://intermanage.pl'

export type ServerPreset = { label: string; url: string }

/**
 * Szybki wybór serwera na ekranie logowania. Przy `expo start` aplikacja zna adres komputera z Metro (`hostUri`),
 * więc podpowiada backend na tym samym komputerze; emulator Androida widzi komputer pod 10.0.2.2.
 */
export function serverPresets(): ServerPreset[] {
  const presets: ServerPreset[] = [
    { label: 'Produkcja', url: DEFAULT_PRODUCTION },
    { label: 'Beta', url: 'https://beta.intermanage.pl' },
  ]
  if (__DEV__) {
    const host = Constants.expoConfig?.hostUri?.split(':')[0]
    if (host && host !== 'localhost' && host !== '127.0.0.1') {
      presets.push({ label: 'Ten komputer', url: `http://${host}:8080` })
    }
    presets.push({ label: 'Emulator', url: 'http://10.0.2.2:8080' })
  }
  return presets
}

/** Błąd z API: komunikat z ProblemDetail (detail) i kod HTTP. */
export class ApiError extends Error {
  constructor(
    message: string,
    readonly status: number,
    /** Cała odpowiedź błędu, np. `existing` przy MM, która jest już w Mercalys. */
    readonly problem: Record<string, unknown> = {},
  ) {
    super(message)
  }
}

// Raporty roku potrafią liczyć się kilka sekund, ale dłużej niż 30 s to już brak połączenia.
const REQUEST_TIMEOUT_MS = 30_000

let token: string | null = null
let server = DEFAULT_SERVER
let onUnauthorized: (() => void) | null = null

/**
 * SecureStore (Keystore Androida) potrafi na emulatorze nie odpowiadać, więc nigdy na nim nie czekamy dłużej niż
 * kilka sekund: wartości działają z pamięci, a zapis na telefonie to tylko zapamiętanie na kolejne uruchomienie.
 */
const STORAGE_TIMEOUT_MS = 3_000

function withTimeout<T>(promise: Promise<T>, fallback: T): Promise<T> {
  return new Promise((resolve) => {
    const timer = setTimeout(() => resolve(fallback), STORAGE_TIMEOUT_MS)
    promise.then(
      (value) => {
        clearTimeout(timer)
        resolve(value)
      },
      () => {
        clearTimeout(timer)
        resolve(fallback)
      },
    )
  })
}

export const readStored = (key: string) => withTimeout(SecureStore.getItemAsync(key), null)

/** Zapis w tle: błąd albo brak odpowiedzi schowka nie blokuje aplikacji. */
export function writeStored(key: string, value: string | null) {
  const write = value != null ? SecureStore.setItemAsync(key, value) : SecureStore.deleteItemAsync(key)
  void withTimeout(write, undefined)
}

/** Wczytuje zapamiętany token i adres serwera; zwraca token (pusty = trzeba się zalogować). */
export async function restoreSession() {
  const [savedToken, savedServer] = await Promise.all([readStored(TOKEN_KEY), readStored(SERVER_KEY)])
  token = savedToken
  server = savedServer || DEFAULT_SERVER
  // Produkcja przeszła z intermanage.pl na retilo.app; token zostaje ważny, bo to ten sam backend.
  if (server === OLD_PRODUCTION) setServer(DEFAULT_PRODUCTION)
  return token
}

export const currentServer = () => server

/** Token do strumienia na żywo (`lib/live.ts`), który nie idzie przez `api`. */
export const currentToken = () => token

/**
 * Źródło obrazka z API: adres z CDN (R2) jest publiczny, a względny (zdjęcie zapisane w bazie) idzie na serwer
 * z tokenem, bo bez niego backend go nie odda.
 */
export function imageSource(url: string) {
  if (/^https?:\/\//i.test(url)) return { uri: url }
  return { uri: server + url, headers: token ? { Authorization: `Bearer ${token}` } : undefined }
}

/**
 * Plik z telefonu jako część formularza (multipart). Expo SDK 58 podmienia globalny `fetch` na `expo/fetch`, a ten
 * nie zna starej części `{uri, name, type}` z React Native: rzucał błąd, który wyglądał jak brak sieci, więc żadne
 * zdjęcie z telefonu nie doszło do serwera. `expo/fetch` bierze treść z `bytes()`, a nazwę i typ z pól obok.
 */
export function filePart(uri: string, name: string, type: string): Blob {
  const part = {
    name,
    type,
    bytes: async () => new Uint8Array(await new File(uri).arrayBuffer()),
  }
  return part as unknown as Blob
}

export function setServer(url: string) {
  server = normalizeServer(url) || DEFAULT_SERVER
  writeStored(SERVER_KEY, server)
}

export function normalizeServer(url: string) {
  let value = url.trim().replace(/\/+$/, '')
  if (value && !/^https?:\/\//i.test(value)) {
    // Adres w sieci lokalnej (emulator 10.0.2.2, 192.168…, localhost) to zwykle backend bez HTTPS.
    const local = /^(localhost|127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/i.test(value)
    value = `${local ? 'http' : 'https'}://${value}`
  }
  return value
}

export function setToken(value: string | null) {
  token = value
  writeStored(TOKEN_KEY, value)
}

/** Wołane po 401 (token wygasł, zmiana hasła, blokada konta): wraca do logowania. */
export function setUnauthorizedHandler(handler: (() => void) | null) {
  onUnauthorized = handler
}

/**
 * Żądanie do API z tokenem w `Authorization: Bearer`. Backend odnawia starszy token i oddaje go w `X-Auth-Token`,
 * więc aplikacja wylogowuje dopiero po 30 dniach bez korzystania.
 */
export async function api<T>(
  path: string,
  init: { method?: string; json?: unknown; form?: FormData; timeoutMs?: number } = {},
): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' }
  if (token) headers.Authorization = `Bearer ${token}`
  if (init.json !== undefined) headers['Content-Type'] = 'application/json'

  let response: Response
  const controller = new AbortController()
  const timeout = setTimeout(() => controller.abort(), init.timeoutMs ?? REQUEST_TIMEOUT_MS)
  try {
    response = await fetch(`${server}/api${path}`, {
      method: init.method ?? 'GET',
      headers,
      // FormData ustawia sam Content-Type z granicą części.
      body: init.form ?? (init.json !== undefined ? JSON.stringify(init.json) : undefined),
      credentials: 'omit',
      signal: controller.signal,
    })
  } catch (cause) {
    // Przy wysyłce pliku dopisujemy błąd z telefonu (np. nieczytelny plik), bo brak sieci to wtedy nie jedyna możliwość.
    const detail = init.form && cause instanceof Error && cause.message ? ` [${cause.message}]` : ''
    throw new ApiError(
      (controller.signal.aborted
        ? `Serwer ${server} nie odpowiada. Sprawdź adres serwera i internet.`
        : `Brak połączenia z serwerem ${server}. Sprawdź adres i internet.`) + detail,
      0,
    )
  } finally {
    clearTimeout(timeout)
  }

  // Przekierowanie (np. http → https w Cloudflare) zamienia POST na GET, a backend odpowiada wtedy 405.
  if (response.redirected && (init.method ?? 'GET') !== 'GET') {
    const target = redirectOrigin(response.url)
    throw new ApiError(
      target
        ? `Serwer przekierowuje na ${target}. Wpisz ten adres serwera.`
        : `Serwer ${server} przekierowuje na inny adres. Sprawdź adres serwera.`,
      response.status,
    )
  }

  const refreshed = response.headers.get('X-Auth-Token')
  if (refreshed) setToken(refreshed)

  if (!response.ok) {
    const hadToken = token != null
    if (response.status === 401 && hadToken) {
      setToken(null)
      onUnauthorized?.()
    }
    const problem = (await response
      .clone()
      .json()
      .catch(() => ({}))) as Record<string, unknown> | null
    throw new ApiError(await problemMessage(response, hadToken), response.status, problem ?? {})
  }
  if (response.status === 204) return undefined as T
  return (await response.json()) as T
}

/**
 * Plik z API zapisany w pamięci podręcznej telefonu, gotowy do udostępnienia. Nazwę daje serwer (`filename*`), bo
 * zwykłe `filename` ma ją zakodowaną; bez niej zostaje `fallbackName`.
 */
export async function downloadToCache(path: string, fallbackName: string) {
  const controller = new AbortController()
  const timeout = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS)
  try {
    const response = await fetch(`${server}/api${path}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
      credentials: 'omit',
      signal: controller.signal,
    })
    if (!response.ok) throw new ApiError(await problemMessage(response, token != null), response.status)
    const encoded = /filename\*=UTF-8''([^;]+)/i.exec(response.headers.get('Content-Disposition') ?? '')?.[1]
    const name = (encoded ? decodeURIComponent(encoded) : fallbackName).replace(/[\\/:*?"<>|]/g, '-')
    const bytes = new Uint8Array(await response.arrayBuffer())
    const file = new File(Paths.cache, name)
    file.create({ overwrite: true })
    file.write(bytes)
    return { uri: file.uri, type: response.headers.get('Content-Type') ?? 'application/octet-stream' }
  } catch (cause) {
    if (cause instanceof ApiError) throw cause
    throw new ApiError('Nie udało się pobrać pliku. Sprawdź internet i spróbuj ponownie.', 0)
  } finally {
    clearTimeout(timeout)
  }
}

function redirectOrigin(url: string) {
  const match = /^(https?:\/\/[^/]+)/i.exec(url)
  return match && match[1] !== server ? match[1] : null
}

async function problemMessage(response: Response, hadToken: boolean) {
  try {
    const body = (await response.json()) as { detail?: string; title?: string }
    if (body.detail) return body.detail
  } catch {
    // treść bez JSON-a
  }
  // 401 bez komunikatu przy logowaniu: serwer nie ma jeszcze POST /api/auth/mobile/login.
  if (response.status === 401 && !hadToken) {
    return 'Serwer nie obsługuje jeszcze logowania z aplikacji mobilnej (wdróż nowszy backend).'
  }
  if (response.status === 401) return 'Sesja wygasła. Zaloguj się ponownie.'
  if (response.status === 403) return 'Brak uprawnień.'
  if (response.status === 404) return 'Nie znaleziono.'
  return `Błąd serwera (${response.status}).`
}

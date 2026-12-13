import { REQUEST_ORIGIN_HEADER, requestOrigin } from '@/lib/request-origin'

/**
 * Klient API. JWT siedzi w ciasteczku AUTH_TOKEN (HttpOnly), więc JS go nie widzi, a przeglądarka dołącza je sama.
 * Ochrona CSRF: backend ustawia ciasteczko XSRF-TOKEN, a my odsyłamy je w nagłówku X-XSRF-TOKEN
 * przy żądaniach modyfikujących.
 */

export class ApiError extends Error {
  readonly status: number
  readonly fieldErrors: Record<string, string>
  /** Cała odpowiedź ProblemDetail, np. `rowErrors` przy imporcie pliku. */
  readonly problem: Record<string, unknown>

  constructor(
    status: number,
    message: string,
    fieldErrors: Record<string, string> = {},
    problem: Record<string, unknown> = {},
  ) {
    super(message)
    this.status = status
    this.fieldErrors = fieldErrors
    this.problem = problem
  }
}

const SAFE_METHODS = new Set(['GET', 'HEAD', 'OPTIONS'])

function readCookie(name: string): string | undefined {
  return document.cookie
    .split('; ')
    .find((part) => part.startsWith(`${name}=`))
    ?.slice(name.length + 1)
}

/** Jedno pobranie tokenu naraz w karcie: równoległe żądania czekają na to samo. */
let fetchingToken: Promise<unknown> | null = null

function fetchNewToken(): Promise<unknown> {
  fetchingToken ??= fetch('/api/auth/csrf', {
    credentials: 'same-origin',
    headers: { [REQUEST_ORIGIN_HEADER]: requestOrigin() },
  }).finally(() => {
    fetchingToken = null
  })
  return fetchingToken
}

/**
 * Token CSRF z ciasteczka; backend czyści je przy logowaniu i wylogowaniu, więc bez niego pobieramy nowy.
 * `sent` = token odrzucony przez serwer. Gdy ciasteczko ma już inny (zmieniła go inna karta albo równoległe żądanie),
 * wystarczy wysłać ten. Ciasteczka nie kasujemy z góry: skasowane w jednej karcie sprawiało, że inne karty pobierały
 * każda swój nowy token i nawzajem unieważniały sobie żądania.
 */
async function csrfToken(sent?: string): Promise<string | undefined> {
  const current = readCookie('XSRF-TOKEN')
  const decoded = current && decodeURIComponent(current)
  if (decoded && decoded !== sent) return decoded
  if (decoded && sent) {
    // Ten sam token odrzucony: zostaje tylko wymiana, także zabłąkanego ciasteczka z innej ścieżki.
    document.cookie = 'XSRF-TOKEN=; Max-Age=0; path=/'
    document.cookie = 'XSRF-TOKEN=; Max-Age=0; path=/api'
  }
  await fetchNewToken()
  const token = readCookie('XSRF-TOKEN')
  return token && decodeURIComponent(token)
}

type RequestOptions = {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE'
  /** Wysyłane jako JSON. */
  json?: unknown
  /** Wysyłane jako multipart/form-data (pliki). Nagłówek z granicą części ustawia przeglądarka. */
  formData?: FormData
  /** Wysyłane jako surowe bajty (`application/octet-stream`), np. kawałek dużego pliku. */
  blob?: Blob
  /** Postęp wysyłania treści żądania w procentach (duże pliki); fetch go nie daje, więc żądanie idzie przez XHR. */
  onUploadProgress?: (percent: number) => void
  /** Dodatkowe nagłówki żądania. */
  headers?: Record<string, string>
}

export async function api<T = void>(
  path: string,
  { method = 'GET', json, formData, blob, onUploadProgress, headers: extraHeaders }: RequestOptions = {},
): Promise<T> {
  const headers: Record<string, string> = {
    Accept: 'application/json',
    [REQUEST_ORIGIN_HEADER]: requestOrigin(),
    ...extraHeaders,
  }
  let body: BodyInit | undefined

  if (json !== undefined) {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(json)
  } else if (formData) {
    body = formData
  } else if (blob) {
    headers['Content-Type'] = 'application/octet-stream'
    body = blob
  }

  const send = async (renewToken: boolean) => {
    if (!SAFE_METHODS.has(method)) {
      const token = await csrfToken(renewToken ? (headers['X-XSRF-TOKEN'] ?? '') : undefined)
      if (token) headers['X-XSRF-TOKEN'] = token
    }
    return onUploadProgress
      ? await sendWithProgress(`/api${path}`, method, headers, body, onUploadProgress)
      : await fetch(`/api${path}`, { method, headers, body, credentials: 'same-origin' })
  }

  let response = await send(false)
  let error = response.ok ? undefined : await toApiError(response)
  // Odrzucony token CSRF (serwer niczego nie zrobił): nowy token i jeszcze raz, zamiast „Brak uprawnień”.
  if (error?.status === 403 && error.problem.csrf === true && !SAFE_METHODS.has(method)) {
    response = await send(true)
    error = response.ok ? undefined : await toApiError(response)
  }
  if (error) {
    throw error
  }
  if (response.status === 204 || response.headers.get('Content-Length') === '0') {
    return undefined as T
  }
  return (await response.json()) as T
}

/** Żądanie przez XHR z postępem wysyłania; odpowiedź wraca jako `Response`, żeby dalej szła jak z fetch. */
function sendWithProgress(
  url: string,
  method: string,
  headers: Record<string, string>,
  body: BodyInit | undefined,
  onProgress: (percent: number) => void,
): Promise<Response> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest()
    xhr.open(method, url)
    xhr.withCredentials = true
    for (const [name, value] of Object.entries(headers)) xhr.setRequestHeader(name, value)
    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable) onProgress(Math.min(100, Math.round((event.loaded / event.total) * 100)))
    }
    xhr.upload.onload = () => onProgress(100)
    xhr.onload = () => {
      const responseHeaders = new Headers()
      for (const line of xhr
        .getAllResponseHeaders()
        .trim()
        .split(/[\r\n]+/)) {
        const index = line.indexOf(':')
        if (index > 0) responseHeaders.append(line.slice(0, index).trim(), line.slice(index + 1).trim())
      }
      // Response nie przyjmuje treści przy 204 i podobnych.
      const empty = xhr.status === 204 || xhr.status === 205 || xhr.status === 304
      resolve(new Response(empty ? null : xhr.responseText, { status: xhr.status, headers: responseHeaders }))
    }
    xhr.onerror = () => reject(new ApiError(0, 'Nie udało się wysłać pliku. Sprawdź połączenie i spróbuj ponownie.'))
    xhr.onabort = () => reject(new ApiError(0, 'Wysyłanie pliku przerwane.'))
    xhr.send(body as XMLHttpRequestBodyInit | null)
  })
}

async function toApiError(response: Response): Promise<ApiError> {
  // Strona HTML z 403 zamiast ProblemDetail to zapora Cloudflare (API zawsze odpowiada JSON-em), nie brak uprawnień.
  if (response.status === 403 && /html/i.test(response.headers.get('Content-Type') ?? '')) {
    return new ApiError(
      403,
      'Połączenie zablokowała zapora sieci (Cloudflare). Spróbuj ponownie za chwilę.',
      {},
      { blocked: true },
    )
  }
  const fallback: Record<number, string> = {
    401: 'Sesja wygasła. Zaloguj się ponownie.',
    403: 'Brak uprawnień do tej operacji.',
    404: 'Nie znaleziono zasobu.',
  }
  try {
    const problem = (await response.json()) as { detail?: string; errors?: Record<string, string> }
    return new ApiError(
      response.status,
      problem.detail ?? fallback[response.status] ?? 'Wystąpił błąd serwera.',
      problem.errors ?? {},
      problem,
    )
  } catch {
    return new ApiError(response.status, fallback[response.status] ?? 'Wystąpił błąd serwera.')
  }
}

/**
 * Pobiera plik z API (np. PDF zamówienia) i zapisuje go w przeglądarce pod nazwą z nagłówka Content-Disposition.
 * Idzie przez fetch, a nie zwykły link, żeby błędy (np. wygasła sesja) wracały jako ApiError.
 */
export async function downloadFile(path: string, fallbackName = 'plik'): Promise<void> {
  const { fileName, blob } = await fetchNamedFile(path, fallbackName)
  saveBlob(blob, fileName)
}

/** Zapisuje plik w przeglądarce (pobieranie) pod podaną nazwą. */
export function saveBlob(blob: Blob, fileName: string) {
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  document.body.append(link)
  link.click()
  link.remove()
  // Przeglądarka zaczyna pobieranie asynchronicznie - zwalniamy adres chwilę później.
  setTimeout(() => URL.revokeObjectURL(url), 10_000)
}

/**
 * Pobiera plik, który serwer robi z danych wysłanych w żądaniu (POST z JSON-em, np. tabela do Excela), i zapisuje go
 * jak {@link downloadFile}.
 */
export async function downloadPostedFile(path: string, json: unknown, fallbackName = 'plik'): Promise<void> {
  const { fileName, blob } = await fetchPostedFile(path, json, fallbackName)
  saveBlob(blob, fileName)
}

/** Plik z odpowiedzi na POST z JSON-em, bez zapisu (np. do zapisania w wybranym folderze). */
export async function fetchPostedFile(path: string, json: unknown, fallbackName = 'plik'): Promise<NamedFile> {
  const headers: Record<string, string> = { 'Content-Type': 'application/json' }
  const token = await csrfToken()
  if (token) headers['X-XSRF-TOKEN'] = token
  return namedFile(await fetchFile(path, { method: 'POST', headers, body: JSON.stringify(json) }), fallbackName)
}

/** Plik z API z nazwą z nagłówka Content-Disposition (np. do zapisu w wybranym folderze). */
export async function fetchNamedFile(path: string, fallbackName = 'plik'): Promise<{ fileName: string; blob: Blob }> {
  return namedFile(await fetchFile(path), fallbackName)
}

/** Plik z odpowiedzi API; `headers` to nagłówki odpowiedzi (np. id wpisu, który powstał przy generowaniu). */
export type NamedFile = { fileName: string; blob: Blob; headers: Headers }

async function namedFile(response: Response, fallbackName: string): Promise<NamedFile> {
  const disposition = response.headers.get('Content-Disposition') ?? ''
  const match = /filename\*=UTF-8''([^;]+)|filename="?([^";]+)"?/i.exec(disposition)
  const fileName = match ? decodeURIComponent(match[1] ?? match[2]) : fallbackName
  return { fileName, blob: await response.blob(), headers: response.headers }
}

/**
 * Otwiera okno drukowania pliku PDF z API bez zapisywania go na dysku: plik ładuje się w ukrytej ramce,
 * a przeglądarka drukuje go swoją przeglądarką PDF. Kończy się, gdy okno drukowania jest już otwarte.
 */
export async function printFile(path: string): Promise<void> {
  return printResponse(await fetchFile(path))
}

/** Jak `printFile`, ale PDF z odpowiedzi na POST z JSON-em (parametry, które nie mieszczą się w adresie). */
export async function printPostedFile(path: string, json: unknown): Promise<void> {
  const headers: Record<string, string> = { 'Content-Type': 'application/json' }
  const token = await csrfToken()
  if (token) headers['X-XSRF-TOKEN'] = token
  return printResponse(await fetchFile(path, { method: 'POST', headers, body: JSON.stringify(json) }))
}

async function printResponse(response: Response): Promise<void> {
  const blob = new Blob([await response.blob()], { type: 'application/pdf' })
  const url = URL.createObjectURL(blob)
  const frame = document.createElement('iframe')
  frame.style.cssText = 'position:fixed;right:0;bottom:0;width:0;height:0;border:0;visibility:hidden'
  frame.src = url
  await new Promise<void>((resolve, reject) => {
    frame.onload = () => {
      try {
        frame.contentWindow?.focus()
        frame.contentWindow?.print()
        resolve()
      } catch {
        reject(new ApiError(0, 'Przeglądarka nie pozwoliła wydrukować pliku. Pobierz go i wydrukuj z dysku.'))
      }
    }
    document.body.append(frame)
  })
  // Okno drukowania korzysta z ramki do końca wydruku - sprzątamy dopiero po dłuższej chwili.
  setTimeout(() => {
    frame.remove()
    URL.revokeObjectURL(url)
  }, 60_000)
}

async function fetchFile(path: string, init: RequestInit = {}): Promise<Response> {
  const headers = new Headers(init.headers)
  headers.set(REQUEST_ORIGIN_HEADER, requestOrigin())
  const response = await fetch(`/api${path}`, { ...init, headers, credentials: 'same-origin' })
  if (!response.ok) {
    throw await toApiError(response)
  }
  return response
}

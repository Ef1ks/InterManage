import { useQuery, type QueryClient } from '@tanstack/react-query'

import { api, ApiError } from '@/lib/api'
import type { ImportReportKind, ProductImportJob } from '@/lib/types'

/**
 * Etap wgrania raportu: `UPLOADING` (wysyłanie pliku, procent liczy przeglądarka), `PROCESSING` (plik dotarł, serwer
 * go czyta i zapisuje; czas nieznany) albo etap zadania w tle z serwera (baza danych: odczyt, zapis, kończenie).
 */
export type ImportProgress = Pick<ProductImportJob, 'percent' | 'processedRows' | 'totalRows'> & {
  phase: ProductImportJob['phase'] | 'UPLOADING' | 'PROCESSING'
  /** Kiedy zaczął się bieżący etap (do licznika czasu przy etapie bez procentów). */
  since: number
}

const importProgressKey = (storeId: string, kind: ImportReportKind) =>
  ['stores', storeId, 'imports', 'progress', kind] as const

/** Postęp trwającego wgrania raportu; wpisuje go mutacja wgrania, więc działa też przy „Odśwież dane”. */
export function useImportProgress(storeId: string, kind: ImportReportKind) {
  return useQuery<ImportProgress | null>({
    queryKey: importProgressKey(storeId, kind),
    queryFn: () => null,
    enabled: false,
    staleTime: Infinity,
  }).data
}

/** Zapis postępu wgrania raportu w pamięci zapytań (`null` = koniec). */
export function importProgress(queryClient: QueryClient, storeId: string, kind: ImportReportKind) {
  const key = importProgressKey(storeId, kind)
  const set = (progress: Omit<ImportProgress, 'since'> | null) => {
    if (progress === null) {
      queryClient.setQueryData(key, null)
      return
    }
    const previous = queryClient.getQueryData<ImportProgress | null>(key)
    const since = previous && previous.phase === progress.phase ? previous.since : Date.now()
    queryClient.setQueryData<ImportProgress>(key, { ...progress, since })
  }
  return {
    set,
    /** Wysyła plik kawałkami z paskiem postępu; po wysłaniu całego pliku etap przechodzi na przetwarzanie. */
    post: <T>(path: string, file: File) =>
      sendInChunks<T>(storeId, path, file, (percent) =>
        set(
          percent < 100
            ? { phase: 'UPLOADING', percent, processedRows: 0, totalRows: 0 }
            : { phase: 'PROCESSING', percent: 100, processedRows: 0, totalRows: 0 },
        ),
      ),
  }
}

/**
 * Wysyła raport kawałkami i uruchamia jego import (`POST <path>/uploads/<id>`). Przy wolnym łączu sklepu jedno
 * żądanie z całym plikiem trwa minuty i Cloudflare je zrywa; kawałek po 2 MB idzie najwyżej kilkadziesiąt sekund.
 * `onProgress` dostaje procent wysłanego pliku, a 100 dopiero, gdy cały plik jest na serwerze.
 */
export async function sendInChunks<T>(
  storeId: string,
  path: string,
  file: File,
  onProgress?: (percent: number) => void,
): Promise<T> {
  const uploadId = await sendFile(storeId, file, onProgress)
  return api<T>(`${path}/uploads/${uploadId}`, { method: 'POST' })
}

/** Wysyła sam plik kawałkami, bez uruchamiania importu; zwraca id wysyłki. */
export async function sendFile(storeId: string, file: File, onProgress?: (percent: number) => void): Promise<string> {
  onProgress?.(0)
  const uploadsPath = `/stores/${storeId}/imports/uploads`
  const upload = await api<{ id: string; chunkSize: number }>(uploadsPath, {
    method: 'POST',
    json: { fileName: file.name, size: file.size },
  })
  let sent = 0
  for (let index = 0; sent < file.size; index++) {
    const chunk = file.slice(sent, sent + upload.chunkSize)
    const bytes = new Uint8Array(await chunk.arrayBuffer())
    await withRetry(() => {
      const { masked, key } = mask(bytes)
      return api(`${uploadsPath}/${upload.id}/chunks/${index}`, {
        method: 'PUT',
        blob: new Blob([masked]),
        headers: { 'X-Chunk-Mask': key },
        onUploadProgress: (percent) =>
          onProgress?.(Math.min(99, Math.floor(((sent + (chunk.size * percent) / 100) / file.size) * 100))),
      })
    })
    sent += chunk.size
  }
  onProgress?.(100)
  return upload.id
}

/**
 * Maskuje kawałek losowym kluczem (XOR, serwer zdejmuje go po nagłówku `X-Chunk-Mask`). Zapora Cloudflare przegląda
 * treść żądań i potrafi odrzucić kawałek pliku, którego bajty przypadkiem przypominają atak (403 „Brak uprawnień”
 * w trakcie odświeżania danych); przy każdej próbie kawałek wygląda inaczej, więc ponowienie przechodzi.
 */
function mask(bytes: Uint8Array): { masked: Uint8Array<ArrayBuffer>; key: string } {
  const key = crypto.getRandomValues(new Uint8Array(32))
  const masked = new Uint8Array(bytes.length)
  for (let i = 0; i < bytes.length; i++) masked[i] = bytes[i] ^ key[i % key.length]
  return { masked, key: btoa(String.fromCharCode(...key)) }
}

const CHUNK_RETRIES = 3

/**
 * Ponawia kawałek po zerwanym połączeniu, błędzie bramy albo blokadzie zapory Cloudflare (serwer pomija kawałek,
 * który już ma).
 */
async function withRetry(send: () => Promise<unknown>) {
  for (let attempt = 1; ; attempt++) {
    try {
      return await send()
    } catch (error) {
      const temporary =
        error instanceof ApiError && (error.status === 0 || error.status >= 500 || error.problem.blocked === true)
      if (!temporary || attempt > CHUNK_RETRIES) throw error
      await new Promise((resolve) => setTimeout(resolve, 2000 * attempt))
    }
  }
}

/** Wgranie raportu w kawałkach z paskiem postępu (wszystkie raporty poza bazą danych, która idzie w tle). */
export async function uploadReport<T>(
  queryClient: QueryClient,
  storeId: string,
  kind: ImportReportKind,
  path: string,
  file: File,
): Promise<T> {
  const progress = importProgress(queryClient, storeId, kind)
  try {
    return await progress.post<T>(path, file)
  } finally {
    progress.set(null)
  }
}

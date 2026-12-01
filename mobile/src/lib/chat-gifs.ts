import { Directory, File, Paths } from 'expo-file-system'
import { useInfiniteQuery } from '@tanstack/react-query'

import { api, currentServer, currentToken } from './api'
import type { PickedImage } from './chat-images'

/*
 * GIF-y z GIPHY przez nasz serwer (klucz zostaje na serwerze), jak w przeglądarce. Wybrany GIF serwer pobiera z GIPHY
 * i oddaje jako plik; telefon zapisuje go w pamięci podręcznej i dołącza do wiadomości jak zdjęcie (kolejka wysyłki
 * kopiuje go do swojego folderu, a serwer rozpoznaje GIF po bajtach i go nie zmniejsza).
 */

export type ChatGif = {
  id: string
  title: string
  previewUrl: string
  /** Podgląd w GIF-ie (zapas; siatka w telefonie bierze WEBP przez expo-image). */
  previewGifUrl: string
  width: number
  height: number
}

export type ChatGifPage = { configured: boolean; items: ChatGif[]; nextOffset: number | null }

const GIFS = new Directory(Paths.cache, 'gifs')

export function useChatGifs(query: string, enabled: boolean) {
  return useInfiniteQuery({
    queryKey: ['chat', 'gifs', query],
    enabled,
    initialPageParam: 0,
    queryFn: ({ pageParam }) =>
      api<ChatGifPage>(`/chat/gifs?offset=${pageParam}${query ? `&query=${encodeURIComponent(query)}` : ''}`),
    getNextPageParam: (last) => last.nextOffset ?? undefined,
    staleTime: 10 * 60_000,
  })
}

/** Nazwa pliku z tytułu („Happy Dance GIF by …” → happy-dance.gif), jak na serwerze. */
function gifName(gif: ChatGif): string {
  const base = gif.title
    .replace(/\s+GIF(\s+by\s+.*)?$/i, '')
    .normalize('NFD')
    .replace(/\p{M}/gu, '')
    .replace(/ł/g, 'l')
    .replace(/Ł/g, 'L')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/(^-+|-+$)/g, '')
    .slice(0, 40)
    .replace(/-+$/, '')
  return `${base || `gif-${gif.id}`}.gif`
}

/** Pobiera wybrany GIF przez nasz serwer do pliku w pamięci podręcznej. */
export async function downloadGif(gif: ChatGif): Promise<PickedImage> {
  GIFS.create({ intermediates: true, idempotent: true })
  const target = new File(GIFS, `${gif.id}-${Date.now()}.gif`)
  const token = currentToken()
  const file = await File.downloadFileAsync(`${currentServer()}/api/chat/gifs/${gif.id}/file`, target, {
    headers: token ? { Authorization: `Bearer ${token}` } : undefined,
  })
  // Błąd serwera (brak klucza, limit GIPHY) potrafi zapisać się jako plik: liczy się tylko prawdziwy GIF.
  const head = new Uint8Array(await file.arrayBuffer(), 0, 3)
  if (head[0] !== 0x47 || head[1] !== 0x49 || head[2] !== 0x46) {
    file.delete()
    throw new Error('Nie udało się pobrać GIF-a')
  }
  // Wymiary z podglądu w skali 200 px wysokości (tyle ma wysyłana wersja); służą tylko do miejsca w dymku.
  const height = 200
  const width = gif.width && gif.height ? Math.round((gif.width / gif.height) * height) : height
  return { uri: file.uri, name: gifName(gif), type: 'image/gif', width, height }
}

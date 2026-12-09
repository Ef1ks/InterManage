import { isLiveConnected } from '@/lib/live-events'

/*
 * Odświeżanie w tle (liczniki w menu, stan agenta, baner nowej wersji). Każde żądanie to wpis w logach sieci sklepu,
 * a takich zapytań jest kilkanaście na każdej karcie, więc:
 * - dane ze strumieniem na żywo (use-live-events odświeża je wiadomością) przy działającym strumieniu pytają tylko
 *   rzadko, na wypadek zgubionej wiadomości (`livePoll`), a bez strumienia jak dawniej,
 * - `BACKGROUND` (meta zapytania) wyłącza je z odświeżania wszystkiego po każdej zmianie: lib/query-client odświeża je
 *   raz, chwilę po ostatniej zmianie z serii, a nie kilkanaście razy przy każdym zapisie,
 * - `BACKGROUND_STALE`: powrót do karty i nowy widok nie pobierają ich od nowa.
 */

const MINUTE = 60_000

export const BACKGROUND = { background: true } as const

export const BACKGROUND_STALE = 5 * MINUTE

/** Zapas przy działającym strumieniu: zmiany przychodzą wiadomością. */
const WITH_LIVE_MS = 15 * MINUTE

/** Odświeżanie danych, które odświeża też wiadomość na żywo: `withoutLiveMs` tylko bez strumienia. */
export const livePoll =
  (withoutLiveMs: number, withLiveMs = WITH_LIVE_MS) =>
  () =>
    isLiveConnected() ? withLiveMs : withoutLiveMs

export const minutes = (count: number) => count * MINUTE

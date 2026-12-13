/*
 * Kto wywołał żądanie do API: osoba czy automat. Idzie w nagłówku X-Request-Origin do logów panelu administratora
 * (strona Żądania), żeby dało się oddzielić to, co ktoś przeglądał, od odświeżania w tle (liczniki w menu, zadania,
 * obecność). To tylko opis w logach, nie zabezpieczenie.
 *
 * Żądanie jest „użytkownika”, gdy zaczęło się chwilę po działaniu osoby w tej karcie: kliknięciu, klawiszu, kółku
 * myszy, dotknięciu, otwarciu strony albo powrocie do karty (wtedy aplikacja pobiera nieaktualne dane od nowa).
 * Odświeżanie co minutę, wiadomości na żywo i karta w tle to automat. Endpointy z natury automatyczne (liczniki,
 * obecność) backend oznacza sam, bez względu na nagłówek.
 */

export const REQUEST_ORIGIN_HEADER = 'X-Request-Origin'

/** Ile po działaniu osoby żądanie liczy się jako jej (doczytanie strony, dane zależne od pierwszej odpowiedzi). */
const USER_WINDOW_MS = 5_000

/** Otwarcie albo odświeżenie strony to działanie osoby. */
let lastInput = performance.now()

function markInput() {
  lastInput = performance.now()
}

if (typeof window !== 'undefined') {
  for (const type of ['pointerdown', 'keydown', 'wheel', 'touchstart'] as const) {
    window.addEventListener(type, markInput, { capture: true, passive: true })
  }
  window.addEventListener('popstate', markInput)
  window.addEventListener('focus', markInput)
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') markInput()
  })
}

export function requestOrigin(): 'user' | 'auto' {
  if (document.visibilityState === 'hidden') return 'auto'
  return performance.now() - lastInput <= USER_WINDOW_MS ? 'user' : 'auto'
}

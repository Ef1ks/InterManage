/** Znacznik w sessionStorage: ustawia go ekran logowania, zjada pierwszy widok aplikacji. */
const KEY = 'intermanage.loginIntro'
/** Klucz w sessionStorage: każda karta i okno ma własny, więc wejście liczy się raz na nowe okno, nie przy odświeżeniu. */
const ENTRY_KEY = 'intermanage.splashShown'

/** Pierwsze wejście w tej karcie, którego jeszcze nie zagrała żadna animacja (logo startowe albo po zalogowaniu). */
let entryPending: boolean | null = null

function reducedMotion() {
  return matchMedia('(prefers-reduced-motion: reduce)').matches
}

/**
 * Czy to pierwsze wejście w tej karcie (liczone raz, przy pierwszym wywołaniu). Zalogowany dostaje wtedy animację po
 * zalogowaniu (`takeLoginIntro`), niezalogowany animację startową (`SplashScreen`).
 */
export function isFirstEntry() {
  if (entryPending === null) {
    try {
      entryPending = !sessionStorage.getItem(ENTRY_KEY)
      sessionStorage.setItem(ENTRY_KEY, '1')
    } catch {
      entryPending = false
    }
  }
  return entryPending
}

/** Wejście zagrała animacja startowa (niezalogowany), więc po zalogowaniu gra tylko znacznik z ekranu logowania. */
export function consumeFirstEntry() {
  entryPending = false
}

/** Po udanym logowaniu: następne wejście do aplikacji zaczyna się animacją logo. */
export function playLoginIntro() {
  try {
    sessionStorage.setItem(KEY, '1')
  } catch {
    // Bez sessionStorage po prostu bez animacji.
  }
}

/**
 * Czy zagrać animację (raz, znaczniki znikają): po zalogowaniu albo przy pierwszym wejściu zalogowanego w nowej karcie.
 * Przy ograniczonym ruchu nie.
 */
export function takeLoginIntro() {
  const entry = isFirstEntry()
  entryPending = false
  try {
    const afterLogin = !!sessionStorage.getItem(KEY)
    sessionStorage.removeItem(KEY)
    return (afterLogin || entry) && !reducedMotion()
  } catch {
    return false
  }
}

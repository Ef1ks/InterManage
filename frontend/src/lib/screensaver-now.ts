/**
 * Wygaszacz włączony od razu (blokada ekranu), a nie po bezczynności. Stan poza Reactem, bo blokada przenosi
 * z aplikacji na logowanie, a tam działa inny komponent wygaszacza.
 */
let shownAt: number | null = null
const listeners = new Set<() => void>()

function set(value: number | null) {
  shownAt = value
  listeners.forEach((listener) => listener())
}

export function showScreensaver() {
  set(Date.now())
}

export function hideScreensaver() {
  if (shownAt !== null) set(null)
}

/** Chwila włączenia (ms) albo null, gdy nie jest włączony. */
export function screensaverShownAt() {
  return shownAt
}

export function subscribeScreensaver(listener: () => void) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

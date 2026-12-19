/*
 * Przełączenie karty aplikacji (klik w kartę w nagłówku) to przejście na inny adres, ale strona zostaje w pamięci
 * razem z wpisanymi danymi. Strony z niezapisanymi zmianami (`useBlocker`) nie pytają wtedy, czy wyjść.
 */
let switching = false

/** Router pyta `useBlocker` od razu w trakcie wywołania, więc znacznik obejmuje tylko to jedno przejście. */
export function switchingWindow(go: () => void) {
  switching = true
  try {
    go()
  } finally {
    switching = false
  }
}

export const isSwitchingWindow = () => switching

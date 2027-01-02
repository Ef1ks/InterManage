/** Zmiana wyglądu i nazw (tylko właściciel); `kategoria` otwiera od razu tę kategorię. */
export const pageLayoutPath = '/ustawienia/wyglad'
export const editGroupPath = (key: string) => `${pageLayoutPath}?kategoria=${encodeURIComponent(key)}`

/** Strona kategorii bez własnego adresu: dodana przez właściciela albo taka, w której stał dotąd jeden moduł. */
export const groupPagePath = (key: string) => `/menu/${key}`

import { createContext } from 'react'

/**
 * Sklep karty aplikacji, w której jest strona. Strony kilku kart są w pamięci naraz, każda w swoim sklepie, więc nie
 * mogą brać wspólnego sklepu z przełącznika. `null` poza kartami (nagłówek, menu): sklep z przełącznika.
 */
export const WindowStoreContext = createContext<string | null>(null)

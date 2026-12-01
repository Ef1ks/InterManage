import { useSyncExternalStore } from 'react'

/** Czy pasuje zapytanie CSS (np. szerokość ekranu); odświeża się przy zmianie okna. */
export function useMediaQuery(query: string): boolean {
  return useSyncExternalStore(
    (onChange) => {
      const list = window.matchMedia(query)
      list.addEventListener('change', onChange)
      return () => list.removeEventListener('change', onChange)
    },
    () => window.matchMedia(query).matches,
    () => false,
  )
}

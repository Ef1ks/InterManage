import { useEffect, useLayoutEffect, useRef } from 'react'

/**
 * Przewinięcie każdej karty osobno: powrót do karty trafia dokładnie tam, gdzie się ją zostawiło.
 * `ScrollRestoration` pamięta tylko ścieżkę, wspólną dla kart z tą samą stroną. Wołane w układzie aplikacji, czyli po
 * efektach stron i `ScrollRestoration`.
 */
export function useWindowScroll(activeId: string | null) {
  const positions = useRef(new Map<string, number>())
  const current = useRef(activeId)
  const restoring = useRef<number | null>(null)

  useEffect(() => {
    const onScroll = () => {
      if (current.current) positions.current.set(current.current, window.scrollY)
    }
    window.addEventListener('scroll', onScroll, { passive: true })
    return () => window.removeEventListener('scroll', onScroll)
  }, [])

  useLayoutEffect(() => {
    if (!activeId || current.current === activeId) return
    current.current = activeId
    const top = positions.current.get(activeId)
    if (top === undefined) positions.current.set(activeId, window.scrollY)
    else window.scrollTo({ top, behavior: 'instant' })
    restoring.current = top ?? null
  }, [activeId])

  // Jeszcze raz po efektach strony: część przewija do zaznaczonego wiersza albo na górę.
  useEffect(() => {
    if (restoring.current === null) return
    window.scrollTo({ top: restoring.current, behavior: 'instant' })
    restoring.current = null
  }, [activeId])
}

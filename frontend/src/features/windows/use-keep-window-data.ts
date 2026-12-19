import { useEffect, useLayoutEffect, useRef } from 'react'
import { type MutationObserver, QueryObserver, useQueryClient } from '@tanstack/react-query'

/**
 * Dane stron w kartach w tle. Ukryta strona przestaje obserwować swoje zapytania i zapisy, więc bez tego:
 * - jej dane wypadłyby z pamięci po kilku minutach, a formularz po powrocie zbudowałby się od nowa na pustych danych;
 * - zapis trwający przy wyjściu z karty skończyłby się bez komunikatu i bez wyczyszczenia formularza.
 * Przytrzymane zapytania niczego nie pobierają; nieaktualne odświeżą się po powrocie do karty.
 */
export function useKeepWindowData(activeId: string | null, windowIds: string[]) {
  const queryClient = useQueryClient()
  const previous = useRef(activeId)
  const held = useRef(new Map<string, (() => void)[]>())
  const stopCollecting = useRef<(() => void) | null>(null)

  // Efekt układu: ukrywana strona obserwuje jeszcze swoje zapytania (przestaje w zwykłych efektach).
  useLayoutEffect(() => {
    const left = previous.current
    previous.current = activeId
    if (!left || left === activeId || !windowIds.includes(left)) return
    const releases = held.current.get(left) ?? []
    held.current.set(left, releases)
    for (const query of queryClient.getQueryCache().findAll({ type: 'active' })) {
      const holder = new QueryObserver(queryClient, {
        ...query.options,
        queryKey: query.queryKey,
        enabled: false,
      } as ConstructorParameters<typeof QueryObserver>[1])
      releases.push(holder.subscribe(() => {}))
    }
    const observers: MutationObserver<unknown, Error, unknown, unknown>[] = []
    const unsubscribe = queryClient.getMutationCache().subscribe((event) => {
      if (event.type === 'observerRemoved' && event.mutation.state.status === 'pending') {
        observers.push(event.observer as (typeof observers)[number])
      }
    })
    stopCollecting.current = () => {
      unsubscribe()
      for (const observer of observers) releases.push(observer.subscribe(() => {}))
    }
  }, [activeId, windowIds, queryClient])

  // Zwykły efekt układu aplikacji: strona pokazanej karty już znowu obserwuje swoje dane.
  useEffect(() => {
    stopCollecting.current?.()
    stopCollecting.current = null
    for (const [id, releases] of held.current) {
      if (id !== activeId && windowIds.includes(id)) continue
      releases.forEach((release) => release())
      held.current.delete(id)
    }
  }, [activeId, windowIds])

  useEffect(() => {
    const all = held.current
    return () => {
      all.forEach((releases) => releases.forEach((release) => release()))
      all.clear()
    }
  }, [])
}

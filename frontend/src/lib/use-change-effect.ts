import { useEffect, useRef } from 'react'

/**
 * `useEffect` tylko na zmianę wartości. Powrót do karty aplikacji uruchamia zwykłe efekty strony od nowa (React
 * `<Activity>`), więc efekt, który przepisuje zapisaną wartość do pola, kasowałby to, co ktoś w nim wpisał.
 */
export function useChangeEffect(effect: () => void, deps: readonly unknown[]) {
  const last = useRef<readonly unknown[] | null>(null)
  useEffect(() => {
    const before = last.current
    if (before && before.length === deps.length && before.every((value, index) => Object.is(value, deps[index]))) return
    last.current = deps
    effect()
  })
}

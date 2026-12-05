import { useSearchParams } from 'react-router'

/** Filtry stron logów w adresie: odczyt i zmiana jednego parametru (pusty usuwa go z adresu). */
export function useUrlFilter() {
  const [params, setParams] = useSearchParams()
  const set = (key: string, value: string | null) =>
    setParams(
      (current) => {
        const next = new URLSearchParams(current)
        if (value) next.set(key, value)
        else next.delete(key)
        return next
      },
      { replace: true },
    )
  return { get: (key: string) => params.get(key), set }
}

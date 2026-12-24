import { useEffect, useState } from 'react'

/**
 * Pociągnięcie w dół, żeby odświeżyć. Kółko widać tylko po geście: `isRefetching` zapytania zapala je też przy
 * odświeżaniu w tle i przy zmianie okresu, przez co treść skakała.
 */
export function useRefresh(refetch: () => Promise<unknown>) {
  const [refreshing, setRefreshing] = useState(false)
  const onRefresh = () => {
    setRefreshing(true)
    void refetch()
      .catch(() => undefined)
      .finally(() => setRefreshing(false))
  }
  return { refreshing, onRefresh }
}

/** `true` dopiero, gdy stan trwa dłużej niż chwilę, żeby szybkie wczytanie nie mignęło przygaszeniem. */
export function useLasting(active: boolean, ms = 160) {
  const [lasting, setLasting] = useState(false)
  useEffect(() => {
    if (!active) return
    const timer = setTimeout(() => setLasting(true), ms)
    return () => {
      clearTimeout(timer)
      setLasting(false)
    }
  }, [active, ms])
  return lasting
}

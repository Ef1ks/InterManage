import { useCan } from '@/features/auth/api'
import { useCurrentStore } from '@/features/stores/current-store'

import { useFreshLeaflets } from './api'

/**
 * Licznik w menu przy Opracowaniu gazetki: gazetki „Utrzymywanie cen” pobrane z portalu, których nikt z edytujących
 * jeszcze nie otworzył. Widzą go osoby, które gazetkę opracowują (edycja wprowadzania danych).
 */
export function FreshLeafletsBadge() {
  const store = useCurrentStore()
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { data } = useFreshLeaflets(store?.id ?? '', store !== null && canEdit)
  const count = canEdit ? (data?.length ?? 0) : 0
  if (count === 0) return null
  const label = count === 1 ? 'Nowa gazetka z portalu' : `Nowe gazetki z portalu: ${count}`
  return (
    <span
      aria-label={label}
      title={label}
      className="rounded-full bg-amber-500 px-1.5 text-[0.7rem] leading-[1.125rem] font-semibold text-white tabular-nums animate-in zoom-in-50 fade-in-0 duration-200 motion-reduce:animate-none"
    >
      {count}
    </span>
  )
}

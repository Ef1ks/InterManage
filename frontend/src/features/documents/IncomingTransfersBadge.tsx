import { useIncomingNotesCount } from '@/features/documents/transfers-api'
import { useCurrentStore } from '@/features/stores/current-store'

/** Licznik w menu: MM innych sklepów, które czekają na przyjęcie w wybranym sklepie. */
export function IncomingTransfersBadge() {
  const store = useCurrentStore()
  const { data: count = 0 } = useIncomingNotesCount(store?.id ?? '', store !== null)
  if (count === 0) return null
  return (
    <span
      aria-label={`MM do przyjęcia: ${count}`}
      className="rounded-full bg-amber-500 px-1.5 text-[0.7rem] leading-[1.125rem] font-semibold text-white tabular-nums animate-in zoom-in-50 fade-in-0 duration-200 motion-reduce:animate-none"
    >
      {count}
    </span>
  )
}

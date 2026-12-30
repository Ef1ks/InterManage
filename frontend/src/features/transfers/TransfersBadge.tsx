import { useCan } from '@/features/auth/api'
import { useCurrentStore } from '@/features/stores/current-store'
import { useTransferCounts } from '@/features/transfers/api'

/** Licznik w menu: MM, które czekają na ruch tej osoby (liczenie widzi każdy, pracę na komputerze ten, kto ją robi). */
export function TransfersBadge() {
  const store = useCurrentStore()
  const canEdit = useCan('TRANSFERS', 'EDIT')
  const { data } = useTransferCounts(store?.id ?? '', store !== null)
  if (!data) return null
  const count =
    data.toCount +
    (canEdit
      ? data.toEnter + data.differences + data.drafts + data.unassigned + data.unpaired + data.unassignedReceipts
      : 0)
  if (count === 0) return null
  return (
    <span
      aria-label={`MM czekające na ten sklep: ${count}`}
      className="rounded-full bg-amber-500 px-1.5 text-[0.7rem] leading-[1.125rem] font-semibold text-white tabular-nums animate-in zoom-in-50 fade-in-0 duration-200 motion-reduce:animate-none"
    >
      {count}
    </span>
  )
}

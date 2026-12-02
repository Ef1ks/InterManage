import { useQueries } from '@tanstack/react-query'
import { Link } from 'react-router'

import { Card } from '@/components/ui/card'
import { reportsKey, useArticleDeliveries } from '@/features/sales/api'
import { api } from '@/lib/api'
import type { ArticleDelivery, SalesHistory } from '@/lib/types'
import { cn } from '@/lib/utils'

import { meaDocumentPath } from './paths'

const plain = (value: number | null | undefined) =>
  value == null ? '—' : value.toLocaleString('pl-PL', { maximumFractionDigits: 3 })

const day = (iso: string) =>
  new Date(`${iso}T00:00:00`).toLocaleDateString('pl-PL', { day: '2-digit', month: '2-digit', year: '2-digit' })

type MeaDeliveries = {
  mea: ArticleDelivery['mea'][number]
  quantity: number
  deliveries: ArticleDelivery[]
}

/** Dostawy artykułu po gazetkach MEA, od najnowszej; dostawa na kilka MEA liczy się do każdego. */
function byMea(deliveries: ArticleDelivery[]): MeaDeliveries[] {
  const groups = new Map<string, MeaDeliveries>()
  for (const delivery of deliveries) {
    for (const mea of delivery.mea) {
      const group = groups.get(mea.number) ?? { mea, quantity: 0, deliveries: [] }
      group.quantity += delivery.quantity
      group.deliveries.push(delivery)
      groups.set(mea.number, group)
    }
  }
  const latest = (group: MeaDeliveries) =>
    group.mea.promoFrom ?? group.deliveries.reduce((max, d) => (d.documentDate > max ? d.documentDate : max), '')
  return [...groups.values()].sort((a, b) => latest(b).localeCompare(latest(a)))
}

/**
 * Panel dokumentu MEA: dostawy artykułu, które przyszły na gazetki MEA (bieżąca wyróżniona), i ile sztuk sprzedało się
 * w czasie promocji każdej z nich (sprzedaż dzienna z kasy do ostatniego dnia ze sprzedażą).
 */
export function MeaArticleDeliveries({
  storeId,
  itm8,
  current,
  lastSaleDate,
}: {
  storeId: string
  itm8: string
  /** Numer otwartego dokumentu MEA. */
  current: string
  lastSaleDate: string
}) {
  const deliveries = useArticleDeliveries(storeId, itm8)
  const groups = byMea(deliveries.data ?? [])
  const periods = groups.map(({ mea }) =>
    mea.promoFrom && mea.promoTo && mea.promoFrom <= lastSaleDate
      ? { from: mea.promoFrom, to: mea.promoTo < lastSaleDate ? mea.promoTo : lastSaleDate }
      : null,
  )
  // Ten sam klucz co wykres artykułu (useSalesHistory), więc okresy już pobrane biorą się z pamięci.
  const sales = useQueries({
    queries: periods.map((range) => ({
      queryKey: [...reportsKey(storeId), 'sales-history', itm8, range, []],
      queryFn: () =>
        api<SalesHistory>(
          `/stores/${storeId}/reports/sales-history?${new URLSearchParams({ from: range!.from, to: range!.to, itm8 })}`,
        ),
      enabled: range !== null,
      staleTime: 10 * 60_000,
    })),
  })

  return (
    <Card className="gap-3 px-5 py-4 text-sm">
      <h3 className="font-semibold">Dostawy na gazetki MEA</h3>
      {deliveries.isLoading ? (
        <div className="loading-shimmer h-16 rounded-lg" />
      ) : groups.length === 0 ? (
        <p className="text-muted-foreground">Ten artykuł nie przyszedł jeszcze na żadną gazetkę MEA.</p>
      ) : (
        <ul className="grid gap-2">
          {groups.map((group, index) => {
            const { mea } = group
            const range = periods[index]
            const sold = sales[index]
            const isCurrent = mea.number === current
            return (
              <li
                key={mea.number}
                className={cn(
                  'grid gap-1 rounded-lg border px-3 py-2',
                  isCurrent && 'border-blue-300 bg-blue-100 dark:border-blue-800 dark:bg-blue-950/60',
                )}
              >
                <div className="flex items-baseline justify-between gap-3">
                  <span className="min-w-0 truncate" title={mea.title ?? undefined}>
                    {isCurrent ? (
                      <strong className="tabular-nums">MEA {mea.number}</strong>
                    ) : (
                      <Link
                        to={meaDocumentPath(mea.number)}
                        className="font-semibold tabular-nums underline-offset-4 hover:underline"
                      >
                        MEA {mea.number}
                      </Link>
                    )}
                    {mea.title && <span className="ml-2 text-muted-foreground">{mea.title}</span>}
                  </span>
                  <span className="shrink-0 text-base font-semibold tabular-nums">
                    {mea.promoFrom && mea.promoTo ? `${day(mea.promoFrom)}–${day(mea.promoTo)}` : 'bez okresu'}
                  </span>
                </div>
                <dl className="grid grid-cols-2 gap-x-4 tabular-nums">
                  <div>
                    <dt className="text-xs text-muted-foreground">
                      Dostawa
                      {group.deliveries.length > 1 ? ` (${group.deliveries.length})` : ''}
                    </dt>
                    <dd
                      className="text-base font-semibold"
                      title={group.deliveries
                        .map((d) => `${day(d.documentDate)} ${d.documentNumber}: ${plain(d.quantity)} szt.`)
                        .join('\n')}
                    >
                      {plain(group.quantity)} szt.
                    </dd>
                  </div>
                  <div>
                    <dt className="text-xs text-muted-foreground">
                      Sprzedane w gazetce
                      {range && mea.promoTo && range.to < mea.promoTo ? ` (do ${day(range.to)})` : ''}
                    </dt>
                    <dd className="text-base font-semibold">
                      {range === null ? (
                        <span className="text-sm font-normal text-muted-foreground">
                          {mea.promoFrom ? 'jeszcze nie trwa' : '—'}
                        </span>
                      ) : sold.isLoading ? (
                        <span className="loading-shimmer inline-block h-5 w-16 rounded" />
                      ) : sold.data ? (
                        `${plain(sold.data.total.quantity)} szt.`
                      ) : (
                        '—'
                      )}
                    </dd>
                  </div>
                </dl>
              </li>
            )
          })}
        </ul>
      )}
    </Card>
  )
}

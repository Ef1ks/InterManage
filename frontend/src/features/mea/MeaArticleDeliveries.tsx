import { useQueries } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'

import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { reportsKey, useArticleDeliveries, useArticleMeaHistory } from '@/features/sales/api'
import { api } from '@/lib/api'
import type { ArticleDelivery, ArticleMea, SalesHistory } from '@/lib/types'
import { cn } from '@/lib/utils'

import { meaDocumentPath } from './paths'

const plain = (value: number | null | undefined) =>
  value == null ? '—' : value.toLocaleString('pl-PL', { maximumFractionDigits: 3 })

/** Ile ostatnich gazetek widać od razu; resztę rozwija przycisk pod listą. */
const SHOWN = 3

const day = (iso: string) =>
  new Date(`${iso}T00:00:00`).toLocaleDateString('pl-PL', { day: '2-digit', month: '2-digit', year: '2-digit' })

type MeaDeliveries = {
  mea: ArticleDelivery['mea'][number]
  quantity: number
  deliveries: ArticleDelivery[]
  /** Zamówienie artykułu na tę gazetkę (z aplikacji albo z eMEA); brak = sklep go nie zapisał. */
  order: ArticleMea | null
}

/**
 * Dostawy artykułu po gazetkach MEA i zamówienia na poprzednie gazetki, od najnowszej; dostawa na kilka MEA liczy się
 * do każdego, a gazetka z zamówieniem bez dostawy też jest na liście.
 */
function byMea(deliveries: ArticleDelivery[], orders: ArticleMea[]): MeaDeliveries[] {
  const groups = new Map<string, MeaDeliveries>()
  for (const delivery of deliveries) {
    for (const mea of delivery.mea) {
      const group = groups.get(mea.number) ?? { mea, quantity: 0, deliveries: [], order: null }
      group.quantity += delivery.quantity
      group.deliveries.push(delivery)
      groups.set(mea.number, group)
    }
  }
  for (const order of orders) {
    const group = groups.get(order.number)
    if (group) group.order = order
    else
      groups.set(order.number, {
        mea: { number: order.number, title: order.title, promoFrom: order.promoFrom, promoTo: order.promoTo },
        quantity: 0,
        deliveries: [],
        order,
      })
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
  const history = useArticleMeaHistory(storeId, itm8)
  const [expanded, setExpanded] = useState(false)
  const all = byMea(deliveries.data ?? [], history.data ?? [])
  // Bieżąca gazetka zostaje na liście, nawet gdy nie jest wśród trzech ostatnich.
  const groups = expanded ? all : all.filter((group, index) => index < SHOWN || group.mea.number === current)
  const hidden = all.length - groups.length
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
      <h3 className="font-semibold">Poprzednie gazetki MEA</h3>
      {deliveries.isLoading || history.isLoading ? (
        <div className="loading-shimmer h-16 rounded-lg" />
      ) : groups.length === 0 ? (
        <p className="text-muted-foreground">
          Tego artykułu nie zamawiano jeszcze na gazetkę MEA i nie przyszedł na żadną.
        </p>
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
                <dl className="grid grid-cols-3 gap-x-4 tabular-nums">
                  <OrderedColis order={group.order} />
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
                      {group.deliveries.length === 0 ? (
                        <span className="text-sm font-normal text-muted-foreground">
                          {orderedUnits(group.order) === 0 ? '—' : 'nie przyszła'}
                        </span>
                      ) : (
                        `${plain(group.quantity)} szt.`
                      )}
                    </dd>
                    <Fulfilment group={group} />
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
      {(hidden > 0 || expanded) && all.length > SHOWN && (
        <Button variant="ghost" size="sm" className="justify-self-start" onClick={() => setExpanded((value) => !value)}>
          {expanded ? 'Pokaż 3 ostatnie' : `Pokaż starsze (${hidden})`}
        </Button>
      )}
    </Card>
  )
}

/**
 * Zamówione sztuki artykułu na gazetkę (kartony R1-R4 × sztuk w COLI): `null` = nie wiadomo (brak zamówienia albo
 * sztuk w kartonie), 0 = zamówienie bez tego artykułu.
 */
function orderedUnits(order: ArticleMea | null): number | null {
  if (!order) return null
  const colis = order.dispatches.reduce((sum, dispatch) => sum + (dispatch.colis ?? 0), 0)
  if (colis === 0) return 0
  return order.unitsPerPack ? colis * order.unitsPerPack : null
}

/**
 * Ile z zamówienia przyszło (PZ na tę gazetkę ÷ zamówione sztuki): potwierdzenie zamówienia dostawą, a przy
 * obciętej dostawie ostrzeżenie. Dostawa bez znanego zamówienia (gazetki sprzed historii eMEA) dostaje dopisek.
 */
function Fulfilment({ group }: { group: MeaDeliveries }) {
  const ordered = orderedUnits(group.order)
  const delivered = group.quantity
  if (group.deliveries.length > 0 && group.order === null) {
    return <p className="text-xs text-muted-foreground">zamówienie nieznane</p>
  }
  if (group.deliveries.length > 0 && ordered === 0) {
    return <p className="text-xs text-muted-foreground">nie było w zamówieniu</p>
  }
  if (ordered === null || ordered === 0) return null
  const percent = Math.round((delivered / ordered) * 100)
  const full = percent >= 95
  return (
    <p
      className={cn(
        'mt-0.5 inline-block w-fit rounded px-1.5 text-xs font-medium',
        full
          ? 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100'
          : 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
      )}
      title={`Zamówiono ${plain(ordered)} szt., przyszło ${plain(delivered)} szt.`}
    >
      {percent}% zamówienia
    </p>
  )
}

/** Zamówione kartony artykułu na gazetkę (suma R1-R4, rozbicie i kto zapisał w podpowiedzi). */
function OrderedColis({ order }: { order: ArticleMea | null }) {
  const dispatches = order?.dispatches.filter((dispatch) => dispatch.colis != null) ?? []
  const colis = dispatches.reduce((sum, dispatch) => sum + (dispatch.colis ?? 0), 0)
  const units = order?.unitsPerPack ? colis * order.unitsPerPack : null
  return (
    <div>
      <dt className="text-xs text-muted-foreground">Zamówiono</dt>
      <dd
        className="text-base font-semibold"
        title={
          order && dispatches.length > 0
            ? [
                ...dispatches.map(
                  (dispatch) =>
                    `R${dispatch.index}${dispatch.date ? ` ${day(dispatch.date)}` : ''}: ${dispatch.colis} kart.`,
                ),
                order.orderedBy ? `Zapisał(a): ${order.orderedBy}` : null,
              ]
                .filter(Boolean)
                .join('\n')
            : undefined
        }
      >
        {order === null ? (
          <span className="text-sm font-normal text-muted-foreground">—</span>
        ) : colis === 0 ? (
          <span className="text-sm font-normal text-muted-foreground">nie zamawiano</span>
        ) : (
          <>
            {plain(colis)} kart.
            {units != null && (
              <span className="ml-1 text-sm font-normal text-muted-foreground">({plain(units)} szt.)</span>
            )}
          </>
        )}
      </dd>
    </div>
  )
}

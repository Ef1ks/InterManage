import { useState } from 'react'
import { toast } from 'sonner'

import { HowTo } from '@/components/HowTo'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { parseNumber } from '@/features/data-entry/grid-values'
import { useDecideFreshPrices, useFreshPrices, useReopenFreshPrice } from '@/features/delivery-intake/api'
import { formatPrice } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError } from '@/lib/api'
import { marginOf } from '@/lib/margin'
import type { FreshPrice } from '@/lib/types'
import { cn } from '@/lib/utils'

const dateTime = new Intl.DateTimeFormat('pl-PL', {
  day: 'numeric',
  month: 'short',
  hour: '2-digit',
  minute: '2-digit',
})
const percent = (value: number | null) =>
  value === null ? '–' : `${value.toLocaleString('pl-PL', { maximumFractionDigits: 1 })}%`

/**
 * Przyjęcia warzyw i mięsa: serwer wprowadza dostawę bez zmiany cen, a pracownik działu ustala nową cenę albo
 * zostawia obecną. Nowe ceny idą zmianą cen do programu sklepu (z niej cenówki).
 */
export function FreshPricesView({ storeId }: { storeId: string }) {
  const { data, isPending, isError, refetch } = useFreshPrices(storeId)
  const decide = useDecideFreshPrices(storeId)
  const reopen = useReopenFreshPrice(storeId)
  const [prices, setPrices] = useState<Record<string, string>>({})

  const open = data?.filter((item) => item.status === 'OPEN') ?? []
  const done = data?.filter((item) => item.status !== 'OPEN') ?? []
  const filled = open.filter((item) => item.canDecide && typeof parseNumber(prices[item.id] ?? '') === 'number')

  const send = (items: { id: string; salePrice: number | null }[], message: string) =>
    decide.mutate(items, {
      onSuccess: () => {
        setPrices((current) => {
          const next = { ...current }
          items.forEach((item) => delete next[item.id])
          return next
        })
        toast.success(message)
      },
      onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać cen'),
    })

  const saveFilled = () =>
    send(
      filled.map((item) => ({ id: item.id, salePrice: parseNumber(prices[item.id]) as number })),
      `Nowe ceny (${filled.length}) poszły do zmiany cen i cenówek`,
    )

  const keep = (item: FreshPrice) =>
    decide.mutate([{ id: item.id, salePrice: null }], {
      onSuccess: () =>
        toast.success(`Cena zostaje: ${item.name}`, {
          action: { label: 'Cofnij', onClick: () => reopen.mutate(item.id) },
        }),
      onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać'),
    })

  return (
    <div className="space-y-5">
      <HowTo
        id="delivery-intake-fresh"
        title="Jak działają przyjęcia warzyw i mięsa"
        steps={[
          'Dostawcę warzyw albo mięsa oznacza się w Ustawieniach i przypisuje mu pracownika działu.',
          'Serwer wprowadza dostawę bez zmiany cen sprzedaży, a artykuły trafiają tutaj.',
          'Gdy marża obecnej ceny przy nowym zakupie jest poniżej progu, pracownik dostaje powiadomienie na telefon.',
          'Wpisz nowe ceny i kliknij „Zapisz ceny” albo zostaw obecną cenę.',
        ]}
      />
      {isPending && <LoadingPanel className="h-72 rounded-xl" />}
      {isError && (
        <p className="rounded-xl border bg-card px-5 py-8 text-center text-sm text-muted-foreground">
          Nie udało się wczytać artykułów.{' '}
          <Button variant="link" className="h-auto p-0" onClick={() => refetch()}>
            Spróbuj ponownie
          </Button>
        </p>
      )}
      {data && (
        <>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <h2 className="text-base font-semibold">Do ustawienia ceny: {open.length}</h2>
            <Button disabled={filled.length === 0} loading={decide.isPending} onClick={saveFilled}>
              Zapisz ceny ({filled.length})
            </Button>
          </div>
          {open.length === 0 ? (
            <p className="rounded-xl border bg-card px-5 py-10 text-center text-sm text-muted-foreground">
              Nie ma artykułów do ustawienia ceny.
            </p>
          ) : (
            <PriceTable
              items={open}
              prices={prices}
              onPrice={(id, value) => setPrices((current) => ({ ...current, [id]: value }))}
              onKeep={keep}
              busy={decide.isPending}
            />
          )}
          {done.length > 0 && (
            <>
              <h2 className="pt-2 text-base font-semibold">Rozstrzygnięte w ostatnich 14 dniach</h2>
              <PriceTable items={done} onReopen={(item) => reopen.mutate(item.id)} busy={reopen.isPending} />
            </>
          )}
        </>
      )}
    </div>
  )
}

function PriceTable({
  items,
  prices,
  onPrice,
  onKeep,
  onReopen,
  busy,
}: {
  items: FreshPrice[]
  prices?: Record<string, string>
  onPrice?: (id: string, value: string) => void
  onKeep?: (item: FreshPrice) => void
  onReopen?: (item: FreshPrice) => void
  busy: boolean
}) {
  return (
    <div className="overflow-x-auto rounded-xl border bg-card">
      <table className="w-full text-sm">
        <thead className="bg-muted/60 text-left text-xs text-muted-foreground">
          <tr>
            <th className="px-3 py-2 font-medium">Artykuł</th>
            <th className="px-3 py-2 font-medium">Dostawa</th>
            <th className="px-3 py-2 text-right font-medium">Zakup netto</th>
            <th className="px-3 py-2 text-right font-medium">Obecna cena</th>
            <th className="px-3 py-2 text-right font-medium">Marża</th>
            <th className="px-3 py-2 text-right font-medium">{onPrice ? 'Nowa cena' : 'Decyzja'}</th>
            <th className="px-3 py-2" />
          </tr>
        </thead>
        <tbody>
          {items.map((item) => {
            const text = prices?.[item.id] ?? ''
            const typed = parseNumber(text)
            const newMargin =
              typeof typed === 'number' && typed > 0 && item.vatPercent !== null
                ? marginOf(typed, item.vatPercent, item.purchasePrice)
                : null
            return (
              <tr key={item.id} className="border-t">
                <td className="px-3 py-2">
                  <span className="flex items-start gap-1">
                    <span>
                      <span className="block font-medium">{item.name}</span>
                      <span className="block text-xs text-muted-foreground tabular-nums">
                        ITM8 {item.itm8.replace(/^0+/, '')}
                        {item.ean && ` · EAN ${item.ean}`}
                      </span>
                    </span>
                    <ArticleStatsButton article={{ itm8: item.itm8, name: item.name, ean: item.ean }} />
                  </span>
                </td>
                <td className="px-3 py-2 text-xs">
                  <span className="block">{item.supplierName ?? '–'}</span>
                  <span className="block text-muted-foreground">
                    {dateTime.format(new Date(item.deliveredAt))}
                    {item.assignee && ` · ${item.assignee}`}
                  </span>
                </td>
                <td className="px-3 py-2 text-right tabular-nums">{formatPrice(item.purchasePrice)}</td>
                <td className="px-3 py-2 text-right tabular-nums">{formatPrice(item.salePriceBefore) || '–'}</td>
                <td className="px-3 py-2 text-right tabular-nums">
                  <span
                    className={cn(
                      item.belowAlert &&
                        'rounded-md bg-red-200 px-1.5 py-0.5 font-semibold text-red-950 dark:bg-red-900/70 dark:text-red-100',
                    )}
                    title={`Próg ${percent(item.marginAlert)}`}
                  >
                    {percent(item.marginBefore)}
                  </span>
                  {newMargin !== null && (
                    <span className="block text-xs text-muted-foreground">nowa {percent(newMargin)}</span>
                  )}
                </td>
                <td className="px-3 py-2 text-right">
                  {onPrice ? (
                    <input
                      inputMode="decimal"
                      value={text}
                      disabled={!item.canDecide}
                      aria-label={`Nowa cena ${item.name}`}
                      aria-invalid={typed === undefined || undefined}
                      onFocus={(event) => event.target.select()}
                      onChange={(event) => onPrice(item.id, event.target.value)}
                      className={cn(
                        'h-8 w-24 rounded-md border border-input bg-background px-2 text-right tabular-nums outline-none focus-visible:ring-3 focus-visible:ring-ring/40 disabled:opacity-50 dark:bg-input/30',
                        typed === undefined && 'border-destructive',
                      )}
                    />
                  ) : (
                    <span className="text-xs">
                      {item.status === 'CHANGED' ? `nowa ${formatPrice(item.newSalePrice)}` : 'cena zostaje'}
                      {item.doneBy && <span className="block text-muted-foreground">{item.doneBy}</span>}
                    </span>
                  )}
                </td>
                <td className="px-3 py-2 text-right">
                  {onKeep && item.canDecide && (
                    <Button size="sm" variant="outline" disabled={busy} onClick={() => onKeep(item)}>
                      Cena zostaje
                    </Button>
                  )}
                  {onReopen && item.status === 'KEPT' && item.canDecide && (
                    <Button size="sm" variant="outline" disabled={busy} onClick={() => onReopen(item)}>
                      Cofnij
                    </Button>
                  )}
                </td>
              </tr>
            )
          })}
        </tbody>
      </table>
    </div>
  )
}

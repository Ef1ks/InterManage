import { useState, type FormEvent } from 'react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { collectorPaths } from '@/features/collectors/paths'
import { formatDocumentDate, formatMoney } from '@/features/documents/format'
import { useCountProduce, useProduceRecount } from '@/features/produce-orders/api'
import { amount, errorText, unit } from '@/features/produce-orders/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ReportEmpty, ReportError, ReportStats } from '@/features/sales/report-layout'
import { StatTile } from '@/features/sales/report-parts'
import { todayIso } from '@/lib/dates'
import type { ProduceRecountCounted, ProduceRecountItem, ProduceRecountReason } from '@/lib/types'
import { cn } from '@/lib/utils'

/** Tyle pozycji dziennie: na tyle starczy czasu na stoisku, a kolejne wskoczą jutro. */
const DAILY = 10

const REASONS: Record<ProduceRecountReason, { label: string; className: string }> = {
  NEGATIVE: {
    label: 'stan ujemny',
    className: 'bg-red-300 text-red-950 dark:bg-red-500/35 dark:text-red-50',
  },
  NOT_SELLING: {
    label: 'nie sprzedaje się',
    className: 'bg-amber-300 text-amber-950 dark:bg-amber-500/35 dark:text-amber-50',
  },
  OLDER_THAN_DELIVERIES: {
    label: 'więcej, niż przyszło',
    className: 'bg-violet-300 text-violet-950 dark:bg-violet-500/35 dark:text-violet-50',
  },
}

const daysWord = (days: number) => (days === 1 ? '1 dzień' : `${days} dni`)

function articlesWord(count: number) {
  if (count === 1) return '1 artykuł'
  const lastTwo = count % 100
  const last = count % 10
  return `${count} ${last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14) ? 'artykuły' : 'artykułów'}`
}

/** Jedno zdanie: co się nie zgadza i co sprawdzić na stoisku. */
function explain(item: ProduceRecountItem) {
  const stock = amount(item.stock, item.weighed)
  switch (item.reason) {
    case 'NEGATIVE':
      return `W systemie ${stock}, a ujemnego stanu nie ma. Policz, ile leży na stoisku i w magazynie.`
    case 'NOT_SELLING':
      return `W systemie ${stock}, a od ${daysWord(item.idleDays)} nic się nie sprzedało (zwykle ${amount(item.average, item.weighed)} dziennie). Sprawdź, czy towar jest na półce.`
    case 'OLDER_THAN_DELIVERIES':
      return `W systemie ${stock}, a przez ostatnie ${daysWord(item.shelfDays)} przyszło ${amount(item.received ?? 0, item.weighed)}. Starszy towar pewnie już wyrzucono.`
  }
}

/**
 * Lista „Do przeliczenia”: kilka artykułów dziennie, których stan wygląda na błędny. Policzona ilość od razu idzie do
 * programu sklepu, bo zamówienie odejmuje stan i błędny stan daje braki albo nadmiar.
 */
export function ProduceRecount({ storeId }: { storeId: string }) {
  const recount = useProduceRecount(storeId)
  const [showAll, setShowAll] = useState(false)
  const data = recount.data

  if (recount.isError) return <ReportError error={recount.error} onRetry={() => recount.refetch()} />
  if (!data) return <LoadingPanel className="h-96 rounded-xl" />

  const visible = showAll ? data.items : data.items.slice(0, DAILY)
  const value = data.items.slice(0, DAILY).reduce((sum, item) => sum + (item.value ?? 0), 0)
  const stale = data.stockDate != null && data.stockDate.slice(0, 10) < todayIso()

  return (
    <>
      <p className="mb-4 max-w-prose text-sm text-pretty text-muted-foreground">
        Artykuły, których stan w systemie wygląda na błędny, od największej kwoty. Policz towar na stoisku i w magazynie
        i wpisz ilość. Przeliczone artykuły zbierają się w jednej inwentaryzacji, która czeka na wgranie w Kolektory →
        Inwentaryzacje, a artykuł znika z listy na {daysWord(data.pauseDays)}.
        {data.stockDate && ` Stany z ${formatDocumentDate(data.stockDate)}.`}
      </p>

      {data.waiting && (
        <div className="mb-4 flex flex-wrap items-center justify-between gap-3 rounded-lg bg-sky-200 px-4 py-3 text-sm text-sky-950 dark:bg-sky-900/60 dark:text-sky-100">
          <p className="max-w-prose text-pretty">
            <span className="font-medium">
              Inwentaryzacja czeka na wgranie: {articlesWord(data.waiting.lineCount)}.
            </span>{' '}
            Wgraj ją, gdy skończysz liczyć: sprzedaż od przeliczenia do wgrania zostanie w stanie pominięta.
          </p>
          <Button size="sm" variant="outline" nativeButton={false} render={<Link to={collectorPaths.inventories} />}>
            Przejdź do inwentaryzacji
          </Button>
        </div>
      )}

      {!data.stockDate ? (
        <ReportEmpty>Sklep nie ma wgranego raportu ze stanami, nie ma czego sprawdzać.</ReportEmpty>
      ) : (
        <>
          {stale && (
            <p className="mb-4 rounded-lg bg-amber-200 px-4 py-3 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100">
              Stany są z {formatDocumentDate(data.stockDate)}. Wgraj nowszą kartotekę, zanim zaczniesz liczyć, bo lista
              może pokazywać już poprawione artykuły.
            </p>
          )}
          {!data.deliveriesKnown && (
            <p className="mb-4 max-w-prose text-sm text-pretty text-muted-foreground">
              Przyjęcia z ostatnich dni nie są wgrane, więc lista nie porównuje stanu z dostawami.
            </p>
          )}

          <ReportStats>
            <StatTile
              label="Do przeliczenia dziś"
              value={String(Math.min(DAILY, data.items.length))}
              detail={data.items.length > DAILY ? `Podejrzanych razem: ${data.items.length}` : 'Najważniejsze'}
              tone="strong"
            />
            <StatTile label="Może się nie zgadzać" value={`${formatMoney(value)} zł`} detail="W cenie zakupu" />
            <StatTile
              label="Przeliczone"
              value={String(data.counted.length)}
              detail={`Przez ${daysWord(data.pauseDays)}`}
            />
          </ReportStats>

          {data.items.length === 0 ? (
            <ReportEmpty>Żaden stan nie wygląda teraz podejrzanie.</ReportEmpty>
          ) : (
            <ul className="grid gap-3 lg:grid-cols-2">
              {visible.map((item) => (
                <RecountCard key={item.itm8} storeId={storeId} item={item} />
              ))}
            </ul>
          )}
          {data.items.length > DAILY && (
            <Button variant="outline" className="mt-3" onClick={() => setShowAll((value) => !value)}>
              {showAll ? 'Pokaż tylko dzisiejsze' : `Pokaż kolejne (${data.items.length - DAILY})`}
            </Button>
          )}
        </>
      )}

      {data.counted.length > 0 && <CountedList counted={data.counted} />}
    </>
  )
}

function RecountCard({ storeId, item }: { storeId: string; item: ProduceRecountItem }) {
  const count = useCountProduce(storeId)
  const [text, setText] = useState('')
  const [error, setError] = useState<string>()

  const submit = (event: FormEvent) => {
    event.preventDefault()
    const quantity = Number(text.trim().replace(',', '.'))
    if (text.trim() === '' || !Number.isFinite(quantity)) {
      setError('Wpisz policzoną ilość, 0 gdy nic nie ma')
      return
    }
    if (quantity < 0) {
      setError('Ilość nie może być ujemna')
      return
    }
    if (!item.weighed && !Number.isInteger(quantity)) {
      setError('Ten artykuł liczy się w sztukach')
      return
    }
    setError(undefined)
    count.mutate(
      { itm8: item.itm8, quantity, reason: item.reason },
      {
        onSuccess: () =>
          toast.success(`${item.name}: ${amount(quantity, item.weighed)}`, {
            description: 'Dopisane do inwentaryzacji, która czeka na wgranie',
          }),
        onError: (failure) => setError(errorText(failure, 'Nie udało się zapisać')),
      },
    )
  }

  return (
    <li>
      <Card className="h-full gap-3 p-4">
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-x-1.5">
              <span className="font-medium">{item.name}</span>
              {item.brand && <span className="text-muted-foreground">{item.brand}</span>}
              <ArticleStatsButton article={item} />
            </div>
            <div className="text-xs text-muted-foreground tabular-nums">
              {item.kind} · {item.itm8.replace(/^0+/, '')}
            </div>
          </div>
          <div className="shrink-0 text-right">
            <span className={cn('rounded-md px-1.5 text-xs font-medium', REASONS[item.reason].className)}>
              {REASONS[item.reason].label}
            </span>
            {item.value != null && (
              <div className="mt-1 text-sm font-semibold tabular-nums">do {formatMoney(item.value)} zł</div>
            )}
          </div>
        </div>
        <p className="text-sm text-pretty">{explain(item)}</p>
        <form onSubmit={submit} className="mt-auto flex items-start gap-2">
          <TextField
            label={`Policzone (${unit(item.weighed)})`}
            inputMode={item.weighed ? 'decimal' : 'numeric'}
            autoComplete="off"
            value={text}
            onChange={(event) => setText(event.target.value)}
            error={error}
            className="flex-1"
          />
          <Button type="submit" size="lg" loading={count.isPending} className="mt-1">
            Zapisz stan
          </Button>
        </form>
      </Card>
    </li>
  )
}

function CountedList({ counted }: { counted: ProduceRecountCounted[] }) {
  return (
    <section className="mt-8">
      <h3 className="font-semibold">Przeliczone</h3>
      <p className="mb-3 max-w-prose text-sm text-pretty text-muted-foreground">
        Pomyłkę poprawisz kolejnym przeliczeniem: dopóki inwentaryzacja czeka, podmienia ilość.
      </p>
      <Card className="overflow-x-auto p-0">
        <table className="w-full text-sm">
          <thead>
            <tr className="border-b text-left text-xs text-muted-foreground">
              <th className="py-2 pr-3 pl-4 font-medium">Artykuł</th>
              <th className="px-3 py-2 text-right font-medium">Było</th>
              <th className="px-3 py-2 text-right font-medium">Policzone</th>
              <th className="px-3 py-2 text-right font-medium">Różnica</th>
              <th className="px-3 py-2 font-medium">Mercalys</th>
              <th className="py-2 pr-4 pl-3 font-medium">Kto i kiedy</th>
            </tr>
          </thead>
          <tbody>
            {counted.map((row) => (
              <tr key={row.id} className="border-b last:border-0">
                <td className="py-2 pr-3 pl-4">
                  <span className="flex flex-wrap items-center gap-x-1.5">
                    {row.name}
                    <ArticleStatsButton article={row} />
                  </span>
                </td>
                <td className="px-3 py-2 text-right whitespace-nowrap tabular-nums">
                  {amount(row.stockBefore, row.weighed)}
                </td>
                <td className="px-3 py-2 text-right font-medium whitespace-nowrap tabular-nums">
                  {amount(row.quantity, row.weighed)}
                </td>
                <td className="px-3 py-2 text-right whitespace-nowrap tabular-nums">
                  {row.difference == null ? '–' : `${row.difference > 0 ? '+' : ''}${formatMoney(row.difference)} zł`}
                </td>
                <td className="px-3 py-2">
                  {row.loaded ? (
                    <span className="rounded-md bg-emerald-200 px-1.5 text-xs font-medium text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100">
                      wgrane
                    </span>
                  ) : (
                    <span className="rounded-md bg-amber-200 px-1.5 text-xs font-medium text-amber-950 dark:bg-amber-900/70 dark:text-amber-100">
                      czeka
                    </span>
                  )}
                </td>
                <td className="py-2 pr-4 pl-3 whitespace-nowrap text-muted-foreground">
                  {row.countedBy ?? '–'}, {new Date(row.countedAt).toLocaleString('pl-PL', DATE_TIME)}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </Card>
    </section>
  )
}

const DATE_TIME: Intl.DateTimeFormatOptions = { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' }

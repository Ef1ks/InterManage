import { CheckIcon } from 'lucide-react'
import type { ReactNode } from 'react'

import { SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Card } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { countFormat, formatDocumentDate, formatMoney, formatPrice, formatQuantity } from '@/features/documents/format'
import { useTillPriceChanges } from '@/features/market/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { formatRange, PERIOD_MODES } from '@/features/sales/periods'
import { ReportExportButtons } from '@/features/sales/report-export'
import {
  ReportEmpty,
  ReportError,
  ReportFilterRow,
  ReportFilters,
  ReportHeader,
  ReportStats,
  ReportToolbar,
} from '@/features/sales/report-layout'
import { FilterGroup, StatTile } from '@/features/sales/report-parts'
import { MODE_PARAMS, PeriodPicker, useReportParams, useReportPeriod } from '@/features/sales/report-period'
import { addDays, todayIso } from '@/lib/dates'
import { matchesSearch } from '@/lib/search'
import type { TillPriceChanges } from '@/lib/types'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

/** Jak MarketAnalysisService.MAX_DAYS. */
const MAX_DAYS = 92
/** Tyle wierszy na ekranie; reszta przez szukanie i Excel. */
const SHOWN = 200
const MISSING_SHOWN = 5

const time = new Intl.DateTimeFormat('pl-PL', {
  day: '2-digit',
  month: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
})

/**
 * Zmiany cen na kasie z programu kasowego. Najważniejsze są artykuły do poprawy: tę samą cenę kasjer wbił ręcznie na
 * kilku paragonach jednego dnia, więc zła jest cena w systemie. Niżej wszystkie ręczne zmiany i promocje jako suma.
 */
export function TillPriceChangesReport({ storeId }: { storeId: string }) {
  const { params, update } = useReportParams()
  const period = useReportPeriod({
    params,
    lastDate: addDays(todayIso(), -1),
    defaultMode: 'day',
    customDays: 14,
    maxDays: MAX_DAYS,
  })
  const { mode, customError, range } = period
  const report = useTillPriceChanges(storeId, range, !customError)

  return (
    <>
      <ReportHeader title="Zmiany cen na kasie">
        Ceny, które kasjerzy zmienili ręcznie. Papierosy są pominięte, a promocje naliczone przez kasę stoją osobno.
      </ReportHeader>
      <ReportFilters>
        <ReportFilterRow>
          <FilterGroup legend="Okres">
            <SegmentedField
              label="Okres"
              size="field"
              options={PERIOD_MODES}
              value={mode}
              onChange={(next) => update({ okres: MODE_PARAMS[next] })}
            />
          </FilterGroup>
          <FilterGroup legend="Data">
            <PeriodPicker period={period} update={update} lastDateLabel="Wczoraj" />
          </FilterGroup>
        </ReportFilterRow>
      </ReportFilters>
      {customError ? (
        <ReportEmpty>{customError}</ReportEmpty>
      ) : report.isError ? (
        <ReportError onRetry={() => report.refetch()} error={report.error} />
      ) : !report.data ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : (
        <div className={cn('transition-opacity duration-150', report.isPlaceholderData && 'opacity-60')}>
          <Results storeId={storeId} report={report.data} />
        </div>
      )}
    </>
  )
}

function Results({ storeId, report }: { storeId: string; report: TillPriceChanges }) {
  const searchField = useSearchParamText('szukaj')
  const range = { from: report.from, to: report.to }
  const { missingDays, fixes } = report
  const open = fixes.filter((fix) => !fix.corrected).length
  const lines = report.lines.filter((line) =>
    matchesSearch([line.name, line.ean, line.itm8, line.cashier, line.receipt], searchField.text),
  )
  const nothing = report.lines.length === 0 && report.promos.length === 0
  const missing = missingDays.length > 0 && (
    <p className="mb-4 rounded-xl bg-amber-200 px-4 py-2.5 text-sm text-amber-950 dark:bg-amber-500/25 dark:text-amber-100">
      Brakuje raportu z kasy: {missingDays.slice(0, MISSING_SHOWN).map(formatDocumentDate).join(', ')}
      {missingDays.length > MISSING_SHOWN && ` i ${missingDays.length - MISSING_SHOWN} więcej`}. Poprzedni dzień pobiera
      się rano, a starsze zlecisz w Imporcie danych.
    </p>
  )
  if (nothing) {
    return missing || <ReportEmpty>W tym okresie nikt nie zmieniał cen na kasie.</ReportEmpty>
  }

  return (
    <>
      {missing}
      <ReportStats>
        <StatTile
          label="Do poprawy w systemie"
          value={countFormat.format(open)}
          detail={fixes.length > open ? `${fixes.length - open} już poprawione` : null}
          tone={open > 0 ? 'bad' : 'good'}
        />
        <StatTile
          label="Ręczne zmiany"
          value={formatMoney(report.manualValue)}
          detail={`Zmian: ${countFormat.format(report.manualChanges)}${
            report.hiddenTobacco > 0 ? `, bez ${countFormat.format(report.hiddenTobacco)} na papierosach` : ''
          }`}
        />
        <StatTile
          label="Promocje naliczone przez kasę"
          value={formatMoney(report.promoValue)}
          detail={`${countFormat.format(report.promos.length)} artykułów`}
        />
      </ReportStats>

      <Section
        title="Do poprawy w systemie"
        note="Ta sama ręczna zmiana na co najmniej dwóch paragonach jednego dnia. Zwykle cena w systemie jest inna niż na półce."
      >
        {fixes.length === 0 ? (
          <ReportEmpty>Żadnej ceny nie zmieniano więcej niż raz w ciągu dnia.</ReportEmpty>
        ) : (
          <Card className="py-0">
            <Table className="tabular-nums">
              <TableHeader>
                <TableRow>
                  <TableHead>Artykuł</TableHead>
                  <TableHead className="text-right">Cena na kasie</TableHead>
                  <TableHead className="text-right">Kasjer wbił</TableHead>
                  <TableHead className="text-right">Cena w systemie</TableHead>
                  <TableHead className="text-right">Paragony</TableHead>
                  <TableHead className="text-right">Różnica</TableHead>
                  <TableHead>Ostatnio</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {fixes.map((fix) => (
                  <TableRow key={`${fix.ean}/${fix.priceBefore}/${fix.priceAfter}`}>
                    <ArticleCell article={fix} />
                    <TableCell className="text-right">{formatPrice(fix.priceBefore)}</TableCell>
                    <TableCell className="text-right font-semibold">{formatPrice(fix.priceAfter)}</TableCell>
                    <TableCell className="text-right">
                      {fix.corrected ? (
                        <span className="inline-flex items-center gap-1 rounded-md bg-emerald-200 px-2 py-0.5 text-emerald-950 dark:bg-emerald-900/60 dark:text-emerald-100">
                          <CheckIcon aria-hidden className="size-3.5" />
                          {formatPrice(fix.currentPrice)}
                          <span className="sr-only">, poprawiona</span>
                        </span>
                      ) : fix.currentPrice == null ? (
                        <span className="text-muted-foreground">brak w kartotece</span>
                      ) : (
                        formatPrice(fix.currentPrice)
                      )}
                    </TableCell>
                    <TableCell className="text-right">{countFormat.format(fix.receipts)}</TableCell>
                    <TableCell className="text-right">{formatMoney(fix.value)}</TableCell>
                    <TableCell>{formatDocumentDate(fix.lastDay)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Card>
        )}
      </Section>

      <Section title="Wszystkie ręczne zmiany">
        <ReportToolbar
          search={
            <SearchInput
              value={searchField.text}
              onChange={searchField.setText}
              placeholder={
                report.cashiersVisible ? 'Artykuł, EAN, kasjer albo paragon' : 'Artykuł, EAN albo numer paragonu'
              }
            />
          }
        >
          <ReportExportButtons
            storeId={storeId}
            disabled={lines.length === 0}
            table={() => ({
              title: 'Zmiany cen na kasie',
              notes: [formatRange(range), 'Ręczne zmiany bez papierosów'],
              columns: [
                { header: 'Kiedy', value: (row) => time.format(new Date(row.soldAt)), width: 14 },
                { header: 'Kasa', value: (row) => row.till, width: 6 },
                { header: 'Paragon', value: (row) => row.receipt, width: 10 },
                ...(report.cashiersVisible
                  ? [{ header: 'Kasjer', value: (row: TillPriceChanges['lines'][number]) => row.cashier, width: 22 }]
                  : []),
                { header: 'EAN', value: (row) => row.ean, width: 15 },
                { header: 'Artykuł', value: (row) => row.name, width: 34 },
                { header: 'Ilość', kind: 'number', value: (row) => row.quantity },
                { header: 'Cena przed', kind: 'money', value: (row) => row.priceBefore },
                { header: 'Cena po', kind: 'money', value: (row) => row.priceAfter },
                { header: 'Różnica', kind: 'money', value: (row) => row.value },
              ],
              rows: lines,
            })}
          />
        </ReportToolbar>
        {lines.length === 0 ? (
          <ReportEmpty>
            {report.lines.length === 0 ? 'Brak ręcznych zmian.' : 'Nic nie pasuje do szukania.'}
          </ReportEmpty>
        ) : (
          <Card className="py-0">
            <Table className="tabular-nums">
              <TableHeader>
                <TableRow>
                  <TableHead>Artykuł</TableHead>
                  <TableHead className="text-right">Ilość</TableHead>
                  <TableHead className="text-right">Cena</TableHead>
                  <TableHead className="text-right">Różnica</TableHead>
                  {report.cashiersVisible && <TableHead>Kasjer</TableHead>}
                  <TableHead>Paragon</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {lines.slice(0, SHOWN).map((line) => (
                  <TableRow
                    key={[
                      line.soldAt,
                      line.till,
                      line.receipt,
                      line.ean,
                      line.priceBefore,
                      line.priceAfter,
                      line.method,
                    ].join('/')}
                  >
                    <ArticleCell article={line} />
                    <TableCell className="text-right">{formatQuantity(line.quantity)}</TableCell>
                    <TableCell className="text-right">
                      <span className="text-muted-foreground">{formatPrice(line.priceBefore)} →</span>{' '}
                      {formatPrice(line.priceAfter)}
                    </TableCell>
                    <TableCell className="text-right font-medium">{formatMoney(line.value)}</TableCell>
                    {report.cashiersVisible && <TableCell>{line.cashier}</TableCell>}
                    <TableCell className="text-muted-foreground">
                      {time.format(new Date(line.soldAt))}, kasa {line.till}, nr {line.receipt}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Card>
        )}
        <Rest count={lines.length} />
      </Section>

      <Section title="Promocje naliczone przez kasę" note="Suma na artykuł w całym okresie, od największej kwoty.">
        {report.promos.length === 0 ? (
          <ReportEmpty>Kasa nie naliczyła żadnej promocji.</ReportEmpty>
        ) : (
          <Card className="py-0">
            <Table className="tabular-nums">
              <TableHeader>
                <TableRow>
                  <TableHead>Artykuł</TableHead>
                  <TableHead className="text-right">Ilość</TableHead>
                  <TableHead className="text-right">Obniżka</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {report.promos.slice(0, SHOWN).map((promo) => (
                  <TableRow key={promo.ean}>
                    <ArticleCell article={promo} />
                    <TableCell className="text-right">{formatQuantity(promo.quantity)}</TableCell>
                    <TableCell className="text-right">{formatMoney(promo.value)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Card>
        )}
        <Rest count={report.promos.length} />
      </Section>
    </>
  )
}

function Section({ title, note, children }: { title: string; note?: string; children: ReactNode }) {
  return (
    <section className="mb-8">
      <h3 className="text-base font-semibold">{title}</h3>
      {note && <p className="mt-0.5 max-w-3xl text-sm text-pretty text-muted-foreground">{note}</p>}
      <div className="mt-3">{children}</div>
    </section>
  )
}

function ArticleCell({ article }: { article: { ean: string; itm8: string | null; name: string } }) {
  return (
    <TableCell className="min-w-56 whitespace-normal">
      <span className="flex items-center gap-1.5">
        <span className="font-medium">{article.name}</span>
        {article.itm8 && <ArticleStatsButton article={{ itm8: article.itm8, name: article.name, ean: article.ean }} />}
      </span>
      <span className="text-xs text-muted-foreground">{article.ean}</span>
    </TableCell>
  )
}

function Rest({ count }: { count: number }) {
  return (
    count > SHOWN && (
      <p className="mt-2 text-sm text-muted-foreground tabular-nums">
        Na ekranie {SHOWN} największych z {countFormat.format(count)}.
      </p>
    )
  )
}

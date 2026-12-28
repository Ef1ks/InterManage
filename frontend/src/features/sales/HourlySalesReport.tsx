import { useState } from 'react'

import { SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Card } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { countFormat, formatDocumentDate, formatMoney } from '@/features/documents/format'
import { useHourlySales } from '@/features/market/api'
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
import { PeriodPicker, useReportParams, useReportPeriod } from '@/features/sales/report-period'
import { todayIso } from '@/lib/dates'
import type { HourlySales } from '@/lib/types'
import { cn } from '@/lib/utils'

type Measure = 'gross' | 'customers' | 'basket'
type Hour = HourlySales['hours'][number]

const MEASURES: { value: Measure; label: string; param: string | null }[] = [
  { value: 'gross', label: 'Sprzedaż', param: null },
  { value: 'customers', label: 'Klienci', param: 'klienci' },
  { value: 'basket', label: 'Koszyk', param: 'koszyk' },
]
const time = new Intl.DateTimeFormat('pl-PL', { hour: '2-digit', minute: '2-digit' })
const dateTime = new Intl.DateTimeFormat('pl-PL', { day: 'numeric', month: 'long', hour: '2-digit', minute: '2-digit' })
const weekday = new Intl.DateTimeFormat('pl-PL', { weekday: 'long' })
const compact = new Intl.NumberFormat('pl-PL', { notation: 'compact', maximumFractionDigits: 1 })
const percent = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 1, signDisplay: 'exceptZero' })

const current = (row: Hour, measure: Measure) => row[measure]
const previous = (row: Hour, measure: Measure) =>
  measure === 'gross' ? row.previousGross : measure === 'customers' ? row.previousCustomers : row.previousBasket
const show = (value: number | null, measure: Measure) =>
  value == null ? '–' : measure === 'customers' ? countFormat.format(value) : formatMoney(value)
const hourLabel = (hour: number) => `${hour}:00-${hour + 1}:00`
const change = (now: number | null, before: number | null) => (now == null || !before ? null : (now / before - 1) * 100)
const changeLabel = (value: number | null) => (value == null ? '–' : `${percent.format(value)}%`)
const changeColor = (value: number | null) =>
  !value
    ? 'text-muted-foreground'
    : value > 0
      ? 'text-emerald-700 dark:text-emerald-400'
      : 'text-red-700 dark:text-red-400'

/**
 * Sprzedaż w każdej godzinie dnia z programu kasowego, obok tego samego dnia tydzień wcześniej. Dziś porównuje tylko
 * godziny, które już się skończyły, żeby trwająca nie wyglądała na spadek.
 */
export function HourlySalesReport({ storeId }: { storeId: string }) {
  const { params, update } = useReportParams()
  const period = useReportPeriod<'day'>({
    params,
    lastDate: todayIso(),
    defaultMode: 'day',
    customDays: 1,
    modes: ['day'],
  })
  const day = period.anchor
  const measure = MEASURES.find((option) => option.param === params.get('miara'))?.value ?? 'gross'
  const report = useHourlySales(storeId, day)

  return (
    <>
      <ReportHeader title="Sprzedaż godzinowa">
        Klienci, sprzedaż brutto i średni koszyk w każdej godzinie, z programu kasowego. Dzisiejszy dzień dochodzi co
        godzinę.
      </ReportHeader>
      <ReportFilters>
        <ReportFilterRow>
          <FilterGroup legend="Dzień">
            <PeriodPicker period={period} update={update} lastDateLabel="Dziś" />
          </FilterGroup>
          <FilterGroup legend="Na wykresie">
            <SegmentedField
              label="Na wykresie"
              size="field"
              options={MEASURES}
              value={measure}
              onChange={(next) => update({ miara: MEASURES.find(({ value }) => value === next)?.param ?? null })}
            />
          </FilterGroup>
        </ReportFilterRow>
      </ReportFilters>
      {report.isError ? (
        <ReportError onRetry={() => report.refetch()} error={report.error} />
      ) : !report.data ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : report.data.importedAt == null ? (
        <ReportEmpty>
          Sprzedaży godzinowej za {formatDocumentDate(report.data.day)} jeszcze nie ma. Starsze dni zlecisz w Imporcie
          danych.
        </ReportEmpty>
      ) : report.data.hours.length === 0 ? (
        <ReportEmpty>W tym dniu kasy nic nie sprzedały.</ReportEmpty>
      ) : (
        <div className={cn('transition-opacity duration-150', report.isPlaceholderData && 'opacity-60')}>
          <Results storeId={storeId} report={report.data} importedAt={report.data.importedAt} measure={measure} />
        </div>
      )}
    </>
  )
}

function Results({
  storeId,
  report,
  importedAt,
  measure,
}: {
  storeId: string
  report: HourlySales
  importedAt: string
  measure: Measure
}) {
  const { total, comparable, previousComparable, previousAvailable: compared, comparableUntil } = report
  const before = `${weekday.format(new Date(`${report.previousDay}T12:00`))} ${formatDocumentDate(report.previousDay)}`
  const until = comparableUntil < 24 ? ` do ${comparableUntil}:00` : ''
  const detail = (now: number | null, then: number | null, measureOf: Measure) =>
    compared && comparableUntil > 0 ? `${changeLabel(change(now, then))}${until} (${show(then, measureOf)})` : null

  return (
    <>
      <ReportStats>
        <StatTile
          label="Sprzedaż brutto"
          value={formatMoney(total.gross)}
          detail={detail(comparable.gross, previousComparable.gross, 'gross')}
          tone="strong"
        />
        <StatTile
          label="Klienci"
          value={countFormat.format(total.customers)}
          detail={detail(comparable.customers, previousComparable.customers, 'customers')}
        />
        <StatTile
          label="Średni koszyk"
          value={show(total.basket, 'basket')}
          detail={detail(comparable.basket, previousComparable.basket, 'basket')}
        />
      </ReportStats>
      <p className="mb-4 text-sm text-pretty text-muted-foreground">
        {report.complete
          ? 'Cały dzień.'
          : report.day === todayIso()
            ? `Stan z ${time.format(new Date(importedAt))}.`
            : `Dzień niepełny, stan z ${dateTime.format(new Date(importedAt))}. Reszta pobierze się rano.`}{' '}
        {compared
          ? `Porównanie: ${before}${until && `, tylko pełne godziny${until}`}.`
          : `Bez porównania, bo ${before} nie jest pobrany.`}
      </p>
      <HourlyChart report={report} measure={measure} before={before} />

      <ReportToolbar search={<h3 className="text-base font-semibold">Godziny</h3>}>
        <ReportExportButtons
          storeId={storeId}
          table={() => ({
            title: 'Sprzedaż godzinowa',
            notes: [
              formatDocumentDate(report.day),
              compared && `Porównanie: ${before}`,
              !report.complete && `Stan z ${dateTime.format(new Date(importedAt))}`,
            ],
            columns: [
              { header: 'Godzina', value: (row) => hourLabel(row.hour) },
              { header: 'Klienci', kind: 'number', value: (row) => row.customers },
              { header: 'Klienci przed', kind: 'number', value: (row) => row.previousCustomers },
              { header: 'Sprzedaż', kind: 'money', value: (row) => row.gross },
              { header: 'Sprzedaż przed', kind: 'money', value: (row) => row.previousGross },
              { header: 'Koszyk', kind: 'money', value: (row) => row.basket },
              { header: 'Koszyk przed', kind: 'money', value: (row) => row.previousBasket },
            ],
            rows: report.hours,
          })}
        />
      </ReportToolbar>
      <Card className="py-0">
        <Table className="tabular-nums">
          <TableHeader>
            <TableRow>
              <TableHead>Godzina</TableHead>
              <TableHead className="text-right">Klienci</TableHead>
              <TableHead className="text-right">Sprzedaż</TableHead>
              <TableHead className="text-right">Tydzień wcześniej</TableHead>
              <TableHead className="text-right">Zmiana</TableHead>
              <TableHead className="text-right">Koszyk</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {report.hours.map((row) => {
              // Godziny, której nie ma jeszcze w całości, nie oceniamy.
              const difference = row.hour < comparableUntil ? change(row.gross ?? 0, row.previousGross) : null
              return (
                <TableRow key={row.hour}>
                  <TableCell className="font-medium">{hourLabel(row.hour)}</TableCell>
                  <TableCell className="text-right">{show(row.customers, 'customers')}</TableCell>
                  <TableCell className="text-right">{show(row.gross, 'gross')}</TableCell>
                  <TableCell className="text-right text-muted-foreground">{show(row.previousGross, 'gross')}</TableCell>
                  <TableCell className={cn('text-right', changeColor(difference))}>{changeLabel(difference)}</TableCell>
                  <TableCell className="text-right">{show(row.basket, 'basket')}</TableCell>
                </TableRow>
              )
            })}
          </TableBody>
          <TableFooter>
            <TableRow>
              <TableCell>Razem</TableCell>
              <TableCell className="text-right">{countFormat.format(total.customers)}</TableCell>
              <TableCell className="text-right">{formatMoney(total.gross)}</TableCell>
              <TableCell />
              <TableCell />
              <TableCell className="text-right">{show(total.basket, 'basket')}</TableCell>
            </TableRow>
          </TableFooter>
        </Table>
      </Card>
    </>
  )
}

/** Okrągła górna podziałka osi. */
function niceMax(value: number) {
  const power = 10 ** Math.floor(Math.log10(value))
  return ([1, 2, 4, 5, 8].find((step) => step * power >= value) ?? 10) * power
}

/** Para słupków na godzinę: dzień w kolorze, porównanie szare. Dokładne liczby pod kursorem i w tabeli pod wykresem. */
function HourlyChart({ report, measure, before }: { report: HourlySales; measure: Measure; before: string }) {
  const [active, setActive] = useState<number | null>(null)
  const compared = report.previousAvailable
  const max = niceMax(
    Math.max(1, ...report.hours.flatMap((row) => [current(row, measure) ?? 0, previous(row, measure) ?? 0])),
  )
  const hovered = report.hours.find((row) => row.hour === active)
  const height = (value: number | null) => `${Math.max(0, ((value ?? 0) / max) * 100)}%`
  return (
    <Card className="mb-6 gap-3 p-4">
      <div className="flex min-h-5 flex-wrap items-center gap-x-5 gap-y-1 text-sm tabular-nums">
        <span className="flex items-center gap-2">
          <span aria-hidden className="size-3 rounded-sm bg-sky-600 dark:bg-sky-500" />
          {formatDocumentDate(report.day)}
          {hovered && <span className="font-semibold">{show(current(hovered, measure), measure)}</span>}
        </span>
        {compared && (
          <span className="flex items-center gap-2">
            <span aria-hidden className="size-3 rounded-sm bg-foreground/30" />
            {before}
            {hovered && <span className="font-semibold">{show(previous(hovered, measure), measure)}</span>}
          </span>
        )}
        {hovered && <span className="text-muted-foreground">{hourLabel(hovered.hour)}</span>}
      </div>
      <div
        role="img"
        aria-label={`${MEASURES.find(({ value }) => value === measure)?.label} w godzinach, liczby w tabeli poniżej`}
        className="flex gap-2"
        onPointerLeave={() => setActive(null)}
      >
        <div className="flex h-56 w-12 shrink-0 flex-col justify-between text-right text-xs text-muted-foreground tabular-nums">
          {[max, max / 2, 0].map((tick) => (
            <span key={tick} className="-my-2 leading-4">
              {compact.format(tick)}
            </span>
          ))}
        </div>
        <div className="min-w-0 flex-1">
          <div className="relative flex h-56 border-b border-foreground/30">
            <span aria-hidden className="absolute inset-x-0 top-0 border-t border-dashed" />
            <span aria-hidden className="absolute inset-x-0 top-1/2 border-t border-dashed" />
            {report.hours.map((row) => (
              <div
                key={row.hour}
                className={cn(
                  'relative flex min-w-0 flex-1 items-end justify-center gap-0.5 px-0.5 sm:px-1.5',
                  active === row.hour && 'bg-foreground/5',
                )}
                onPointerEnter={() => setActive(row.hour)}
                onPointerDown={() => setActive(row.hour)}
              >
                {compared && (
                  <span
                    className="max-w-5 flex-1 rounded-t bg-foreground/30"
                    style={{ height: height(previous(row, measure)) }}
                  />
                )}
                <span
                  className="max-w-5 flex-1 rounded-t bg-sky-600 dark:bg-sky-500"
                  style={{ height: height(current(row, measure)) }}
                />
              </div>
            ))}
          </div>
          <div aria-hidden className="mt-1.5 flex text-center text-xs text-muted-foreground tabular-nums">
            {report.hours.map((row) => (
              <span key={row.hour} className="min-w-0 flex-1">
                {row.hour}
              </span>
            ))}
          </div>
        </div>
      </div>
    </Card>
  )
}

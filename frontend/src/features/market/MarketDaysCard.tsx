import { useState } from 'react'
import { toast } from 'sonner'

import { DateField, Form, FormActions, SegmentedField, SwitchField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { formatDocumentDate } from '@/features/documents/format'
import { MARKET_REPORT_TITLES, useMarketStatus, useRequestMarketDays } from '@/features/market/api'
import { daysLabel, formatRange } from '@/features/sales/periods'
import { ApiError } from '@/lib/api'
import { addDays, todayIso } from '@/lib/dates'
import type { MarketReportKind, MarketStatus } from '@/lib/types'

type Choice = 'ALL' | MarketReportKind
const CHOICES: { value: Choice; label: string }[] = [
  { value: 'ALL', label: 'Oba raporty' },
  { value: 'HOURLY_SALES', label: 'Sprzedaż godzinowa' },
  { value: 'PRICE_CHANGES', label: 'Zmiany cen' },
]
const FAILED_SHOWN = 5

/**
 * Raporty z programu kasowego w Imporcie danych: które dni są w bazie, ile czeka, które się nie udały i zlecenie
 * starszych dni. Bez logowania do Marketu karty nie ma.
 */
export function MarketDaysCard({ storeId, canImport }: { storeId: string; canImport: boolean }) {
  const status = useMarketStatus(storeId)
  if (!status.data?.configured) return null
  return (
    <Card aria-labelledby="market-days" className="mb-8 gap-4 p-5">
      <div className="grid gap-1">
        <h2 id="market-days" className="text-base font-semibold">
          Raporty z programu kasowego Market
        </h2>
        <p className="max-w-3xl text-sm text-pretty text-muted-foreground">
          Komputer sklepu pobiera je sam, razem z brakującymi dniami z ostatnich 4 tygodni. Starsze dni zlecisz tutaj:
          pobierają się po kilka naraz między 6:20 a 23:00, gdy w sklepie nie działa żadne inne makro.
        </p>
      </div>
      <dl className="grid gap-4 sm:grid-cols-2">
        {status.data.reports.map((report) => (
          <ReportState key={report.report} report={report} />
        ))}
      </dl>
      {!status.data.enabled ? (
        <p className="text-sm text-amber-800 dark:text-amber-300">
          Raporty z Marketu są wyłączone. Włączysz je w Ustawieniach sklepu → Agent sklepu.
        </p>
      ) : (
        canImport && <RequestDays storeId={storeId} />
      )}
    </Card>
  )
}

function ReportState({ report }: { report: MarketStatus['reports'][number] }) {
  const { firstDay, lastDay, waiting, failed } = report
  return (
    <div className="grid content-start gap-1 text-sm tabular-nums">
      <dt className="font-medium">{MARKET_REPORT_TITLES[report.report]}</dt>
      <dd className="text-muted-foreground">
        {firstDay && lastDay ? `W bazie ${formatRange({ from: firstDay, to: lastDay })}` : 'Jeszcze nic nie pobrano'}
        {waiting > 0 && `, czeka ${daysLabel(waiting)}`}
      </dd>
      {failed.length > 0 && (
        <dd className="text-red-700 dark:text-red-300">
          <span title={failed[0].error ?? undefined}>
            Nie udało się po 3 próbach:{' '}
            {failed
              .slice(0, FAILED_SHOWN)
              .map((day) => formatDocumentDate(day.day))
              .join(', ')}
            {failed.length > FAILED_SHOWN && ` i ${failed.length - FAILED_SHOWN} więcej`}
          </span>
          . Zleć te dni jeszcze raz.
        </dd>
      )}
    </div>
  )
}

function RequestDays({ storeId }: { storeId: string }) {
  const request = useRequestMarketDays(storeId)
  const yesterday = addDays(todayIso(), -1)
  const [choice, setChoice] = useState<Choice>('ALL')
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [again, setAgain] = useState(false)
  const reversed = from !== '' && to !== '' && from > to

  const submit = (event: React.FormEvent) => {
    event.preventDefault()
    if (!from || !to || reversed) {
      toast.error(reversed ? 'Data „od” jest późniejsza niż „do”' : 'Wybierz, od kiedy do kiedy pobrać raporty')
      return
    }
    request.mutate(
      { reports: choice === 'ALL' ? ['HOURLY_SALES', 'PRICE_CHANGES'] : [choice], from, to, again },
      {
        onSuccess: () => toast.success(`Zlecono dni ${formatRange({ from, to })}`),
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zlecić dni.'),
      },
    )
  }

  return (
    <Form onSubmit={submit} error={null} className="border-t pt-4">
      <SegmentedField label="Raport" size="field" options={CHOICES} value={choice} onChange={setChoice} />
      <div className="grid gap-3 sm:grid-cols-2">
        <DateField label="Od" value={from} onChange={setFrom} max={yesterday} shortcuts={[]} />
        <DateField
          label="Do"
          value={to}
          onChange={setTo}
          max={yesterday}
          shortcuts={[]}
          error={reversed ? 'Data „od” jest późniejsza niż „do”.' : undefined}
        />
      </div>
      <SwitchField
        label="Pobierz też dni, które już są w bazie"
        description="Nowy raport zastąpi poprzedni."
        checked={again}
        onCheckedChange={setAgain}
      />
      <FormActions>
        <Button type="submit" loading={request.isPending}>
          Zleć pobranie
        </Button>
      </FormActions>
    </Form>
  )
}

import { useRef, useState, type ReactNode } from 'react'
import { CheckIcon, DownloadIcon, PrinterIcon } from 'lucide-react'
import { toast } from 'sonner'

import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Spinner } from '@/components/Spinner'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { useCanAny } from '@/features/auth/api'
import { countFormat, formatQuantity } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { differenceTone, signedMoney, signedQuantity } from '@/features/store-inventory/difference'
import { ApiError, downloadFile, printFile } from '@/lib/api'
import type { AnomalyBrand, AnomalyCheck, AnomalyEntry, AnomalyLine, AnomalyReport } from '@/lib/types'
import { cn } from '@/lib/utils'

import { ANOMALY_TYPES } from './anomaly-types'
import { anomalyPdfPath, useAnomalyReport, useCheckAnomaly } from './api'

/** Tyle artykułów marki zapisuje serwer w raporcie. */
const BRAND_LINES = 6

const checkTime = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'short', timeStyle: 'short' })

type Checking = {
  checks: Map<string, AnomalyCheck>
  /** Bez uprawnień do edycji widać tylko, co już sprawdzono. */
  toggle?: (key: string, checked: boolean) => void
}

/** Raport działu jak na wydruku: marki z brakami, marki z nadwyżkami i konkretne artykuły, wszystko z ITM8 i EAN. */
export function AnomalyReportView({
  storeId,
  sourceId,
  reportId,
}: {
  storeId: string
  sourceId: string
  reportId: string
}) {
  const report = useAnomalyReport(storeId, sourceId, reportId)
  const canEdit = useCanAny(['STOCKTAKE', 'INVENTORY_COUNT'], 'EDIT')
  const check = useCheckAnomaly(storeId, sourceId, reportId)

  if (report.isPending) return <LoadingPanel className="h-72 rounded-xl" />
  if (report.isError) {
    return (
      <FullPageMessage
        title="Nie udało się wczytać raportu"
        action={{ label: 'Spróbuj ponownie', onClick: () => report.refetch() }}
        inline
      />
    )
  }
  if (report.data.status === 'RUNNING') {
    return (
      <Card role="status" className="items-center gap-2 px-4 py-12 text-center">
        <Spinner className="size-6" />
        <p className="font-medium">Szukam anomalii</p>
        <p className="max-w-sm text-sm text-muted-foreground">
          Duży dział trwa około minuty. Możesz wyjść z tej strony, raport zapisze się sam.
        </p>
      </Card>
    )
  }
  if (!report.data.content) return null
  const checking: Checking = {
    checks: new Map(report.data.checks.map((item) => [item.key, item])),
    toggle: canEdit
      ? (key, checked) =>
          check.mutate(
            { key, checked },
            {
              onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Brak połączenia z serwerem'),
            },
          )
      : undefined,
  }
  return (
    <Report
      report={report.data.content}
      checking={checking}
      actions={<PrintButtons path={anomalyPdfPath(storeId, sourceId, reportId)} />}
    />
  )
}

function Report({ report, checking, actions }: { report: AnomalyReport; checking: Checking; actions: ReactNode }) {
  const root = useRef<HTMLDivElement>(null)
  const sections: { id: string; title: string; note?: string; keys: string[]; body: ReactNode }[] = [
    {
      id: 'braki',
      title: 'Marki z brakami',
      keys: report.shortBrands.map((brand) => brand.key),
      body: report.shortBrands.map((brand) => <Row key={brand.key} entry={brand} brand={brand} checking={checking} />),
    },
    {
      id: 'nadwyzki',
      title: 'Marki z nadwyżkami',
      keys: report.overBrands.map((brand) => brand.key),
      body: report.overBrands.map((brand) => <Row key={brand.key} entry={brand} brand={brand} checking={checking} />),
    },
    {
      id: 'artykuly',
      title: 'Konkretne artykuły',
      keys: report.articles.map((entry) => entry.key),
      body: report.articles.map((entry) => <Row key={entry.key} entry={entry} checking={checking} />),
    },
    {
      id: 'bez-opisu',
      title: 'Duże różnice bez opisu',
      keys: report.undescribed.map((entry) => entry.key),
      body: report.undescribed.map((entry) => <Row key={entry.key} entry={entry} checking={checking} />),
    },
    {
      id: 'podobne',
      title: 'Prawie ta sama nazwa na dwóch kodach',
      keys: report.lookAlikes.map((entry) => entry.key),
      body: report.lookAlikes.map((entry) => <Row key={entry.key} entry={entry} checking={checking} />),
    },
    {
      id: 'nieprzyjete',
      title: 'Sprzedawane, a nigdy nieprzyjęte',
      note: 'Poproś dostawcę o listę faktur.',
      keys: report.neverReceived.map((item) => item.key),
      body: report.neverReceived.map((item) => (
        <div
          key={item.key}
          className={cn(
            'flex flex-wrap items-center gap-x-8 gap-y-2 px-4 py-3',
            checking.checks.has(item.key) && 'bg-muted/60 text-muted-foreground',
          )}
        >
          <div className="w-full max-w-2xl">
            <Line line={item.line} />
          </div>
          <div className="flex min-w-0 flex-1 flex-wrap items-center justify-between gap-2">
            <span className="text-sm text-muted-foreground tabular-nums">Sprzedano {formatQuantity(item.sold)}</span>
            <CheckButton entryKey={item.key} checking={checking} />
          </div>
        </div>
      )),
    },
  ]
  const shown = sections.filter((section) => section.keys.length > 0)
  const keys = shown.flatMap((section) => section.keys)
  const done = keys.filter((key) => checking.checks.has(key)).length

  if (shown.length === 0) {
    return (
      <FullPageMessage
        title="Nie znaleziono anomalii"
        description="Różnice w tym dziale są pojedyncze i nie łączą się w marki ani dostawy."
        inline
      />
    )
  }
  return (
    <div ref={root} className="grid gap-6">
      <div className="grid gap-3">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <p className="max-w-4xl min-w-0 flex-1 basis-80 text-sm text-pretty">{report.summary}</p>
          <div className="flex gap-2">{actions}</div>
        </div>
        <p className="text-sm text-muted-foreground tabular-nums">
          Sprawdzone: {countFormat.format(done)} z {countFormat.format(keys.length)}. Kwoty policzył program, opisy
          napisała AI. Przyczyna to wniosek do sprawdzenia, nie dowód.
        </p>
        <nav aria-label="Części raportu" className="flex flex-wrap gap-1.5">
          {shown.map((section) => (
            <Button
              key={section.id}
              size="sm"
              variant="outline"
              onClick={() =>
                root.current?.querySelector(`[data-part="${section.id}"]`)?.scrollIntoView({ block: 'start' })
              }
            >
              {section.title}
              <span className="tabular-nums opacity-70">{countFormat.format(section.keys.length)}</span>
            </Button>
          ))}
        </nav>
      </div>
      {shown.map((section) => (
        <section key={section.id} data-part={section.id} className="grid scroll-mt-20 gap-2">
          <h4 className="font-semibold tracking-tight">{section.title}</h4>
          {section.note && <p className="text-sm text-muted-foreground">{section.note}</p>}
          <Card className="gap-0 divide-y overflow-hidden p-0">{section.body}</Card>
        </section>
      ))}
    </div>
  )
}

function Row({ entry, brand, checking }: { entry: AnomalyEntry; brand?: AnomalyBrand; checking: Checking }) {
  const type = ANOMALY_TYPES[entry.type]
  const checked = checking.checks.has(entry.key)
  return (
    <article
      className={cn(
        'grid gap-x-8 gap-y-3 px-4 py-4 lg:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]',
        checked && 'bg-muted/60 text-muted-foreground',
      )}
    >
      <div className="grid content-start justify-items-start gap-2">
        {brand && (
          <div className="flex w-full flex-wrap items-baseline gap-x-3">
            <h5 className="text-base font-semibold tracking-tight">{brand.name}</h5>
            <span className={cn('font-semibold tabular-nums', !checked && differenceTone(brand.value))}>
              {signedMoney(brand.value)} zł
            </span>
            <span className="text-sm text-muted-foreground tabular-nums">
              {countFormat.format(brand.count)} z {countFormat.format(brand.total)} artykułów
            </span>
          </div>
        )}
        <span className={cn('rounded-md px-2 py-0.5 text-sm font-medium', type.tone, checked && 'opacity-60')}>
          {type.label}
        </span>
        <p className="max-w-prose text-sm text-pretty">{entry.what}</p>
        <p className="max-w-prose text-sm font-medium text-pretty">{entry.check}</p>
        <CheckButton entryKey={entry.key} checking={checking} />
      </div>
      <div className="grid max-w-3xl content-start gap-2.5">
        {entry.lines.map((line) => (
          <Line key={line.itm8} line={line} muted={checked} />
        ))}
        {brand && entry.lines.length === BRAND_LINES && (
          <p className="text-xs text-muted-foreground">{BRAND_LINES} największych różnic marki</p>
        )}
      </div>
    </article>
  )
}

function Line({ line, muted = false }: { line: AnomalyLine; muted?: boolean }) {
  return (
    <div className="grid grid-cols-[minmax(0,1fr)_auto_auto] items-start gap-x-3 text-sm">
      <div className="min-w-0">
        <div className="flex items-start gap-1">
          <span className="min-w-0 break-words">{line.name}</span>
          <ArticleStatsButton article={line} className="-my-1 shrink-0" />
        </div>
        <p className="text-xs text-muted-foreground tabular-nums">
          ITM8 {line.itm8}
          {line.ean && <span className="max-sm:block"> EAN {line.ean}</span>}
          {!line.scanned && (
            <span className="font-medium text-amber-900 dark:text-amber-200"> niepoliczony, przyjęto 0</span>
          )}
        </p>
      </div>
      <span className="min-w-12 text-right tabular-nums">{signedQuantity(line.quantity)}</span>
      <span className={cn('min-w-24 text-right font-medium tabular-nums', !muted && differenceTone(line.value))}>
        {signedMoney(line.value)} zł
      </span>
    </div>
  )
}

function CheckButton({ entryKey, checking }: { entryKey: string; checking: Checking }) {
  const check = checking.checks.get(entryKey)
  const { toggle } = checking
  if (!check && !toggle) return null
  return (
    <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
      {toggle && (
        <Button
          size="sm"
          variant={check ? 'secondary' : 'outline'}
          aria-pressed={check !== undefined}
          onClick={() => toggle(entryKey, !check)}
        >
          {check && <CheckIcon />}
          {check ? 'Sprawdzone' : 'Oznacz jako sprawdzone'}
        </Button>
      )}
      {check && (
        <span className="text-xs text-muted-foreground tabular-nums">
          {!toggle && 'Sprawdzone: '}
          {[check.checkedBy, checkTime.format(new Date(check.checkedAt))].filter(Boolean).join(', ')}
        </span>
      )}
    </div>
  )
}

function PrintButtons({ path }: { path: string }) {
  const [pending, setPending] = useState<'print' | 'pdf' | null>(null)
  const run = async (action: 'print' | 'pdf') => {
    setPending(action)
    try {
      if (action === 'print') await printFile(path)
      else await downloadFile(path, 'anomalie-inwentaryzacji.pdf')
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować wydruku')
    } finally {
      setPending(null)
    }
  }
  return (
    <>
      <Button variant="outline" disabled={pending !== null} loading={pending === 'pdf'} onClick={() => run('pdf')}>
        <DownloadIcon />
        PDF
      </Button>
      <Button disabled={pending !== null} loading={pending === 'print'} onClick={() => run('print')}>
        <PrinterIcon />
        Drukuj
      </Button>
    </>
  )
}

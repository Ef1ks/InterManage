import { type FormEvent, Fragment, type ReactNode, useMemo, useState } from 'react'
import { FilterGroup } from '@/features/sales/report-parts'
import { ChevronDownIcon, SheetIcon, TriangleAlertIcon } from 'lucide-react'
import { Link, useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { FormNote, SegmentedField, SwitchField, TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import {
  bonNumber,
  documentPaths,
  formatDocumentDate,
  formatMoney,
  formatPercent,
  formatPrice,
  formatQuantity,
} from '@/features/documents/format'
import { useCan } from '@/features/auth/api'
import { useInsertIntoDataEntry } from '@/features/data-entry/InsertIntoDataEntry'
import { dataEntryDeliveryPath, OpenDeliveryInDataEntry } from '@/features/data-entry/OpenDeliveryInDataEntry'
import { InvoicePrintButton } from '@/features/ksef/InvoicePrintButton'
import { emptyRow, withScannedProduct } from '@/features/data-entry/rows'
import { useLowMarginBon, useLowMargins, useSetLowMarginGaps } from '@/features/sales/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { MoneyPill } from '@/features/sales/price-review'
import { ReportExclusions } from '@/features/sales/ReportExclusions'
import { ReviewedReportPage } from '@/features/sales/ReviewedReportPage'
import { storeSettingsPaths } from '@/features/store-settings/paths'
import type {
  DeliveryAnomaly,
  DeliveryReviewLine,
  LowMarginDelivery,
  LowMarginDeviation,
  LowMarginPromotion,
} from '@/lib/types'
import { ApiError } from '@/lib/api'
import { cn } from '@/lib/utils'

const PROMOTION_LABELS: Record<LowMarginPromotion, string> = {
  LIST: 'z listy promocji',
  TILL: 'z plików kasy',
  LEAFLET: 'z gazetki',
  SALES: 'rozpoznana ze sprzedaży',
}

/** Okresy raportu; krótsze niż 30 dni zawęża przeglądarka, dłuższe pobiera serwer. */
const PERIODS = [
  { value: '7', label: '7 dni' },
  { value: '14', label: '14 dni' },
  { value: '30', label: '30 dni' },
  { value: '60', label: '60 dni' },
  { value: '90', label: '90 dni' },
  { value: '180', label: 'pół roku' },
  { value: '365', label: 'rok' },
]

/**
 * Rodzaje anomalii: nazwa, kolor plakietki (mocne odcienie, czytelne w obu motywach) i licznik przyjęcia. Kolejność
 * jest kolejnością plakietek i filtra.
 */
const ANOMALIES: {
  kind: DeliveryAnomaly
  label: string
  short: string
  param: string
  style: string
  /** Kropka rodzaju w nagłówku przyjęcia (ten sam kolor co plakietka). */
  dot: string
  count: (delivery: LowMarginDelivery) => number
}[] = [
  {
    kind: 'LOW_MARGIN',
    label: 'Za niska marża',
    short: 'za niska marża',
    param: 'niska-marza',
    style: 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100',
    dot: 'bg-red-500',
    count: (delivery) => delivery.lowMarginCount,
  },
  {
    kind: 'OVERPAID',
    label: 'Drożej niż wcześniej',
    short: 'drożej niż wcześniej',
    param: 'drozej',
    style: 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
    dot: 'bg-amber-500',
    count: (delivery) => delivery.overpaidCount,
  },
  {
    kind: 'OUTSIDE_BASE',
    label: 'Poza bazą',
    short: 'poza bazą',
    param: 'poza-baza',
    style: 'bg-violet-200 text-violet-950 dark:bg-violet-900/70 dark:text-violet-100',
    dot: 'bg-violet-500',
    count: (delivery) => delivery.outsideBaseCount,
  },
  {
    kind: 'HIGH_MARGIN',
    label: 'Za wysoka marża',
    short: 'za wysoka marża',
    param: 'wysoka-marza',
    style: 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100',
    dot: 'bg-sky-500',
    count: (delivery) => delivery.highMarginCount,
  },
]
const ANOMALY_BY_KIND = Object.fromEntries(ANOMALIES.map((anomaly) => [anomaly.kind, anomaly])) as Record<
  DeliveryAnomaly,
  (typeof ANOMALIES)[number]
>

const ANOMALY_PARAM = 'anomalia'
const ALL_ANOMALIES = 'wszystkie'

const DEVIATION_STYLES: Record<LowMarginDeviation, string> = {
  LOW: ANOMALY_BY_KIND.LOW_MARGIN.style,
  HIGH: ANOMALY_BY_KIND.HIGH_MARGIN.style,
}

const pill = 'inline-flex items-center rounded-md px-1.5 py-0.5 text-xs font-medium whitespace-nowrap'

/**
 * Weryfikacja przyjęć: przyjęcia z wybranego okresu z anomaliami, każde z całym bonem. Anomalie liczą się tą samą
 * logiką co osobne raporty: marża z aktualnej ceny na kasie poza normą wobec wymaganej, zakup drożej niż
 * w poprzednich dostawach i artykuł z cadencier kupiony poza bazą. Nagłówek przyjęcia pokazuje liczbę anomalii
 * każdego rodzaju, rozwinięty bon ma je na górze.
 */
export function LowMarginReport({ storeId }: { storeId: string }) {
  const [params, setParams] = useSearchParams()
  const period = PERIODS.find((option) => option.value === params.get('okres'))?.value ?? '30'
  const anomaly = ANOMALIES.find((option) => option.param === params.get(ANOMALY_PARAM)) ?? null
  const raw = useLowMargins(storeId, Math.max(30, Number(period)))
  const data = useMemo(() => {
    if (!raw.data || !anomaly) return raw.data
    return { ...raw.data, deliveries: raw.data.deliveries.filter((delivery) => anomaly.count(delivery) > 0) }
  }, [raw.data, anomaly])
  const query = { ...raw, data } as typeof raw

  return (
    <ReviewedReportPage
      storeId={storeId}
      report="LOW_MARGIN"
      query={query}
      title="Weryfikacja przyjęć"
      actions={
        <ReportExclusions
          storeId={storeId}
          report="LOW_MARGIN"
          description="Artykuły z tych nomenklatur i od tych dostawców zostają na bonie, ale nie są anomalią żadnego rodzaju. Listy obowiązują w całym sklepie."
        >
          {raw.data && (
            <GapSettings
              key={`${raw.data.lowGap}:${raw.data.highGap}`}
              storeId={storeId}
              lowGap={raw.data.lowGap}
              highGap={raw.data.highGap}
            />
          )}
        </ReportExclusions>
      }
      notice={
        raw.data?.marginsConfigured === false && (
          <p className="flex items-start gap-2 text-amber-700 dark:text-amber-400">
            <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
            <span>
              Sklep nie ma ustawionej marży wymaganej, więc raport nie ocenia marż. Ustawisz ją w{' '}
              <Link to={storeSettingsPaths.margins} className="underline underline-offset-4">
                Ustawieniach sklepu
              </Link>
              .
            </span>
          </p>
        )
      }
      periods={PERIODS}
      filterParams={[ANOMALY_PARAM]}
      filters={
        <FilterGroup legend="Anomalia">
          <SegmentedField
            label="Anomalia"
            size="field"
            options={[
              { value: ALL_ANOMALIES, label: 'Wszystkie' },
              ...ANOMALIES.map((option) => ({ value: option.param, label: option.label })),
            ]}
            value={anomaly?.param ?? ALL_ANOMALIES}
            onChange={(next) =>
              setParams(
                (current) => {
                  const updated = new URLSearchParams(current)
                  if (next === ALL_ANOMALIES) updated.delete(ANOMALY_PARAM)
                  else updated.set(ANOMALY_PARAM, next)
                  return updated
                },
                { replace: true },
              )
            }
          />
        </FilterGroup>
      }
      linesLabel="artykuły"
      excessLabel="możliwa strata"
      emptyDeliveryText="W tym przyjęciu nie ma już anomalii."
      nothingFoundText="W wybranym okresie żadne przyjęcie nie ma anomalii."
      renderLines={(delivery) => <LinesTable storeId={storeId} delivery={delivery} />}
      countsExcess={(line) => line.anomalies.length > 0}
      lineExcess={(line) => line.lossValue}
      renderPills={(delivery) => <DeliveryPills delivery={delivery} />}
      renderDataEntry={(delivery) => <DataEntryMenu storeId={storeId} delivery={delivery} />}
    />
  )
}

/**
 * Nagłówek przyjęcia: rodzaje anomalii w jednej spokojnej grupie (kolorowa kropka, liczba, nazwa), bo przy kilku
 * rodzajach osobne kolorowe plakietki i suma przed nimi tworzyły pstrokaty ciąg. Artykuł z dwiema anomaliami liczy
 * się w obu rodzajach; ile artykułów ma anomalię, mówi przełącznik „Tylko anomalie” po rozwinięciu.
 */
function DeliveryPills({ delivery }: { delivery: LowMarginDelivery }) {
  const kinds = ANOMALIES.filter((anomaly) => anomaly.count(delivery) > 0)
  // Dwie kolumny obok siebie: po lewej lista anomalii (rodzaj pod rodzajem), po prawej bon i możliwa strata.
  return (
    <span className="flex w-full flex-wrap items-start gap-x-6 gap-y-2 md:justify-end">
      {kinds.length > 0 && (
        <span className="grid gap-0.5 text-left">
          {kinds.map((anomaly) => (
            <span key={anomaly.kind} className="inline-flex items-center gap-1.5 whitespace-nowrap">
              <span aria-hidden className={cn('size-2 rounded-full', anomaly.dot)} />
              <span className="min-w-4 text-right font-semibold">{anomaly.count(delivery)}</span>
              {anomaly.short}
            </span>
          ))}
        </span>
      )}
      <span className="grid justify-items-start gap-1 md:justify-items-end md:border-l md:pl-6">
        <MoneyPill
          label="bon"
          value={`${delivery.lineCount} art. · ${formatMoney(delivery.linesPurchaseValue)} zł`}
          tone="neutral"
        />
        {delivery.excessValue > 0 && (
          <MoneyPill label="możliwa strata" value={`${formatMoney(delivery.excessValue)} zł`} tone="loss" />
        )}
      </span>
    </span>
  )
}

/** Progi marży sklepu: o ile punktów procentowych marża może odbiegać od wymaganej. */
function GapSettings({ storeId, lowGap, highGap }: { storeId: string; lowGap: number; highGap: number }) {
  const canEdit = useCan('REPORT_RECEIPTS', 'EDIT')
  const save = useSetLowMarginGaps(storeId)
  const [low, setLow] = useState(String(lowGap).replace('.', ','))
  const [high, setHigh] = useState(String(highGap).replace('.', ','))
  if (!canEdit) {
    return (
      <FormNote>
        Za niska marża: o {formatPercent(lowGap).replace('%', '')} pkt i więcej poniżej wymaganej, za wysoka: o{' '}
        {formatPercent(highGap).replace('%', '')} pkt i więcej powyżej.
      </FormNote>
    )
  }
  const parse = (text: string) => Number(text.replace(',', '.').trim())
  const lowValue = parse(low)
  const highValue = parse(high)
  const valid = (value: number, text: string) =>
    text.trim() !== '' && Number.isFinite(value) && value >= 0 && value <= 100
  const changed = lowValue !== lowGap || highValue !== highGap
  const submit = (event: FormEvent) => {
    event.preventDefault()
    save.mutate(
      { lowGap: lowValue, highGap: highValue },
      {
        onSuccess: () => toast.success('Zapisano progi marży'),
        onError: (failure) =>
          toast.error(failure instanceof ApiError ? failure.message : 'Nie udało się zapisać progów marży'),
      },
    )
  }
  return (
    <form onSubmit={submit} className="grid gap-3">
      <p className="text-sm font-medium">Progi marży (punkty procentowe od marży wymaganej)</p>
      <div className="grid gap-3 sm:grid-cols-2">
        <TextField
          label="Za niska: o ile niżej"
          inputMode="decimal"
          value={low}
          onChange={(event) => setLow(event.target.value)}
          error={valid(lowValue, low) ? undefined : 'Od 0 do 100'}
          hint="np. 5: przy wymaganych 30% od 25% w dół"
        />
        <TextField
          label="Za wysoka: o ile wyżej"
          inputMode="decimal"
          value={high}
          onChange={(event) => setHigh(event.target.value)}
          error={valid(highValue, high) ? undefined : 'Od 0 do 100'}
          hint="np. 10: przy wymaganych 30% od 40% w górę"
        />
      </div>
      <div className="flex justify-end">
        <Button
          type="submit"
          loading={save.isPending}
          disabled={!changed || !valid(lowValue, low) || !valid(highValue, high)}
        >
          Zapisz progi
        </Button>
      </div>
    </form>
  )
}

/** Piętro promocji w komórkach ceny sprzedaży i marży: ten sam odstęp i wyrównanie, więc obie plakietki stoją w linii. */
const PROMO_ROW = 'mt-1 ml-auto flex w-fit'

/** Dopisek pod wartością; gdy nie ma treści, a sąsiednia komórka ma, zajmuje tę samą wysokość. */
function SubLine({ show, children }: { show: boolean; children: ReactNode }) {
  if (!show) return null
  return <span className="block min-h-4 text-xs leading-4 text-muted-foreground">{children}</span>
}

/**
 * Cena zakupu wobec cadencier, pod ceną zakupu: zielono, gdy dostawca sprzedał taniej niż baza, czerwono, gdy drożej
 * (wtedy sklep traci na zakupie poza bazą). Procent w podpowiedzi, żeby napis nie zawijał się w wąskiej kolumnie.
 */
function CadencierComparison({ purchasePrice, cadencierPrice }: { purchasePrice: number; cadencierPrice: number }) {
  const difference = purchasePrice - cadencierPrice
  if (Math.abs(difference) < 0.005) {
    return <span className="mt-1 block text-xs text-muted-foreground">jak w cadencier</span>
  }
  const percent = cadencierPrice > 0 ? Math.abs(Math.round((difference / cadencierPrice) * 1000) / 10) : null
  return (
    <span
      className={cn(
        pill,
        'mt-1 ml-auto flex w-fit',
        difference > 0
          ? 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100'
          : 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
      )}
      title={`Cadencier: ${formatPrice(cadencierPrice)} zł${percent != null ? `, różnica ${formatPercent(percent)}` : ''}`}
    >
      o {formatPrice(Math.abs(difference))} zł {difference > 0 ? 'drożej' : 'taniej'} niż cadencier
    </span>
  )
}

/** Dzień RRRR-MM-DD jako DD.MM. */
const formatDay = (day: string) => `${day.slice(8, 10)}.${day.slice(5, 7)}`

/**
 * Jeden przycisk „Do wprowadzania danych” z wyborem: cały bon (otwiera przyjęcie z fakturą KSeF, jak w innych
 * raportach) albo same artykuły z anomalią (dane z kartoteki jak po wpisaniu EAN-u, ilość i cena zakupu z przyjęcia
 * po korektach), żeby poprawić ceny przez „Zmień ceny”. Wcześniej były to dwa przyciski o prawie tej samej nazwie.
 */
function DataEntryMenu({ storeId, delivery }: { storeId: string; delivery: LowMarginDelivery }) {
  const canEnterData = useCan('DATA_ENTRY')
  const lines = delivery.lines.filter((line) => line.ean && line.anomalies.length > 0)
  const insert = useInsertIntoDataEntry({
    storeId,
    eans: lines.map((line) => line.ean!),
    buildRows: (byEan) =>
      lines.map((line) => ({
        ...withScannedProduct({ ...emptyRow(), ean: line.ean! }, byEan.get(line.ean!.replace(/^0+/, '')) ?? null),
        quantity: line.quantity,
        unitNet: line.purchasePrice,
      })),
    successTitle: `Bon ${bonNumber(delivery.number)} w tabeli`,
    successDescription: (count) =>
      `Artykuły: ${count}. Popraw ceny sprzedaży, wskaż dostawcę i kliknij „Zmień ceny”, żeby wystawić plik.`,
    askDescription: 'Zastąpić je artykułami z tego przyjęcia czy dopisać je na końcu?',
  })
  if (!canEnterData) return null
  if (!insert.available) return <OpenDeliveryInDataEntry documentId={delivery.id} size="default" />
  return (
    <>
      <DropdownMenu>
        <DropdownMenuTrigger render={<Button variant="outline" loading={insert.inserting} />}>
          <SheetIcon />
          Do wprowadzania danych
          <ChevronDownIcon className="text-muted-foreground" />
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end" className="w-80">
          <DropdownMenuItem
            render={<Link to={dataEntryDeliveryPath(delivery.id)} />}
            className="flex-col items-start gap-0"
          >
            <span className="font-medium">Cały bon</span>
            <span className="text-xs text-muted-foreground">
              Faktura do zmiany cen i korekty, a bez faktury wszystkie artykuły bonu
            </span>
          </DropdownMenuItem>
          <DropdownMenuItem onClick={insert.start} className="flex-col items-start gap-0">
            <span className="font-medium">Artykuły z anomalią ({lines.length})</span>
            <span className="text-xs text-muted-foreground">Tylko te do poprawienia ceny, z ilością i ceną zakupu</span>
          </DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenu>
      {insert.dialog}
    </>
  )
}

/** Kolumny tabeli z kolumną straty i bez niej (gdy żaden artykuł bonu nie ma straty ani nadwyżki). */
const columnCount = (showLoss: boolean) => (showLoss ? 8 : 7)

/** Nagłówek kolumny: krótka nazwa, a co dokładnie pokazuje, w podpowiedzi. */
function Head({ title, className, children }: { title: string; className?: string; children: ReactNode }) {
  return (
    <TableHead className={cn('text-right', className)}>
      <span
        title={title}
        className="cursor-help underline decoration-muted-foreground/40 decoration-dotted underline-offset-4"
      >
        {children}
      </span>
    </TableHead>
  )
}

function LinesTable({ storeId, delivery }: { storeId: string; delivery: LowMarginDelivery }) {
  const canSeeInvoices = useCan('SALES', 'VIEW')
  const [onlyAnomalies, setOnlyAnomalies] = useState(false)
  const flagged = delivery.lines
  // Reszta bonu przychodzi dopiero po rozwinięciu przyjęcia (i tylko, gdy ktoś chce ją zobaczyć).
  const bon = useLowMarginBon(storeId, delivery.id)
  const flaggedItm8s = new Set(flagged.map((line) => line.itm8))
  const normal = (bon.data ?? [])
    .filter((line) => !flaggedItm8s.has(line.itm8))
    .sort((a, b) => (a.name ?? '').localeCompare(b.name ?? '', 'pl'))
  const normalCount = Math.max(0, delivery.lineCount - flagged.length)
  // Artykuły w normie nie mają straty, więc o kolumnie decydują same anomalie.
  const showLoss = flagged.some((line) => line.lossValue > 0 || (line.deviation === 'HIGH' && line.excessValue != null))
  const columns = columnCount(showLoss)
  return (
    <div className="grid gap-2">
      <div className="flex flex-wrap items-center justify-end gap-2">
        <SwitchField
          label={`Tylko anomalie (${flagged.length} z ${delivery.lineCount})`}
          checked={onlyAnomalies}
          onCheckedChange={setOnlyAnomalies}
          className="mr-auto w-auto border-0 bg-transparent px-0 py-1 hover:bg-transparent dark:bg-transparent dark:hover:bg-transparent"
        />
        {canSeeInvoices &&
          delivery.ksefInvoices.map((invoice) => (
            <InvoicePrintButton
              key={invoice.id}
              storeId={storeId}
              invoiceId={invoice.id}
              invoiceNumber={invoice.invoiceNumber}
              label={`${invoice.correction ? 'Korekta' : 'Faktura'} ${invoice.invoiceNumber}`}
            />
          ))}
      </div>
      <div className="overflow-x-auto rounded-lg border bg-background shadow-xs">
        <Table className="tabular-nums">
          <TableHeader className="bg-muted/60">
            <TableRow className="hover:bg-transparent">
              <TableHead className="pl-4">Artykuł</TableHead>
              <TableHead className="text-right">Ilość</TableHead>
              <Head title="Cena zakupu netto z przyjęcia, po korektach">Zakup netto</Head>
              <Head title="Aktualna cena sprzedaży brutto na kasie">Sprzedaż brutto</Head>
              <Head title="Marża z aktualnej ceny na kasie, liczona od sprzedaży brutto, obok wymagana">Marża</Head>
              <Head title="Najniższa cena zakupu netto w poprzednich dostawach">Wcześniej</Head>
              <Head
                title="Aktualna cena zakupu netto z cadencier (artykuł kupiony poza bazą)"
                className={cn(!showLoss && 'pr-4')}
              >
                Cadencier
              </Head>
              {showLoss && (
                <Head
                  title="Możliwa strata: brakująca marża, nadpłata albo różnica wobec bazy; na niebiesko marża ponad wymaganą"
                  className="pr-4"
                >
                  Możliwa strata
                </Head>
              )}
            </TableRow>
          </TableHeader>
          <TableBody>
            {flagged.map((line) => (
              <LineRow key={line.itm8} line={line} showLoss={showLoss} />
            ))}
            {!onlyAnomalies && normalCount > 0 && (
              <Fragment>
                <TableRow className="hover:bg-transparent">
                  <TableCell
                    colSpan={columns}
                    className="bg-muted/40 py-1.5 pl-4 text-xs font-medium text-muted-foreground"
                  >
                    W normie · {normalCount}
                  </TableCell>
                </TableRow>
                {bon.isError ? (
                  <TableRow className="hover:bg-transparent">
                    <TableCell colSpan={columns} className="py-3 pl-4 text-sm text-muted-foreground">
                      Nie udało się pobrać reszty bonu.{' '}
                      <Button variant="link" size="sm" className="h-auto p-0" onClick={() => bon.refetch()}>
                        Spróbuj ponownie
                      </Button>
                    </TableCell>
                  </TableRow>
                ) : !bon.data ? (
                  Array.from({ length: Math.min(normalCount, 3) }, (_, index) => (
                    <TableRow key={index} aria-hidden className="hover:bg-transparent">
                      <TableCell colSpan={columns} className="py-3 pl-4">
                        <div className="h-4 w-1/3 loading-shimmer rounded" />
                      </TableCell>
                    </TableRow>
                  ))
                ) : (
                  normal.map((line) => <LineRow key={line.itm8} line={line} showLoss={showLoss} />)
                )}
              </Fragment>
            )}
          </TableBody>
        </Table>
      </div>
    </div>
  )
}

function LineRow({ line, showLoss }: { line: DeliveryReviewLine; showLoss: boolean }) {
  const flagged = line.anomalies.length > 0
  const overpaid = line.overpaid
  const base = line.outsideBase
  const pzPriceDiffers = line.documentSalePrice != null && line.documentSalePrice !== line.salePrice
  // Cena sprzedaży i marża mają te same piętra (wartość, dopisek, promocja), żeby „teraz w promocji” stało w jednym
  // wierszu z marżą w promocji: dopisek pod jedną z nich dostaje pusty odpowiednik pod drugą.
  const subLine = line.promotion != null || pzPriceDiffers || line.requiredMargin != null
  return (
    <TableRow className={cn(!flagged && 'text-muted-foreground')}>
      <TableCell className="max-w-96 min-w-72 pl-4 whitespace-normal">
        <p className={cn('font-medium', !flagged && 'font-normal')}>
          {line.name ?? 'Bez nazwy'}
          {line.corrected && (
            <span className="ml-1 text-muted-foreground" title="Po korekcie">
              *
            </span>
          )}
          <ArticleStatsButton article={line} className="ml-1" />
        </p>
        <p className="text-xs text-muted-foreground">
          {[line.brand, line.ean && `EAN ${line.ean}`, `ITM8 ${line.itm8}`].filter(Boolean).join(' · ')}
        </p>
        {/* Marżę i „drożej niż wcześniej” widać w ich kolumnach (kolor, plakietka przy cenie zakupu); sama cena
            w kolumnie Cadencier nie mówi, że to zakup poza bazą, więc ten rodzaj zostaje przy nazwie. */}
        {line.anomalies.includes('OUTSIDE_BASE') && (
          <p className="mt-1">
            <span className={cn(pill, ANOMALY_BY_KIND.OUTSIDE_BASE.style)}>{ANOMALY_BY_KIND.OUTSIDE_BASE.short}</span>
          </p>
        )}
      </TableCell>
      <TableCell className="text-right">{formatQuantity(line.quantity)}</TableCell>
      <TableCell className="text-right whitespace-normal">
        <span className={cn(flagged && 'font-medium')}>{formatPrice(line.purchasePrice)}</span>
        {/* Porównania stoją przy cenie zakupu, bo to ona jest „drożej” albo „taniej”; pod ceną z cadencier albo
            z poprzednich dostaw ten sam napis czytał się jak opis tamtej ceny. */}
        {overpaid && (
          <span
            className={cn(pill, 'mt-1 ml-auto flex w-fit', ANOMALY_BY_KIND.OVERPAID.style)}
            title={`Najniższa cena w poprzednich dostawach: ${formatPrice(overpaid.referencePrice)} zł`}
          >
            o {formatPercent(overpaid.overpaidPercent)} drożej niż wcześniej
          </span>
        )}
        {base?.cadencierPurchasePrice != null && (
          <CadencierComparison purchasePrice={line.purchasePrice} cadencierPrice={base.cadencierPurchasePrice} />
        )}
      </TableCell>
      <TableCell className="text-right whitespace-normal">
        {line.salePrice == null ? '–' : formatPrice(line.salePrice)}
        <SubLine show={subLine}>
          {line.promotion ? (
            <span
              className="text-orange-700 dark:text-orange-300"
              title={`Na przyjęciu cena promocyjna (promocja ${PROMOTION_LABELS[line.promotion]})`}
            >
              na PZ w promocji {formatPrice(line.documentSalePrice)}
            </span>
          ) : (
            pzPriceDiffers && (
              <span title="Cena sprzedaży z przyjęcia PZ">na PZ {formatPrice(line.documentSalePrice)}</span>
            )
          )}
        </SubLine>
        {line.currentPromoPrice != null && (
          <span
            className={cn(pill, PROMO_ROW, 'bg-orange-200 text-orange-950 dark:bg-orange-900/70 dark:text-orange-100')}
            title="Artykuł jest teraz w promocji; ocena marży liczy się z ceny zwykłej"
          >
            teraz w promocji {formatPrice(line.currentPromoPrice)}
            {line.currentPromoTo && ` do ${formatDay(line.currentPromoTo)}`}
          </span>
        )}
      </TableCell>
      <TableCell className="text-right whitespace-normal">
        {line.marginPercent == null ? (
          '–'
        ) : (
          <span
            className={cn(
              'rounded-md px-1.5 py-0.5',
              line.deviation && ['font-medium', DEVIATION_STYLES[line.deviation]],
            )}
            title={
              line.deviation === 'LOW' ? 'Za niska marża' : line.deviation === 'HIGH' ? 'Za wysoka marża' : undefined
            }
          >
            {formatPercent(line.marginPercent)}
          </span>
        )}
        <SubLine show={subLine}>
          {line.requiredMargin != null && (
            <>
              wym. {formatPercent(line.requiredMargin)}
              {line.deviation === 'LOW' && line.targetPurchasePrice != null && (
                <> · zakup do {formatPrice(line.targetPurchasePrice)}</>
              )}
            </>
          )}
        </SubLine>
        {line.currentPromoMargin != null ? (
          <span
            className={cn(
              pill,
              PROMO_ROW,
              line.requiredMargin != null && line.currentPromoMargin < line.requiredMargin
                ? 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100'
                : 'bg-orange-200 text-orange-950 dark:bg-orange-900/70 dark:text-orange-100',
            )}
            title={`Marża na cenie promocyjnej ${formatPrice(line.currentPromoPrice)} z tej samej ceny zakupu`}
          >
            w promocji {formatPercent(line.currentPromoMargin)}
          </span>
        ) : (
          line.currentPromoPrice != null && (
            <span aria-hidden className={cn(pill, PROMO_ROW, 'invisible')}>
              –
            </span>
          )
        )}
      </TableCell>
      <TableCell className="text-right whitespace-normal">
        {overpaid ? (
          <>
            <span className="font-medium">{formatPrice(overpaid.referencePrice)}</span>
            {overpaid.references.length > 0 && (
              <span
                className="block text-xs text-muted-foreground"
                title={overpaid.references
                  .map(
                    (reference) =>
                      `${formatDocumentDate(reference.documentDate)} bon ${bonNumber(reference.documentNumber)}: ${formatPrice(reference.purchasePrice)} zł (${reference.supplierName ?? reference.supplierCode ?? 'dostawca nieznany'})`,
                  )
                  .join('\n')}
              >
                <Link
                  to={documentPaths.document('PZ', overpaid.references[0].documentId)}
                  className="underline-offset-4 hover:underline"
                >
                  bon {bonNumber(overpaid.references[0].documentNumber)}
                </Link>
                {overpaid.references.length > 1 && ` +${overpaid.references.length - 1}`}
              </span>
            )}
          </>
        ) : (
          '–'
        )}
      </TableCell>
      <TableCell className={cn('text-right whitespace-normal', !showLoss && 'pr-4')}>
        {base ? (
          <>
            {base.cadencierPurchasePrice != null ? (
              <span className="block font-medium">{formatPrice(base.cadencierPurchasePrice)}</span>
            ) : (
              <span className="text-xs text-muted-foreground">brak ceny</span>
            )}
            {base.incidentDate && (
              <span
                className="block text-xs text-muted-foreground"
                title={[base.incidentReason, base.incidentComment].filter(Boolean).join(' · ') || undefined}
              >
                po incydencie {formatDay(base.incidentDate)}
              </span>
            )}
          </>
        ) : (
          '–'
        )}
      </TableCell>
      {showLoss && (
        <TableCell className="pr-4 text-right whitespace-nowrap">
          {line.lossValue > 0 ? (
            <span className="font-semibold text-red-700 dark:text-red-300">−{formatMoney(line.lossValue)} zł</span>
          ) : line.deviation === 'HIGH' && line.excessValue != null ? (
            <span className="text-sky-700 dark:text-sky-300" title="Marża ponad wymaganą">
              +{formatMoney(line.excessValue)} zł
            </span>
          ) : (
            '–'
          )}
        </TableCell>
      )}
    </TableRow>
  )
}

import { type ReactNode, useMemo } from 'react'
import {
  CalendarDaysIcon,
  ChevronRightIcon,
  SparklesIcon,
  TrendingDownIcon,
  TrendingUpIcon,
  TriangleAlertIcon,
} from 'lucide-react'

import { SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { ArticleLinkButton, ReportArticleLinks } from '@/features/article-links/ReportArticleLinks'
import { formatMoney, formatQuantity } from '@/features/documents/format'
import { useSalesReportsOverview } from '@/features/sales/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import {
  type DepartmentGrowthReport as Report,
  type GrowthArticle,
  type GrowthArticleStore,
  type GrowthCauseKind,
  type GrowthDepartment,
  type GrowthNote,
  type GrowthStore,
  type StoreDepartment,
  useDepartmentGrowth,
  useGrowthNotes,
} from '@/features/sales/department-growth-api'
import {
  COMPARE_LABELS,
  type CompareMode,
  comparePeriods,
  compareModes,
  formatRange,
  PERIOD_MODES,
  type Periods,
} from '@/features/sales/periods'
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
import {
  lastCompleteDay,
  MODE_PARAMS,
  PeriodPicker,
  useReportParams,
  useReportPeriod,
} from '@/features/sales/report-period'
import { cn } from '@/lib/utils'

const CAUSES: Record<GrowthCauseKind, { label: string; hint: string }> = {
  NEW_ARTICLES: { label: 'Nowe artykuły', hint: 'Nie sprzedawały się w okresie porównania' },
  LOST_ARTICLES: { label: 'Artykuły, które zniknęły', hint: 'Sprzedawały się w okresie porównania, teraz wcale' },
  PROMOTION: { label: 'Promocje', hint: 'Sprzedaż w dniach promocji i gazetki' },
  STOCK_GAPS: { label: 'Braki towaru', hint: 'Artykuł schodził regularnie, a potem miał przerwę w sprzedaży' },
  PRICE: { label: 'Cena', hint: 'Zmiana średniej ceny poza promocją' },
  DEMAND: { label: 'Popyt', hint: 'Reszta: więcej albo mniej sztuk poza promocją' },
}

/** Kwota na plus przy brakach znaczy, że to w okresie porównania towaru brakowało częściej. */
const causeLabel = (kind: GrowthCauseKind, value: number) =>
  kind === 'STOCK_GAPS' && value > 0 ? 'Mniej braków towaru' : CAUSES[kind].label

const VERDICTS: Record<StoreDepartment['verdict'], string> = {
  SAME: 'tak samo',
  OPPOSITE: 'odwrotnie',
  NORMAL: 'jak cały sklep',
  NO_DATA: 'brak danych',
}

const CONFIDENCE: Record<GrowthNote['confidence'], { label: string; className: string }> = {
  HIGH: {
    label: 'Pewne',
    className: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-500/30 dark:text-emerald-100',
  },
  MEDIUM: {
    label: 'Prawdopodobne',
    className: 'bg-amber-200 text-amber-950 dark:bg-amber-500/30 dark:text-amber-100',
  },
  LOW: { label: 'Do sprawdzenia', className: 'bg-muted text-muted-foreground' },
}

const GOOD = 'text-emerald-700 dark:text-emerald-400'
const BAD = 'text-red-700 dark:text-red-400'
const tone = (value: number | null | undefined) => (!value ? undefined : value > 0 ? GOOD : BAD)

const oneDigit = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 1 })
const whole = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 0, useGrouping: 'always' })
const signed = (value: number, text: string) => (value > 0 ? `+${text}` : text)
const growthLabel = (value: number | null | undefined) =>
  value == null ? 'nowe' : signed(value, `${oneDigit.format(value)}%`)
const pointsLabel = (value: number) => signed(value, `${oneDigit.format(value)} p.p.`)
const zl = (value: number | null | undefined) => (value == null ? '–' : `${whole.format(value)} zł`)
const signedZl = (value: number) => signed(Math.round(value), zl(value))
const departmentName = (department: GrowthDepartment) => department.name ?? `Dział ${department.code}`
const itm8Label = (itm8: string) => itm8.replace(/^0+/, '')
const apart = (department: GrowthDepartment) => department.status === 'ABOVE' || department.status === 'BELOW'

const COMPARES: { value: CompareMode; param: string | null }[] = [
  { value: 'year', param: null },
  { value: 'previous', param: 'poprzedni' },
]

/**
 * Działy na tle sklepu: wzrost sklepu to średnia, więc raport wyłapuje działy, które od niej wyraźnie odstają, i mówi
 * dlaczego. Przyczyny w zł liczy serwer, AI składa je w odpowiedź: co się stało, jak jest w innych sklepach, co zrobić.
 */
export function DepartmentGrowthReport({ storeId }: { storeId: string }) {
  const overview = useSalesReportsOverview(storeId)
  const { params, update } = useReportParams()
  const lastDate = lastCompleteDay(overview.data?.lastSaleDate)
  const period = useReportPeriod({ params, lastDate, defaultMode: 'month', customDays: 28 })
  const { mode, anchor, custom, customError } = period
  const compare = COMPARES.find((option) => option.param === params.get('porownaj'))?.value ?? 'year'
  const periods = comparePeriods(mode, anchor, custom, lastDate, compare, custom)
  const report = useDepartmentGrowth(storeId, periods, overview.data != null && !customError)
  const comparedTo = COMPARE_LABELS[compare].inline

  return (
    <>
      <ReportHeader title="Działy na tle sklepu">
        Wzrost sklepu to średnia. Raport pokazuje działy, które odstają od niej o co najmniej 10 punktów procentowych,
        liczy, skąd wzięła się różnica, i sprawdza ten sam dział w innych sklepach. Po rozwinięciu działu AI opisuje
        przyczynę i podpowiada, co wprowadzić albo naprawić.
      </ReportHeader>

      <ReportFilters
        hint={
          customError ? null : (
            <span className="tabular-nums">
              <span className="font-medium text-foreground">{formatRange(periods.current)}</span> wobec{' '}
              {formatRange(periods.previous)}
            </span>
          )
        }
      >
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
            <PeriodPicker period={period} update={update} />
          </FilterGroup>
          <FilterGroup legend="Porównaj z">
            <SegmentedField
              label="Porównaj z"
              size="field"
              options={compareModes(mode).filter((option) => COMPARES.some(({ value }) => value === option.value))}
              value={compare}
              onChange={(next) => update({ porownaj: COMPARES.find(({ value }) => value === next)?.param ?? null })}
            />
          </FilterGroup>
        </ReportFilterRow>
      </ReportFilters>

      {customError ? (
        <ReportEmpty>{customError}</ReportEmpty>
      ) : overview.isError ? (
        <ReportError onRetry={() => overview.refetch()} error={overview.error} />
      ) : report.isError ? (
        <ReportError onRetry={() => report.refetch()} error={report.error} />
      ) : !report.data ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : report.data.problem ? (
        <ReportEmpty>{report.data.problem}. Wybierz inny okres albo wgraj brakującą sprzedaż.</ReportEmpty>
      ) : (
        <ReportArticleLinks
          storeId={storeId}
          stores={report.data.stores.filter((store) => store.id !== storeId && store.complete)}
          range={periods.current}
        >
          <div className={cn('transition-opacity duration-150', report.isPlaceholderData && 'opacity-60')}>
            <Results
              storeId={storeId}
              report={report.data}
              periods={periods}
              // Przy zmianie okresu na ekranie są jeszcze stare działy: o ich wyjaśnienia w nowym okresie nie pytamy.
              askAi={report.data.aiAvailable && !report.isPlaceholderData}
              comparedTo={comparedTo}
              open={params.get('dzial')}
              onOpen={(code) => update({ dzial: code })}
            />
          </div>
        </ReportArticleLinks>
      )}
    </>
  )
}

function Results({
  storeId,
  report,
  periods,
  askAi,
  comparedTo,
  open,
  onOpen,
}: {
  storeId: string
  report: Report
  periods: Periods
  askAi: boolean
  comparedTo: string
  open: string | null
  onOpen: (code: string | null) => void
}) {
  const [ours, ...others] = report.stores
  const compared = others.filter((store) => store.complete)
  const above = report.departments.filter((department) => department.status === 'ABOVE')
  // Serwer układa od największej nadwyżki, więc najgorsze działy są na końcu.
  const below = report.departments.filter((department) => department.status === 'BELOW').reverse()
  const missing = useMemo(
    () =>
      report.departments
        .filter((department) => apart(department) && !department.note)
        .sort((a, b) => Math.abs(b.excess) - Math.abs(a.excess))
        .map((department) => department.code),
    [report],
  )
  const ai = useGrowthNotes(storeId, periods, missing, askAi ? open : null)
  const noteOf = (department: GrowthDepartment) => department.note ?? ai.notes.get(department.code) ?? null
  const sum = (departments: GrowthDepartment[]) => departments.reduce((total, one) => total + one.excess, 0)

  const section = (title: string, empty: string, departments: GrowthDepartment[]) => (
    <section className="mb-6">
      <h3 className="mb-2 text-base font-semibold">{title}</h3>
      {departments.length === 0 ? (
        <ReportEmpty>{empty}</ReportEmpty>
      ) : (
        <Card className="gap-0 divide-y overflow-clip p-0">
          {departments.map((department) => (
            <DepartmentItem
              key={department.code}
              department={department}
              stores={compared}
              note={noteOf(department)}
              pending={ai.pending.has(department.code)}
              failed={ai.failed.has(department.code)}
              onRetry={() => ai.retry(department.code)}
              aiAvailable={report.aiAvailable}
              expanded={open === department.code}
              onToggle={() => onOpen(open === department.code ? null : department.code)}
            />
          ))}
        </Card>
      )}
    </section>
  )

  return (
    <>
      <ReportStats>
        <StatTile
          label="Wzrost całego sklepu"
          value={growthLabel(ours.growth)}
          detail={`${zl(ours.current)}, ${comparedTo} ${zl(ours.previous)}`}
          tone="strong"
        />
        <StatTile
          label="Działy ponad sklepem"
          value={formatQuantity(above.length)}
          detail={above.length > 0 ? `${signedZl(sum(above))} ponad wzrost sklepu` : null}
          tone={above.length > 0 ? 'good' : undefined}
        />
        <StatTile
          label="Działy poniżej sklepu"
          value={formatQuantity(below.length)}
          detail={below.length > 0 ? `${signedZl(sum(below))} wobec wzrostu sklepu` : null}
          tone={below.length > 0 ? 'bad' : undefined}
        />
      </ReportStats>

      {others.length > 0 && (
        <p className="mb-3 flex flex-wrap gap-x-4 gap-y-1 text-sm tabular-nums">
          <span className="text-muted-foreground">Wzrost innych sklepów:</span>
          {others.map((store) => (
            <span key={store.id} title={store.name}>
              {store.number}{' '}
              {store.complete ? (
                <span className="font-medium">{growthLabel(store.growth)}</span>
              ) : (
                <span className="text-muted-foreground">brak pełnej sprzedaży</span>
              )}
            </span>
          ))}
        </p>
      )}
      {report.calendar.length > 0 && (
        <p className="mb-3 flex items-start gap-2 text-sm text-pretty text-muted-foreground">
          <CalendarDaysIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
          <span>Kalendarz różni się w obu okresach. {report.calendar.join('. ')}.</span>
        </p>
      )}

      {section('Rosną szybciej niż sklep', 'Żaden dział nie rośnie wyraźnie szybciej niż sklep.', above)}
      {section('Zostają w tyle za sklepem', 'Żaden dział nie zostaje wyraźnie w tyle za sklepem.', below)}

      <section>
        <ReportToolbar search={<h3 className="text-base font-semibold">Wszystkie działy</h3>}>
          <ReportExportButtons
            storeId={storeId}
            disabled={report.departments.length === 0}
            table={() => ({
              title: 'Działy na tle sklepu',
              notes: [
                `${formatRange(periods.current)} wobec ${formatRange(periods.previous)}`,
                `Wzrost całego sklepu ${growthLabel(ours.growth)}`,
              ],
              columns: [
                { header: 'Kod', value: (row) => row.code, width: 6 },
                { header: 'Dział', value: (row) => row.name, width: 26 },
                { header: 'Sprzedaż przed', kind: 'money', value: (row) => row.previous },
                { header: 'Sprzedaż teraz', kind: 'money', value: (row) => row.current },
                { header: 'Wzrost', kind: 'percent', value: (row) => row.growth },
                { header: 'Wobec sklepu (p.p.)', kind: 'number', value: (row) => row.difference },
                { header: 'Różnica zł', kind: 'money', value: (row) => row.excess },
                { header: 'Dlaczego (AI)', value: (row) => noteOf(row)?.why, width: 60 },
                { header: 'Co zrobić (AI)', value: (row) => noteOf(row)?.actions.join(' '), width: 50 },
              ],
              rows: report.departments,
            })}
          />
        </ReportToolbar>
        <AllDepartments departments={report.departments} comparedTo={comparedTo} />
      </section>
    </>
  )
}

/** Dział odstający: liczby po lewej, wyjaśnienie AI po prawej, a dane pod przyciskiem. */
function DepartmentItem({
  department,
  stores,
  note,
  pending,
  failed,
  onRetry,
  aiAvailable,
  expanded,
  onToggle,
}: {
  department: GrowthDepartment
  stores: GrowthStore[]
  note: GrowthNote | null
  pending: boolean
  failed: boolean
  onRetry: () => void
  aiAvailable: boolean
  expanded: boolean
  onToggle: () => void
}) {
  const up = department.status === 'ABOVE'
  const Icon = up ? TrendingUpIcon : TrendingDownIcon
  const detailsId = `dzial-${department.code}`
  return (
    <article className="@container">
      <div className="grid gap-x-8 gap-y-4 p-4 @3xl:grid-cols-[minmax(16rem,20rem)_minmax(0,1fr)]">
        <div className="grid content-start gap-3">
          <div>
            <h4 className="font-semibold text-pretty">
              {departmentName(department)}{' '}
              <span className="font-normal text-muted-foreground tabular-nums">{department.code}</span>
            </h4>
            <p className={cn('mt-1 flex items-center gap-1.5 text-xl font-semibold tabular-nums', up ? GOOD : BAD)}>
              <Icon aria-hidden className="size-5 shrink-0" />
              {department.growth == null ? 'nowy dział' : growthLabel(department.growth)}
            </p>
            <p className="text-sm text-muted-foreground tabular-nums">
              {department.difference != null && `${pointsLabel(department.difference)} wobec sklepu, `}
              {signedZl(department.excess)}
            </p>
            <p className="text-sm text-muted-foreground tabular-nums">
              {zl(department.previous)} → {zl(department.current)}
              {department.previousMargin != null &&
                department.currentMargin != null &&
                `, marża ${oneDigit.format(department.previousMargin)}% → ${oneDigit.format(department.currentMargin)}%`}
            </p>
          </div>
          {department.stores.length > 0 && (
            <ul className="grid gap-1 text-sm tabular-nums">
              {department.stores.map((store) => (
                <StoreLine key={store.storeId} store={store} stores={stores} up={up} />
              ))}
            </ul>
          )}
        </div>
        <div className="grid min-w-0 content-start justify-items-start gap-3">
          <Note
            note={note}
            pending={pending}
            failed={failed}
            onRetry={onRetry}
            aiAvailable={aiAvailable}
            causes={department.causes}
          />
          <Button variant="outline" size="sm" aria-expanded={expanded} aria-controls={detailsId} onClick={onToggle}>
            <ChevronRightIcon
              data-icon="inline-start"
              className={cn(
                'transition-transform duration-200 ease-out motion-reduce:transition-none',
                expanded && 'rotate-90',
              )}
            />
            {expanded
              ? 'Ukryj dane'
              : note || !aiAvailable
                ? 'Pokaż przyczyny i artykuły'
                : 'Wyjaśnij i pokaż artykuły'}
          </Button>
        </div>
      </div>
      {expanded && (
        <div id={detailsId} className="border-t bg-muted/40 p-4">
          <Details department={department} stores={stores} />
        </div>
      )}
    </article>
  )
}

function StoreLine({ store, stores, up }: { store: StoreDepartment; stores: GrowthStore[]; up: boolean }) {
  const info = stores.find((one) => one.id === store.storeId)
  return (
    <li className="flex flex-wrap items-baseline gap-x-2" title={info?.name}>
      <span className="font-medium">Sklep {info?.number}</span>
      {store.growth != null && (
        <span>
          {growthLabel(store.growth)}
          {store.difference != null && (
            <span className="text-muted-foreground" title="Wobec wzrostu tamtego sklepu">
              {' '}
              ({pointsLabel(store.difference)})
            </span>
          )}
        </span>
      )}
      <span
        className={cn(
          'rounded-md px-1.5 py-0.5 text-xs font-medium',
          store.verdict === 'SAME'
            ? up
              ? 'bg-emerald-200 text-emerald-950 dark:bg-emerald-500/30 dark:text-emerald-100'
              : 'bg-red-200 text-red-950 dark:bg-red-500/30 dark:text-red-100'
            : store.verdict === 'OPPOSITE'
              ? 'bg-sky-200 text-sky-950 dark:bg-sky-500/30 dark:text-sky-100'
              : 'bg-muted text-muted-foreground',
        )}
      >
        {VERDICTS[store.verdict]}
      </span>
    </li>
  )
}

/** Wyjaśnienie AI; w trakcie i bez modelu od razu widać główne przyczyny policzone przez serwer. */
function Note({
  note,
  pending,
  failed,
  onRetry,
  aiAvailable,
  causes,
}: {
  note: GrowthNote | null
  pending: boolean
  failed: boolean
  onRetry: () => void
  aiAvailable: boolean
  causes: GrowthDepartment['causes']
}) {
  if (note) {
    const confidence = CONFIDENCE[note.confidence]
    return (
      <div className="grid max-w-[75ch] animate-in gap-3 text-sm duration-300 ease-out fade-in-0 slide-in-from-bottom-1 motion-reduce:slide-in-from-bottom-0">
        <p className="text-base text-pretty">
          {note.why}{' '}
          <span
            className={cn('rounded-md px-1.5 py-0.5 align-middle text-xs font-medium', confidence.className)}
            title="Ocena AI"
          >
            {confidence.label}
          </span>
        </p>
        {note.otherStores && (
          <p className="text-pretty">
            <span className="font-medium">Inne sklepy: </span>
            {note.otherStores}
          </p>
        )}
        {note.actions.length > 0 && (
          <div>
            <p className="font-medium">Co zrobić</p>
            <ul className="mt-1 list-disc space-y-1 pl-5">
              {note.actions.map((action) => (
                <li key={action} className="text-pretty">
                  {action}
                </li>
              ))}
            </ul>
          </div>
        )}
        {note.caution && (
          <p className="flex items-start gap-1.5 text-pretty text-amber-800 dark:text-amber-300">
            <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
            {note.caution}
          </p>
        )}
      </div>
    )
  }
  return (
    <div className="grid w-full max-w-[75ch] gap-2 text-sm">
      <p className="text-pretty">
        <span className="font-medium">Główne przyczyny: </span>
        {causes
          .slice(0, 3)
          .map((cause) => `${causeLabel(cause.kind, cause.value).toLowerCase()} ${signedZl(cause.value)}`)
          .join(', ')}
      </p>
      {pending ? (
        <div className="grid gap-1.5" role="status" aria-label="AI szuka przyczyny">
          <p className="flex items-center gap-1.5 text-muted-foreground">
            <SparklesIcon aria-hidden className="size-4" />
            AI szuka przyczyny…
          </p>
          <div className="loading-shimmer h-3 w-full rounded" />
          <div className="loading-shimmer h-3 w-2/3 rounded" />
        </div>
      ) : failed ? (
        <div className="flex flex-wrap items-center gap-x-3 gap-y-2" role="status">
          <span className="text-amber-800 dark:text-amber-300">AI nie odpowiedziało.</span>
          <Button size="sm" variant="outline" onClick={onRetry}>
            Spróbuj ponownie
          </Button>
        </div>
      ) : (
        !aiAvailable && <p className="text-muted-foreground">Model AI nie jest skonfigurowany.</p>
      )}
    </div>
  )
}

function Details({ department, stores }: { department: GrowthDepartment; stores: GrowthStore[] }) {
  return (
    <div className="grid gap-6">
      <div className="grid gap-6 @3xl:grid-cols-2">
        <Bars
          title="Skąd różnica wobec wzrostu sklepu"
          rows={department.causes.map((cause) => ({
            key: cause.kind,
            label: causeLabel(cause.kind, cause.value),
            hint:
              cause.kind === 'STOCK_GAPS' && cause.value > 0
                ? 'W okresie porównania artykuł miał przerwę w sprzedaży, teraz nie'
                : CAUSES[cause.kind].hint,
            value: cause.value,
          }))}
        />
        <Bars
          title="Rodziny z największym wpływem"
          rows={department.families.map((family) => ({
            key: family.code,
            label: family.name ?? family.code,
            hint: `${zl(family.previous)} → ${zl(family.current)} (${growthLabel(family.growth)})`,
            value: family.excess,
          }))}
        />
      </div>
      <Articles articles={department.articles} stores={stores} up={department.status === 'ABOVE'} />
      {department.candidates.length > 0 && (
        <section>
          <h5 className="mb-2 text-sm font-semibold">Sprzedają inne sklepy, a my nie</h5>
          <ul className="grid gap-x-8 gap-y-2 text-sm @3xl:grid-cols-2">
            {department.candidates.map((candidate) => {
              const store = stores.find((one) => one.id === candidate.storeId)
              return (
                <li key={`${candidate.storeId}:${candidate.itm8}`} className="flex items-start justify-between gap-3">
                  <span className="flex min-w-0 items-start gap-1.5">
                    <ArticleName article={candidate} />
                    <ArticleStatsButton
                      article={candidate}
                      storeId={candidate.storeId}
                      label={`Statystyki w sklepie ${store?.number ?? ''}`}
                    />
                  </span>
                  <span className="shrink-0 text-right tabular-nums">
                    <span className="block font-medium">{zl(candidate.current)}</span>
                    <span className="text-xs text-muted-foreground">
                      sklep {store?.number}, {formatQuantity(candidate.quantity)} szt.
                      {candidate.storeCount > 1 && `, w ${candidate.storeCount} sklepach`}
                    </span>
                  </span>
                </li>
              )
            })}
          </ul>
        </section>
      )}
    </div>
  )
}

/** Kwoty na plus i minus od wspólnej osi zera. */
function Bars({ title, rows }: { title: string; rows: { key: string; label: string; hint: string; value: number }[] }) {
  const max = Math.max(...rows.map((row) => Math.abs(row.value)), 1)
  return (
    <section className="min-w-0">
      <h5 className="mb-2 text-sm font-semibold">{title}</h5>
      <ul className="grid gap-2.5 text-sm">
        {rows.map((row) => (
          <li
            key={row.key}
            className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-x-3 gap-y-1 @lg:grid-cols-[minmax(0,1fr)_minmax(5rem,8rem)_6.5rem]"
          >
            <span className="min-w-0">
              <span className="block text-pretty">{row.label}</span>
              <span className="block text-xs text-pretty text-muted-foreground tabular-nums">{row.hint}</span>
            </span>
            <span className="order-last col-span-2 @lg:order-none @lg:col-span-1">
              <DivergingBar value={row.value} max={max} />
            </span>
            <span className={cn('text-right font-medium tabular-nums', tone(row.value))}>{signedZl(row.value)}</span>
          </li>
        ))}
      </ul>
    </section>
  )
}

function DivergingBar({ value, max }: { value: number; max: number }) {
  const width = `${Math.min(50, (Math.abs(value) / max) * 50)}%`
  return (
    <span aria-hidden className="relative block h-3 w-full">
      <span className="absolute inset-y-0 left-1/2 w-px bg-border" />
      <span
        className={cn(
          'absolute inset-y-0.5 rounded-sm',
          value >= 0 ? 'left-1/2 bg-emerald-500' : 'right-1/2 bg-red-500',
        )}
        style={{ width }}
      />
    </span>
  )
}

function ArticleName({
  article,
}: {
  article: { itm8: string; ean: string | null; name: string | null; brand: string | null }
}) {
  return (
    <span className="min-w-0">
      <span className="block font-medium text-pretty">
        {article.name ?? itm8Label(article.itm8)}
        {article.brand && <span className="ml-1.5 font-normal text-muted-foreground">{article.brand}</span>}
      </span>
      <span className="block text-xs text-muted-foreground tabular-nums">
        {itm8Label(article.itm8)}
        {article.ean && ` · ${article.ean}`}
      </span>
    </span>
  )
}

function Articles({ articles, stores, up }: { articles: GrowthArticle[]; stores: GrowthStore[]; up: boolean }) {
  if (articles.length === 0) return null
  return (
    <section className="min-w-0">
      <h5 className="mb-2 text-sm font-semibold">
        {up ? 'Artykuły, które dały najwięcej' : 'Artykuły, na których tracimy najwięcej'}
      </h5>
      <div className="overflow-x-auto rounded-lg border bg-card">
        <table className="w-full caption-bottom text-sm">
          <TableHeader>
            <TableRow>
              <TableHead className="min-w-52">Artykuł</TableHead>
              <TableHead className="text-right whitespace-nowrap">Sprzedaż</TableHead>
              <TableHead className="text-right whitespace-nowrap">Różnica</TableHead>
              <TableHead className="min-w-44">Przyczyna</TableHead>
              {stores.map((store) => (
                <TableHead key={store.id} className="text-right whitespace-nowrap" title={store.name}>
                  Sklep {store.number}
                </TableHead>
              ))}
            </TableRow>
          </TableHeader>
          <TableBody>
            {articles.map((article) => (
              <TableRow key={article.itm8} className="group align-top">
                <TableCell className="whitespace-normal">
                  <span className="flex items-start gap-1.5">
                    <ArticleName article={article} />
                    <ArticleStatsButton article={article} />
                    <ArticleLinkButton link={article.link} name={article.name} />
                  </span>
                </TableCell>
                <TableCell className="text-right tabular-nums">
                  <Change previous={article.previous} current={article.current} growth={article.growth} />
                </TableCell>
                <TableCell className={cn('text-right font-medium tabular-nums', tone(article.excess))}>
                  {signedZl(article.excess)}
                </TableCell>
                <TableCell className="whitespace-normal">
                  <span className="font-medium">{causeLabel(article.cause, article.excess)}</span>
                  {articleFacts(article).map((fact) => (
                    <span key={fact} className="block text-xs text-muted-foreground tabular-nums">
                      {fact}
                    </span>
                  ))}
                </TableCell>
                {stores.map((store) => (
                  <TableCell key={store.id} className="text-right tabular-nums">
                    <ArticleInStore sale={article.stores.find((one) => one.storeId === store.id)} />
                  </TableCell>
                ))}
              </TableRow>
            ))}
          </TableBody>
        </table>
      </div>
    </section>
  )
}

function articleFacts(article: GrowthArticle) {
  const facts: string[] = []
  if (article.previous > 0 && article.current > 0) {
    facts.push(`${formatQuantity(article.previousQuantity)} → ${formatQuantity(article.currentQuantity)} szt.`)
  }
  if (article.previousPrice != null && article.currentPrice != null && article.previousPrice !== article.currentPrice) {
    facts.push(`średnia cena ${formatMoney(article.previousPrice)} → ${formatMoney(article.currentPrice)} zł`)
  }
  if (article.previousPromotion || article.currentPromotion) {
    facts.push(
      `w promocji ${whole.format(article.previousPromotion ?? 0)}% → ${whole.format(article.currentPromotion ?? 0)}% sprzedaży`,
    )
  }
  if (article.currentGap != null) facts.push(`teraz ${article.currentGap} dni bez sprzedaży`)
  if (article.previousGap != null) facts.push(`w okresie porównania ${article.previousGap} dni bez sprzedaży`)
  return facts
}

function Change({
  previous,
  current,
  growth,
}: {
  previous: number | null
  current: number | null
  growth: number | null
}) {
  return (
    <>
      <span className="block whitespace-nowrap">
        {zl(previous)} → {zl(current)}
      </span>
      <span className={cn('block text-xs', tone(growth))}>{growthLabel(growth)}</span>
    </>
  )
}

function ArticleInStore({ sale }: { sale: GrowthArticleStore | undefined }) {
  const muted = (text: string, title?: string): ReactNode => (
    <span className="text-xs text-muted-foreground" title={title}>
      {text}
    </span>
  )
  if (!sale || sale.presence === 'UNKNOWN') {
    return muted('brak pary', 'Kod lokalny bez połączenia: ten sklep może mieć ten towar pod innym kodem')
  }
  if (sale.presence === 'NOT_SOLD') return muted('nie sprzedaje')
  return (
    <>
      <Change previous={sale.previous} current={sale.current} growth={sale.growth} />
      {!!sale.currentPromotion && muted(`${whole.format(sale.currentPromotion)}% w promocji`)}
    </>
  )
}

/** Każdy dział z odchyleniem od wzrostu sklepu, żeby było widać też te, które rosną tak jak on. */
function AllDepartments({ departments, comparedTo }: { departments: GrowthDepartment[]; comparedTo: string }) {
  // Dział z kilku sztuk potrafi mieć +900%: skala kończy się na 50 p.p., żeby reszta pasków coś mówiła.
  const max = Math.min(50, Math.max(...departments.map((one) => Math.abs(one.difference ?? 0)), 1))
  return (
    <Card className="overflow-clip p-0">
      <div className="overflow-x-auto">
        <table className="w-full caption-bottom text-sm">
          <TableHeader>
            <TableRow>
              <TableHead className="min-w-48">Dział</TableHead>
              <TableHead className="text-right whitespace-nowrap">Sprzedaż {comparedTo}</TableHead>
              <TableHead className="text-right whitespace-nowrap">Sprzedaż teraz</TableHead>
              <TableHead className="text-right">Wzrost</TableHead>
              <TableHead className="min-w-32">Wobec sklepu</TableHead>
              <TableHead className="text-right whitespace-nowrap">Różnica zł</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {departments.map((department) => (
              <TableRow key={department.code}>
                <TableCell className="whitespace-normal">
                  <span className={cn(apart(department) && 'font-semibold')}>{departmentName(department)}</span>{' '}
                  <span className="text-muted-foreground tabular-nums">{department.code}</span>
                  {department.status === 'TOO_SMALL' && (
                    <span className="block text-xs text-muted-foreground">
                      nie oceniamy: za mała sprzedaż albo nie towar
                    </span>
                  )}
                </TableCell>
                <TableCell className="text-right tabular-nums">{zl(department.previous)}</TableCell>
                <TableCell className="text-right tabular-nums">{zl(department.current)}</TableCell>
                <TableCell className="text-right tabular-nums">{growthLabel(department.growth)}</TableCell>
                <TableCell>
                  {department.difference != null && (
                    <span className="flex items-center gap-3">
                      <DivergingBar value={department.difference} max={max} />
                      <span className="w-20 shrink-0 text-right tabular-nums">
                        {pointsLabel(department.difference)}
                      </span>
                    </span>
                  )}
                </TableCell>
                <TableCell className={cn('text-right tabular-nums', apart(department) && tone(department.excess))}>
                  {signedZl(department.excess)}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </table>
      </div>
    </Card>
  )
}

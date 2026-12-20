import { Fragment, type ReactNode, useEffect, useMemo, useState } from 'react'
import {
  ChevronRightIcon,
  FileTextIcon,
  ReceiptTextIcon,
  SparklesIcon,
  SquareArrowOutUpRightIcon,
  TrendingDownIcon,
  TrendingUpIcon,
  TriangleAlertIcon,
  TruckIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { NomenclatureTreeField, SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import {
  bonNumber,
  documentPaths,
  formatDocumentDate,
  formatMoney,
  formatPercent,
  formatQuantity,
} from '@/features/documents/format'
import { ArticleLinkButton, ReportArticleLinks } from '@/features/article-links/ReportArticleLinks'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { useSalesNomenclatures } from '@/features/sales/api'
import {
  DEFAULT_OPPORTUNITY_PERIOD,
  NOTE_BATCH,
  OPPORTUNITY_PERIODS,
  type OpportunityConfidence,
  type OpportunityDelivery,
  type OpportunityEvidence,
  type OpportunityMonth,
  type OpportunityNote,
  type OpportunityOneOff,
  type OpportunityPeriod,
  type OpportunityPriceChange,
  type OpportunityRow,
  type OpportunityStore,
  type OpportunityStorePrice,
  usePriceOpportunities,
  useOpportunityNotes,
} from '@/features/sales/price-opportunities-api'
import { openPdfInTab, purchasePriceFilePath } from '@/features/sales/purchase-prices-api'
import { ReportExportButtons } from '@/features/sales/report-export'
import {
  ReportEmpty,
  ReportError,
  ReportFilterGrid,
  ReportFilterRow,
  ReportFilters,
  ReportHeader,
  ReportStats,
  ReportToolbar,
} from '@/features/sales/report-layout'
import { FilterGroup, StatTile } from '@/features/sales/report-parts'
import { useReportParams } from '@/features/sales/report-period'
import { inStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

type Kind = 'ALL' | 'RAISE' | 'PURCHASE' | 'ONE_OFF' | 'LOWER'

const TABS: { kind: Kind; label: string; param: string | null; hint: string }[] = [
  {
    kind: 'ALL',
    label: 'Wszystkie',
    param: null,
    hint: 'Mocne artykuły sklepu z okazją: podwyżka ceny bez utraty sprzedaży albo tańszy zakup. Od największego zysku.',
  },
  {
    kind: 'RAISE',
    label: 'Podnieś cenę',
    param: 'podwyzka',
    hint: 'Inne nasze sklepy sprzedają drożej i dalej sprzedają, nasza wcześniejsza podwyżka nie obniżyła sprzedaży albo marża jest poniżej wymaganej.',
  },
  {
    kind: 'PURCHASE',
    label: 'Kup taniej',
    param: 'zakup',
    hint: 'Inny nasz sklep albo inny dostawca kupuje ten towar taniej teraz, w ostatnich tygodniach. Dawne niższe ceny (inflacja), wahania cen samej bazy i jednorazowe okazje pomijamy.',
  },
  {
    kind: 'ONE_OFF',
    label: 'Jednorazowe okazje',
    param: 'jednorazowe',
    hint: 'Taniej było tylko raz: dużo taniej niż zwykle w tamtym sklepie, nietypowo duża partia (zwykle krótki termin) albo cena nietypowo niska. Takiej ceny nie da się powtarzać, więc nie liczymy jej do okazji, ale warto zapytać dostawcę o następną taką ofertę.',
  },
]

/** Odwrotny widok tego samego raportu: artykuły, którym nasza cena odebrała klientów. */
const LOWER_VIEW = {
  kind: 'LOWER' as Kind,
  label: 'Cena odstrasza klientów',
  hint: 'Odwrotność okazji: po naszej podwyżce sprzedaż wyraźnie spadła, a cena dalej jest wysoka, albo inny nasz sklep sprzedaje taniej i względem swojej wielkości wyraźnie więcej. Przy każdym szacunek, czy obniżka zwróci marżę.',
}

const EVIDENCE: Record<OpportunityEvidence, string> = {
  MARKET: 'Inne sklepy drożej',
  HISTORY: 'Podwyżka bez spadku',
  LOW_MARGIN: 'Marża za niska',
  LOST_SALES: 'Po podwyżce spadek',
  CHEAPER_SELLS_MORE: 'Taniej sprzedają więcej',
}

const ONE_OFF: Record<OpportunityOneOff, string> = {
  OUTLIER: 'cena nietypowa',
  PRICE: 'dużo taniej niż zwykle',
  QUANTITY: 'nietypowo duża partia',
}

const CONFIDENCE: Record<OpportunityConfidence, { label: string; className: string }> = {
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

/** Nasz sklep w tabelkach i na liście dostaw: ten sam opis co inne sklepy, wyróżniony kolorem. */
const OUR_STORE = 'bg-sky-200 text-sky-950 dark:bg-sky-500/25 dark:text-sky-50'

const PAGE = NOTE_BATCH
const money = (value: number | null | undefined) => (value == null ? '–' : `${formatMoney(value)} zł`)
const itm8Label = (itm8: string) => itm8.replace(/^0+/, '')
const monthLabel = (month: string) => `${month.slice(5, 7)}.${month.slice(0, 4)}`
const storeLabel = (delivery: OpportunityDelivery) => `Sklep ${delivery.storeNumber}`
const supplierLabel = (delivery: OpportunityDelivery) => delivery.supplierName ?? delivery.supplierCode ?? 'dostawca'

/** Okazja zakupu w tej zakładce: jednorazowe tylko w swojej. */
function purchaseIn(row: OpportunityRow, kind: Kind) {
  if (!row.purchase) return null
  return (kind === 'ONE_OFF') === row.purchase.oneOff ? row.purchase : null
}

/** Zysk wiersza w zakładce: sama podwyżka, sam zakup, oba albo zmiana marży po obniżce. */
function gainOf(row: OpportunityRow, kind: Kind) {
  if (kind === 'LOWER') return row.lower?.monthlyGain ?? 0
  const purchase = purchaseIn(row, kind)?.monthlyGain ?? 0
  if (kind === 'RAISE') return row.raise?.monthlyGain ?? 0
  if (kind === 'PURCHASE' || kind === 'ONE_OFF') return purchase
  return (row.raise?.monthlyGain ?? 0) + purchase
}

function inKind(row: OpportunityRow, kind: Kind) {
  switch (kind) {
    case 'LOWER':
      return row.lower != null
    case 'RAISE':
      return row.raise != null
    case 'PURCHASE':
    case 'ONE_OFF':
      return purchaseIn(row, kind) != null
    case 'ALL':
      return row.raise != null || purchaseIn(row, 'ALL') != null
  }
}

function matches(row: OpportunityRow, words: string[]) {
  const text = [row.name, row.brand, row.ean, itm8Label(row.itm8)].join(' ').toLowerCase()
  return words.every((word) => text.includes(word))
}

/** Szerokość przewijanego kontenera tabeli: szczegóły wiersza mieszczą się w ekranie, nawet gdy tabela jest szersza. */
function useWidth() {
  const [node, setNode] = useState<HTMLDivElement | null>(null)
  const [width, setWidth] = useState<number | null>(null)
  useEffect(() => {
    if (!node) return
    const observer = new ResizeObserver(() => setWidth(node.clientWidth))
    observer.observe(node)
    return () => observer.disconnect()
  }, [node])
  return [setNode, width] as const
}

export function PriceOpportunityReport({ storeId }: { storeId: string }) {
  const nomenclatures = useSalesNomenclatures(storeId)
  const { params, update } = useReportParams()
  const searchField = useSearchParamText('szukaj')
  const days = (OPPORTUNITY_PERIODS.find((period) => String(period) === params.get('dni')) ??
    DEFAULT_OPPORTUNITY_PERIOD) as OpportunityPeriod
  const codes = useMemo(() => [...new Set(params.getAll('nom'))].sort(), [params])
  const reversed = params.get('widok') === 'odstrasza'
  const tab = reversed ? LOWER_VIEW : (TABS.find((option) => option.param === params.get('rodzaj')) ?? TABS[0])
  const report = usePriceOpportunities(storeId, days, codes)

  const searched = useMemo(() => {
    const words = searchField.debounced.toLowerCase().split(/\s+/).filter(Boolean)
    return (report.data?.rows ?? []).filter((row) => matches(row, words))
  }, [report.data, searchField.debounced])
  const rows = useMemo(
    () => searched.filter((row) => inKind(row, tab.kind)).sort((a, b) => gainOf(b, tab.kind) - gainOf(a, tab.kind)),
    [searched, tab.kind],
  )
  const title = reversed ? 'Okazje cenowe: cena odstrasza klientów' : 'Okazje cenowe'

  return (
    <>
      <ReportHeader title={title}>
        Artykuły, które sklep sprzedaje dużo i stale bez promocji, a na których można podnieść cenę bez utraty sprzedaży
        albo kupić je taniej, i odwrotnie: artykuły, którym nasza cena odebrała klientów. Dowody i liczby liczy
        aplikacja z danych sklepu, a AI dopisuje krótko, dlaczego i na co uważać. Bez mięsa, drobiu, garmażu, owoców,
        warzyw i papierosów.
      </ReportHeader>

      <ReportFilters>
        <ReportFilterRow>
          <FilterGroup legend="Pokaż">
            <SegmentedField
              label="Pokaż"
              size="field"
              options={[
                { value: 'okazje', label: 'Okazje' },
                { value: 'odstrasza', label: LOWER_VIEW.label },
              ]}
              value={reversed ? 'odstrasza' : 'okazje'}
              onChange={(next) => update({ widok: next === 'odstrasza' ? next : null, rodzaj: null })}
            />
          </FilterGroup>
          <FilterGroup legend="Sprzedaż z ostatnich">
            <SegmentedField
              label="Okres sprzedaży"
              size="field"
              options={OPPORTUNITY_PERIODS.map((period) => ({ value: String(period), label: `${period} dni` }))}
              value={String(days)}
              onChange={(next) => update({ dni: Number(next) === DEFAULT_OPPORTUNITY_PERIOD ? null : next })}
            />
          </FilterGroup>
        </ReportFilterRow>
        <ReportFilterGrid>
          <FilterGroup legend="Nomenklatura">
            <NomenclatureTreeField
              label="Nomenklatura"
              hideLabel
              options={nomenclatures.data}
              loading={nomenclatures.isPending}
              value={codes}
              onChange={(next) => update({ nom: next })}
            />
          </FilterGroup>
        </ReportFilterGrid>
      </ReportFilters>

      {!reversed && (
        <div role="tablist" aria-label="Rodzaj okazji" className="mb-2 flex flex-wrap gap-1.5">
          {TABS.map((option) => {
            const selected = option === tab
            return (
              <button
                key={option.kind}
                type="button"
                role="tab"
                aria-selected={selected}
                onClick={() => update({ rodzaj: option.param })}
                className={cn(
                  'rounded-lg border px-3 py-1.5 text-sm font-medium transition-[color,background-color,border-color,scale] duration-150 outline-none focus-visible:ring-3 focus-visible:ring-ring/50 active:scale-[0.97]',
                  selected ? 'border-foreground bg-foreground text-background' : 'bg-card hover:border-foreground/20',
                )}
              >
                {option.label}
                <span className={cn('ml-1.5 tabular-nums', selected ? 'text-background/70' : 'text-muted-foreground')}>
                  {report.data ? searched.filter((row) => inKind(row, option.kind)).length : ''}
                </span>
              </button>
            )
          })}
        </div>
      )}
      <p className="mb-4 text-sm text-pretty text-muted-foreground">{tab.hint}</p>

      {report.isError && !report.data ? (
        <ReportError onRetry={() => report.refetch()} error={report.error} />
      ) : !report.data ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : (
        <ReportArticleLinks
          storeId={storeId}
          stores={report.data.from ? report.data.stores.filter((store) => store.id !== storeId) : []}
          range={{ from: report.data.from ?? '', to: report.data.to ?? '' }}
        >
          <div className={cn('transition-opacity duration-150', report.isPlaceholderData && 'opacity-60')}>
            <Results
              key={`${tab.kind}:${days}:${codes.join(',')}:${searchField.debounced}`}
              storeId={storeId}
              days={days}
              kind={tab.kind}
              rows={rows}
              stores={report.data.stores}
              strongCount={report.data.strongCount}
              aiAvailable={report.data.aiAvailable}
              dataUntil={report.data.to}
              title={reversed ? title : `${title}: ${tab.label}`}
              search={
                <SearchInput
                  value={searchField.text}
                  onChange={searchField.setText}
                  placeholder="Szukaj: nazwa, marka, EAN, ITM8"
                />
              }
            />
          </div>
        </ReportArticleLinks>
      )}
    </>
  )
}

function Results({
  storeId,
  days,
  kind,
  rows,
  stores,
  strongCount,
  aiAvailable,
  dataUntil,
  title,
  search,
}: {
  storeId: string
  days: OpportunityPeriod
  kind: Kind
  rows: OpportunityRow[]
  stores: OpportunityStore[]
  strongCount: number
  aiAvailable: boolean
  dataUntil: string | null
  title: string
  search: ReactNode
}) {
  const [shown, setShown] = useState(PAGE)
  const [open, setOpen] = useState<string | null>(null)
  const [measureTable, tableWidth] = useWidth()
  const visible = rows.slice(0, shown)
  // AI tylko dla pokazanych wierszy bez zapisanego uzasadnienia: jedna paczka = jedno zapytanie do modelu.
  const missing = useMemo(() => visible.filter((row) => !row.note).map((row) => row.itm8), [visible])
  const ai = useOpportunityNotes(storeId, days, missing, aiAvailable)
  const noteOf = (row: OpportunityRow) => row.note ?? ai.notes.get(row.itm8) ?? null
  const ourStore = stores[0]
  const lowered = kind === 'LOWER'

  return (
    <>
      <Stats kind={kind} rows={rows} strongCount={strongCount} />

      <ReportToolbar search={search}>
        <ReportExportButtons
          storeId={storeId}
          disabled={rows.length === 0}
          table={() => ({
            title,
            notes: [dataUntil ? `Sprzedaż z ${days} dni do ${formatDocumentDate(dataUntil)}` : null],
            columns: [
              { header: 'ITM8', value: (row) => itm8Label(row.itm8), width: 10 },
              { header: 'EAN', value: (row) => row.ean, width: 15 },
              { header: 'Nazwa', value: (row) => row.name, width: 32 },
              { header: 'Marka', value: (row) => row.brand, width: 12 },
              { header: 'Szt./mies.', kind: 'number', value: (row) => row.strength.quantityPerMonth },
              { header: '% poza promocją', kind: 'percent', value: (row) => row.strength.regularShare },
              { header: 'Cena', kind: 'money', value: (row) => (row.raise ?? row.lower)?.price },
              { header: 'Proponowana cena', kind: 'money', value: (row) => (row.raise ?? row.lower)?.suggestedPrice },
              { header: 'Marża teraz', kind: 'percent', value: (row) => (row.raise ?? row.lower)?.marginNow },
              { header: 'Marża po', kind: 'percent', value: (row) => (row.raise ?? row.lower)?.marginAfter },
              { header: 'Szt./mies. po obniżce', kind: 'number', value: (row) => row.lower?.quantityExpected },
              {
                header: 'Dowody',
                value: (row) => (row.raise ?? row.lower)?.evidence.map((item) => EVIDENCE[item]).join(', '),
                width: 24,
              },
              { header: 'Nasz zakup', kind: 'money', value: (row) => purchaseIn(row, kind)?.ours.price },
              { header: 'Taniej', kind: 'money', value: (row) => purchaseIn(row, kind)?.offer.price },
              {
                header: 'Gdzie taniej',
                value: (row) => {
                  const purchase = purchaseIn(row, kind)
                  return purchase && `${storeLabel(purchase.offer)}: ${supplierLabel(purchase.offer)}`
                },
                width: 28,
              },
              {
                header: lowered ? 'Zmiana marży / mies.' : 'Więcej marży / mies.',
                kind: 'money',
                value: (row) => gainOf(row, kind),
              },
              { header: 'Dlaczego (AI)', value: (row) => noteOf(row)?.why, width: 50 },
            ],
            rows,
          })}
        />
      </ReportToolbar>

      {ai.failed && (
        <div className="mb-3 flex flex-wrap items-center gap-3 rounded-xl bg-amber-200 px-4 py-2.5 text-sm text-amber-950 dark:bg-amber-500/25 dark:text-amber-100">
          <TriangleAlertIcon className="size-4 shrink-0" />
          Nie udało się przygotować części uzasadnień AI. Liczby i dowody są kompletne.
          <Button size="sm" variant="outline" className="ml-auto" onClick={ai.retry}>
            Spróbuj ponownie
          </Button>
        </div>
      )}

      {rows.length === 0 ? (
        <ReportEmpty>
          {lowered ? 'Żaden artykuł nie traci klientów przez cenę w tych filtrach.' : 'Brak okazji w tych filtrach.'}
        </ReportEmpty>
      ) : (
        <Card className="overflow-clip p-0">
          <div ref={measureTable} className="overflow-x-auto">
            <table className="w-full caption-bottom text-sm">
              <TableHeader className="bg-card">
                <TableRow>
                  <TableHead className="w-10" />
                  <TableHead className="min-w-52">Artykuł</TableHead>
                  <TableHead className="text-right whitespace-nowrap">Sprzedaż / mies.</TableHead>
                  <TableHead className="min-w-48">{lowered ? 'Obniżka' : 'Okazja'}</TableHead>
                  <TableHead className="text-right whitespace-nowrap">
                    {lowered ? 'Zmiana marży / mies.' : 'Więcej marży / mies.'}
                  </TableHead>
                  <TableHead className="min-w-64">Dlaczego</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {visible.map((row) => {
                  const expanded = open === row.itm8
                  const gain = gainOf(row, kind)
                  const toggle = () => setOpen(expanded ? null : row.itm8)
                  return (
                    <Fragment key={row.itm8}>
                      <TableRow
                        data-state={expanded ? 'selected' : undefined}
                        className="group cursor-pointer align-top"
                        onClick={toggle}
                      >
                        <TableCell className="pt-3">
                          <Button
                            variant="ghost"
                            size="icon-xs"
                            aria-expanded={expanded}
                            aria-label={expanded ? 'Zwiń szczegóły' : 'Pokaż szczegóły'}
                            onClick={(event) => {
                              event.stopPropagation()
                              toggle()
                            }}
                          >
                            <ChevronRightIcon
                              className={cn(
                                'transition-transform duration-200 ease-out motion-reduce:transition-none',
                                expanded && 'rotate-90',
                              )}
                            />
                          </Button>
                        </TableCell>
                        <TableCell className="whitespace-normal">
                          <div className="flex items-start gap-1.5">
                            <div className="min-w-0">
                              <div className="font-medium text-pretty">
                                {row.name ?? itm8Label(row.itm8)}
                                {row.brand && (
                                  <span className="ml-1.5 font-normal text-muted-foreground">{row.brand}</span>
                                )}
                              </div>
                              <div className="text-xs text-muted-foreground tabular-nums">
                                {itm8Label(row.itm8)}
                                {row.ean && ` · ${row.ean}`}
                              </div>
                            </div>
                            <span className="flex" onClick={(event) => event.stopPropagation()}>
                              <ArticleStatsButton
                                article={{ itm8: row.itm8, name: row.name, ean: row.ean, brand: row.brand }}
                              />
                              <ArticleLinkButton link={row.link} name={row.name} />
                            </span>
                          </div>
                        </TableCell>
                        <TableCell className="text-right tabular-nums">
                          <div className="font-medium">{formatQuantity(row.strength.quantityPerMonth)} szt.</div>
                          <div className="text-xs whitespace-nowrap text-muted-foreground">
                            {formatPercent(row.strength.regularShare)} bez promocji · {row.strength.rank}. w sklepie
                          </div>
                        </TableCell>
                        <TableCell className="whitespace-normal">
                          <OpportunityCell row={row} kind={kind} />
                        </TableCell>
                        <TableCell className="text-right font-semibold whitespace-nowrap tabular-nums">
                          <span
                            className={cn(gain < 0 && 'text-red-700 dark:text-red-400')}
                            title={
                              gain < 0
                                ? 'Obniżka się nie zwróci: odzyskani klienci nie pokryją niższej marży na sztuce'
                                : undefined
                            }
                          >
                            {gain >= 0 ? '+' : ''}
                            {money(gain)}
                          </span>
                        </TableCell>
                        <TableCell className="whitespace-normal">
                          <NoteCell
                            note={noteOf(row)}
                            pending={ai.pending.has(row.itm8)}
                            aiAvailable={aiAvailable}
                            fallback={
                              row.raise?.confidence ?? row.purchase?.confidence ?? row.lower?.confidence ?? 'LOW'
                            }
                          />
                        </TableCell>
                      </TableRow>
                      {expanded && (
                        <TableRow className="hover:bg-transparent">
                          <TableCell colSpan={6} className="bg-muted/40 p-0 whitespace-normal">
                            {/* Przyklejone do lewej i szerokie jak widoczna część tabeli, więc nie ucieka za ekran. */}
                            <div className="sticky left-0" style={tableWidth ? { width: tableWidth } : undefined}>
                              <Details row={row} kind={kind} storeId={storeId} ourStore={ourStore} />
                            </div>
                          </TableCell>
                        </TableRow>
                      )}
                    </Fragment>
                  )
                })}
              </TableBody>
            </table>
          </div>
        </Card>
      )}
      {shown < rows.length && (
        <div className="mt-3 flex justify-center">
          <Button variant="outline" size="lg" onClick={() => setShown((count) => count + PAGE)}>
            Pokaż kolejne {Math.min(PAGE, rows.length - shown)} z {rows.length - shown}
          </Button>
        </div>
      )}
    </>
  )
}

function Stats({ kind, rows, strongCount }: { kind: Kind; rows: OpportunityRow[]; strongCount: number }) {
  const sum = (value: (row: OpportunityRow) => number) => rows.reduce((total, row) => total + value(row), 0)
  if (kind === 'LOWER') {
    const paying = rows.filter((row) => (row.lower?.monthlyGain ?? 0) > 0)
    const regained = sum((row) => Math.max(0, (row.lower?.quantityExpected ?? 0) - (row.lower?.quantityNow ?? 0)))
    return (
      <ReportStats>
        <StatTile
          label="Artykułów"
          value={formatQuantity(rows.length)}
          detail="Którym nasza cena odebrała klientów"
          tone="strong"
        />
        <StatTile
          label="Obniżka się zwróci"
          value={formatQuantity(paying.length)}
          detail={`razem ${money(paying.reduce((total, row) => total + (row.lower?.monthlyGain ?? 0), 0))} więcej marży na miesiąc`}
          tone="good"
        />
        <StatTile
          label="Sprzedaż do odzyskania"
          value={`${formatQuantity(Math.round(regained))} szt.`}
          detail="Na miesiąc, szacunek po obniżce"
        />
      </ReportStats>
    )
  }
  if (kind === 'ONE_OFF') {
    return (
      <ReportStats>
        <StatTile label="Jednorazowych okazji" value={formatQuantity(rows.length)} tone="strong" />
        <StatTile
          label="Gdyby tak kupować zawsze"
          value={money(sum((row) => gainOf(row, kind)))}
          detail="Na miesiąc; nie wliczone do okazji, bo takiej ceny nie da się powtarzać"
        />
      </ReportStats>
    )
  }
  return (
    <ReportStats>
      <StatTile
        label="Więcej marży na miesiąc"
        value={money(sum((row) => gainOf(row, kind)))}
        detail="Przy tej samej sprzedaży, gdyby zrobić wszystkie okazje z listy"
        tone="strong"
      />
      <StatTile
        label="Okazji"
        value={formatQuantity(rows.length)}
        detail={`z ${formatQuantity(strongCount)} mocnych artykułów sklepu`}
      />
      {kind !== 'PURCHASE' && (
        <StatTile
          label="Z podwyżek cen"
          value={money(sum((row) => row.raise?.monthlyGain ?? 0))}
          detail="Sprzedaż poza promocją × wyższa cena netto"
        />
      )}
      {kind !== 'RAISE' && (
        <StatTile
          label="Z tańszego zakupu"
          value={money(sum((row) => purchaseIn(row, kind)?.monthlyGain ?? 0))}
          detail="Sprzedaż × różnica ceny zakupu"
        />
      )}
    </ReportStats>
  )
}

function EvidenceChips({ evidence }: { evidence: OpportunityEvidence[] }) {
  return (
    <div className="mt-1 flex flex-wrap gap-1">
      {evidence.map((item) => (
        <span key={item} className="rounded-md bg-muted px-1.5 py-0.5 text-xs font-medium">
          {EVIDENCE[item]}
        </span>
      ))}
    </div>
  )
}

function OpportunityCell({ row, kind }: { row: OpportunityRow; kind: Kind }) {
  const raise = kind !== 'PURCHASE' && kind !== 'ONE_OFF' ? row.raise : null
  const purchase = kind !== 'RAISE' ? purchaseIn(row, kind) : null
  const lower = kind === 'LOWER' ? row.lower : null
  return (
    <div className="grid gap-2">
      {lower && (
        <div>
          <div className="flex items-center gap-1.5 font-medium tabular-nums">
            <TrendingDownIcon className="size-4 shrink-0 text-amber-700 dark:text-amber-400" />
            {money(lower.price)} → {money(lower.suggestedPrice)}
          </div>
          <div className="mt-0.5 text-xs text-muted-foreground tabular-nums">
            sprzedaż {formatQuantity(lower.quantityNow)} → ok. {formatQuantity(lower.quantityExpected)} szt./mies.
          </div>
          <EvidenceChips evidence={lower.evidence} />
        </div>
      )}
      {raise && (
        <div>
          <div className="flex items-center gap-1.5 font-medium tabular-nums">
            <TrendingUpIcon className="size-4 shrink-0 text-emerald-700 dark:text-emerald-400" />
            {money(raise.price)} → {money(raise.suggestedPrice)}
          </div>
          <EvidenceChips evidence={raise.evidence} />
        </div>
      )}
      {purchase && (
        <div>
          <div className="flex items-center gap-1.5 font-medium tabular-nums">
            <TruckIcon className="size-4 shrink-0 text-sky-700 dark:text-sky-400" />
            {money(purchase.ours.price)} → {money(purchase.offer.price)} netto
          </div>
          <div className="mt-0.5 text-xs text-pretty text-muted-foreground">
            {purchase.offer.ourStore ? 'u nas' : storeLabel(purchase.offer)}: {supplierLabel(purchase.offer)},{' '}
            {formatQuantity(purchase.offer.quantity)} szt., {formatDocumentDate(purchase.offer.date)}
            {purchase.sameSupplier && ' · do negocjacji'}
          </div>
          {purchase.offer.oneOff && (
            <span className="mt-1 inline-block rounded-md bg-amber-200 px-1.5 py-0.5 text-xs font-medium text-amber-950 dark:bg-amber-500/30 dark:text-amber-100">
              Jednorazowo: {ONE_OFF[purchase.offer.oneOff]}
            </span>
          )}
        </div>
      )}
    </div>
  )
}

/** Uzasadnienie AI: refleks w trakcie, potem tekst wyłania się z niego (przy ograniczonym ruchu samo przenikanie). */
function NoteCell({
  note,
  pending,
  aiAvailable,
  fallback,
}: {
  note: OpportunityNote | null
  pending: boolean
  aiAvailable: boolean
  fallback: OpportunityConfidence
}) {
  if (note) {
    const confidence = CONFIDENCE[note.confidence]
    return (
      <div className="grid gap-1 animate-in duration-300 ease-out fade-in-0 slide-in-from-bottom-1 motion-reduce:slide-in-from-bottom-0">
        <div className="flex items-start gap-2">
          <span
            className={cn('mt-0.5 shrink-0 rounded-md px-1.5 py-0.5 text-xs font-medium', confidence.className)}
            title="Ocena AI"
          >
            {confidence.label}
          </span>
          <p className="text-pretty">{note.why}</p>
        </div>
        {note.caution && (
          <p className="flex items-start gap-1.5 text-xs text-amber-800 dark:text-amber-300">
            <TriangleAlertIcon className="mt-px size-3.5 shrink-0" />
            {note.caution}
          </p>
        )}
      </div>
    )
  }
  if (pending) {
    return (
      <div className="grid gap-1.5" aria-label="AI przygotowuje uzasadnienie">
        <div className="flex items-center gap-1.5 text-xs text-muted-foreground">
          <SparklesIcon className="size-3.5" />
          AI analizuje…
        </div>
        <div className="loading-shimmer h-3 w-full rounded" />
        <div className="loading-shimmer h-3 w-2/3 rounded" />
      </div>
    )
  }
  const confidence = CONFIDENCE[fallback]
  return (
    <div className="flex items-start gap-2 text-muted-foreground">
      <span className={cn('shrink-0 rounded-md px-1.5 py-0.5 text-xs font-medium', confidence.className)}>
        {confidence.label}
      </span>
      <span className="text-xs">
        {aiAvailable ? 'Uzasadnienie pojawi się za chwilę' : 'Model AI nie jest skonfigurowany'}
      </span>
    </div>
  )
}

/** Szczegóły wiersza: sprzedaż w miesiącach, ceny w sklepach i dostawy. Kolumny tylko, gdy jest na nie miejsce. */
function Details({
  row,
  kind,
  storeId,
  ourStore,
}: {
  row: OpportunityRow
  kind: Kind
  storeId: string
  ourStore: OpportunityStore | undefined
}) {
  const { raise, lower, strength } = row
  const purchase = kind === 'LOWER' ? null : row.purchase
  const priced = lower ?? raise
  const change = priced?.history ?? null
  return (
    <div className="@container animate-in duration-200 ease-out fade-in-0 slide-in-from-top-1 motion-reduce:slide-in-from-top-0">
      <div className="grid gap-6 px-4 py-4 @3xl:grid-cols-2 @6xl:grid-cols-[minmax(0,1.1fr)_minmax(0,0.9fr)_minmax(0,1.3fr)]">
        <section className="grid min-w-0 content-start gap-2">
          <h3 className="text-xs font-medium text-muted-foreground">Sprzedaż w pełnych miesiącach</h3>
          <MonthChart
            months={row.months}
            change={change}
            conclusion={conclusion(row, change)}
            tone={lower ? 'bad' : 'good'}
          />
        </section>

        <section className="grid min-w-0 content-start gap-2">
          <h3 className="text-xs font-medium text-muted-foreground">Cena sprzedaży w sklepach</h3>
          {priced && ourStore ? (
            <StorePrices
              ourStore={ourStore}
              ourPrice={priced.price}
              ourQuantity={strength.quantityPerMonth}
              ourDemand={lower?.ourDemand ?? null}
              prices={priced.stores}
              cheaperIsBetter={lower != null}
            />
          ) : (
            <p className="text-sm text-muted-foreground">Brak porównania cen sprzedaży.</p>
          )}
          {lower && (
            <div className="mt-2 grid gap-1.5">
              <Fact label="Po obniżce" value={`${money(lower.price)} → ${money(lower.suggestedPrice)}`} strong />
              <Fact
                label="Sprzedaż bez promocji"
                value={`${formatQuantity(lower.quantityNow)} → ${formatQuantity(lower.quantityExpected)} szt./mies.`}
              />
              <Fact
                label="Marża"
                value={`${formatPercent(lower.marginNow) || '–'} → ${formatPercent(lower.marginAfter) || '–'}`}
              />
              <Fact
                label="Marża zł na miesiąc"
                value={`${lower.monthlyGain >= 0 ? '+' : ''}${money(lower.monthlyGain)}`}
                tone={lower.monthlyGain >= 0 ? 'good' : 'bad'}
              />
              <p className="text-xs text-pretty text-muted-foreground">
                {lower.monthlyGain >= 0
                  ? 'Odzyskana sprzedaż z nawiązką pokryje niższą marżę na sztuce.'
                  : 'Obniżka nie zwróci marży: warto tylko, jeśli artykuł ściąga klientów do sklepu.'}
              </p>
            </div>
          )}
          {raise && (
            <div className="mt-2 grid gap-1.5">
              <Fact label="Proponowana cena" value={`${money(raise.price)} → ${money(raise.suggestedPrice)}`} strong />
              <Fact
                label="Marża"
                value={`${formatPercent(raise.marginNow) || '–'} → ${formatPercent(raise.marginAfter) || '–'}`}
                detail={raise.requiredMargin != null ? `wymagana ${formatPercent(raise.requiredMargin)}` : undefined}
              />
            </div>
          )}
        </section>

        <section className="grid min-w-0 content-start gap-2 @3xl:col-span-2 @6xl:col-span-1">
          <h3 className="text-xs font-medium text-muted-foreground">Cena zakupu netto: ostatnie dostawy</h3>
          {purchase ? (
            <>
              <Deliveries storeId={storeId} purchase={purchase} />
              <p className="text-xs text-pretty text-muted-foreground">
                {purchase.oneOff
                  ? 'Taniej było tylko jednorazowo: zapytaj dostawcę, czy powtórzy taką ofertę, ale nie licz na tę cenę stale.'
                  : purchase.sameSupplier
                    ? 'Ten sam dostawca sprzedaje taniej innemu sklepowi: warto negocjować cenę.'
                    : 'Inny dostawca, aktualna cena z ostatnich tygodni: warto zamówić u niego albo negocjować.'}
              </p>
            </>
          ) : (
            <p className="text-sm text-muted-foreground">Nikt nie kupuje tego teraz wyraźnie taniej.</p>
          )}
        </section>
      </div>
    </div>
  )
}

/** Wniosek z wykresu w jednym zdaniu, żeby nie trzeba go było odczytywać. */
function conclusion(row: OpportunityRow, change: OpportunityPriceChange | null) {
  if (change) {
    const prices = `${money(change.priceBefore)} → ${money(change.priceAfter)}`
    const sales = `${formatQuantity(change.quantityBefore)} → ${formatQuantity(change.quantityAfter)} szt./mies.`
    return change.held
      ? `Po podwyżce w ${monthLabel(change.month)} (${prices}) sprzedaż się utrzymała: ${sales}.`
      : `Po podwyżce w ${monthLabel(change.month)} (${prices}) sprzedaż spadła: ${sales}.`
  }
  const recent = row.months.slice(-3)
  const average = recent.reduce((total, month) => total + month.quantity, 0) / Math.max(recent.length, 1)
  const trend = row.strength.trend
  const change3 =
    trend == null
      ? ''
      : trend === 0
        ? ', tyle samo co we wcześniejszych 3 miesiącach'
        : `, o ${formatQuantity(Math.abs(trend))}% ${trend > 0 ? 'więcej' : 'mniej'} niż we wcześniejszych 3 miesiącach`
  return `Ostatnie 3 miesiące: średnio ${formatQuantity(Math.round(average))} szt. na miesiąc${change3}.`
}

/**
 * Sprzedaż miesięcy jako słupki z liczbą sztuk nad każdym i miesiącem pod nim; pod spodem typowa cena, pokazana tylko
 * przy zmianie, więc od razu widać, kiedy cena się zmieniła i co stało się potem ze sprzedażą.
 */
function MonthChart({
  months,
  change,
  conclusion: text,
  tone,
}: {
  months: OpportunityMonth[]
  change: OpportunityPriceChange | null
  conclusion: string
  /** Miesiąc podwyżki: zielony, gdy sprzedaż ją zniosła, bursztynowy, gdy po niej spadła. */
  tone: 'good' | 'bad'
}) {
  const max = Math.max(...months.map((month) => month.quantity), 1)
  const columns = months.map((month, index) => {
    const previous = months
      .slice(0, index)
      .reverse()
      .find((earlier) => earlier.price != null)?.price
    const changed = month.price != null && previous != null && Math.abs(month.price - previous) >= 0.01
    return { month, showPrice: month.price != null && (previous == null || changed), changed }
  })
  const afterChange = (month: string) => change != null && month >= change.month
  return (
    <figure className="grid gap-2">
      <figcaption className="text-sm text-pretty">{text}</figcaption>
      <div
        className="grid items-end gap-x-0.5 text-center text-[0.6875rem] leading-tight tabular-nums"
        style={{ gridTemplateColumns: `repeat(${Math.max(columns.length, 1)}, minmax(0, 1fr))` }}
        role="img"
        aria-label={`Sprzedaż w miesiącach: ${months.map((month) => `${monthLabel(month.month)} ${Math.round(month.quantity)} szt.`).join(', ')}`}
      >
        {columns.map(({ month }) => (
          <span key={`q${month.month}`} className="truncate text-muted-foreground">
            {Math.round(month.quantity)}
          </span>
        ))}
        {columns.map(({ month }) => (
          <div key={`b${month.month}`} className="flex h-20 items-end justify-center">
            <div
              className={cn(
                'w-full max-w-6 rounded-t-sm',
                month.month === change?.month
                  ? tone === 'good'
                    ? 'bg-emerald-500 dark:bg-emerald-400'
                    : 'bg-amber-500 dark:bg-amber-400'
                  : afterChange(month.month)
                    ? 'bg-foreground/35'
                    : 'bg-foreground/20',
              )}
              style={{ height: `${Math.max((month.quantity / max) * 100, month.quantity > 0 ? 3 : 0)}%` }}
              title={`${monthLabel(month.month)}: ${formatQuantity(month.quantity)} szt.${month.price != null ? `, ${formatMoney(month.price)} zł` : ''}`}
            />
          </div>
        ))}
        {columns.map(({ month }, index) => (
          <span key={`m${month.month}`} className="border-t pt-1 text-muted-foreground">
            {month.month.slice(5, 7)}
            {(index === 0 || month.month.endsWith('-01')) && (
              <span className="block text-faint-foreground">’{month.month.slice(2, 4)}</span>
            )}
          </span>
        ))}
        {columns.map(({ month, showPrice, changed }) => (
          <span
            key={`p${month.month}`}
            className={cn(
              'pt-1 break-all',
              changed ? 'font-semibold text-foreground' : 'text-muted-foreground',
              !showPrice && 'invisible',
            )}
          >
            {month.price != null ? formatMoney(month.price) : '–'}
          </span>
        ))}
      </div>
      <p className="text-xs text-muted-foreground">
        Nad słupkiem sztuki w miesiącu, pod miesiącem typowa cena sprzedaży (tylko gdy się zmieniła).
      </p>
    </figure>
  )
}

/** Ceny sprzedaży sklepów obok siebie, nasz sklep pierwszy i wyróżniony kolorem, ze sprzedażą na miesiąc. */
function StorePrices({
  ourStore,
  ourPrice,
  ourQuantity,
  ourDemand,
  prices,
  cheaperIsBetter,
}: {
  ourStore: OpportunityStore
  ourPrice: number
  ourQuantity: number
  ourDemand: number | null
  prices: OpportunityStorePrice[]
  /** Przy obniżce: tańszy sklep to wskazówka (zielony), przy podwyżce: droższy. */
  cheaperIsBetter: boolean
}) {
  const withDemand = ourDemand != null
  const rows = [
    {
      key: ourStore.id,
      label: `Sklep ${ourStore.number}`,
      ours: true,
      price: ourPrice,
      quantity: ourQuantity,
      demand: ourDemand,
    },
    ...prices.map((store) => ({
      key: store.storeId,
      label: `Sklep ${store.storeNumber}`,
      ours: false,
      price: store.price,
      quantity: store.quantityPerMonth,
      demand: store.demand,
    })),
  ]
  return (
    <div className="overflow-hidden rounded-lg border">
      <table className="w-full text-sm tabular-nums">
        <thead className="bg-muted/60 text-xs text-muted-foreground">
          <tr>
            <th className="px-2.5 py-1.5 text-left font-medium">Sklep</th>
            <th className="px-2.5 py-1.5 text-right font-medium">Cena</th>
            <th className="px-2.5 py-1.5 text-right font-medium">Szt./mies.</th>
            {withDemand && (
              <th className="px-2.5 py-1.5 text-right font-medium" title="Sztuki na każde 1000 zł obrotu całego sklepu">
                Na 1000 zł obrotu
              </th>
            )}
          </tr>
        </thead>
        <tbody>
          {rows.map((store) => {
            const better = cheaperIsBetter ? store.price < ourPrice : store.price > ourPrice
            const worse = cheaperIsBetter ? store.price > ourPrice : store.price < ourPrice
            return (
              <tr key={store.key} className={cn('border-t', store.ours && OUR_STORE)}>
                <td className="px-2.5 py-1.5" title={store.ours ? ourStore.name : undefined}>
                  {store.label}
                  {store.ours && <span className="ml-1.5 text-xs font-medium opacity-80">(nasz)</span>}
                </td>
                <td
                  className={cn(
                    'px-2.5 py-1.5 text-right font-medium',
                    !store.ours && better && 'text-emerald-700 dark:text-emerald-400',
                    !store.ours && worse && 'text-red-700 dark:text-red-400',
                  )}
                >
                  {money(store.price)}
                </td>
                <td className="px-2.5 py-1.5 text-right">{formatQuantity(store.quantity)}</td>
                {withDemand && (
                  <td className="px-2.5 py-1.5 text-right">
                    {store.demand != null ? formatQuantity(store.demand) : '–'}
                  </td>
                )}
              </tr>
            )
          })}
        </tbody>
      </table>
    </div>
  )
}

/** Ostatnie dostawy sklepów z ilością i dostawcą; bon, faktura i przyjęcie otwierają się w nowej karcie. */
function Deliveries({ storeId, purchase }: { storeId: string; purchase: NonNullable<OpportunityRow['purchase']> }) {
  return (
    <ul className="grid gap-1.5">
      {purchase.deliveries.map((delivery) => {
        const role =
          delivery.documentId === purchase.ours.documentId
            ? 'nasz ostatni zakup'
            : delivery.documentId === purchase.offer.documentId
              ? 'taniej'
              : null
        return (
          <li
            key={`${delivery.storeId}:${delivery.documentId}`}
            className={cn(
              'grid gap-0.5 rounded-lg border px-2.5 py-1.5 text-xs',
              delivery.ourStore ? OUR_STORE : 'bg-card',
              delivery.documentId === purchase.offer.documentId && 'ring-2 ring-emerald-500/70',
            )}
          >
            <div className="flex flex-wrap items-baseline justify-between gap-x-2">
              <span className="font-medium">
                {storeLabel(delivery)}
                {delivery.ourStore && ' (nasz)'} · {formatDocumentDate(delivery.date)} · bon{' '}
                {bonNumber(delivery.number)}
              </span>
              <span className="text-sm font-semibold tabular-nums">{money(delivery.price)}</span>
            </div>
            <div className="flex flex-wrap items-center justify-between gap-x-2 gap-y-1">
              <span className="min-w-0 text-pretty opacity-80">
                {supplierLabel(delivery)} · {formatQuantity(delivery.quantity)} szt.
                {delivery.packFactor !== 1 && ` (opak. ${formatQuantity(delivery.packFactor)} szt.)`}
              </span>
              <DocumentLinks storeId={storeId} delivery={delivery} />
            </div>
            {(role || delivery.oneOff) && (
              <div className="flex flex-wrap gap-1">
                {role && <span className="rounded bg-foreground/10 px-1.5 font-medium">{role}</span>}
                {delivery.oneOff && (
                  <span className="rounded bg-amber-200 px-1.5 font-medium text-amber-950 dark:bg-amber-500/30 dark:text-amber-100">
                    jednorazowo: {ONE_OFF[delivery.oneOff]}
                  </span>
                )}
              </div>
            )}
          </li>
        )
      })}
    </ul>
  )
}

function DocumentLinks({ storeId, delivery }: { storeId: string; delivery: OpportunityDelivery }) {
  const open = (kind: 'delivery-note' | 'invoice') =>
    openPdfInTab(purchasePriceFilePath(storeId, delivery.storeId, delivery.documentId, kind)).catch((error) =>
      toast.error(
        error instanceof ApiError
          ? error.message
          : kind === 'invoice'
            ? 'Nie udało się otworzyć faktury'
            : 'Nie udało się otworzyć bonu',
      ),
    )
  return (
    <span className="-my-0.5 flex shrink-0">
      <Button
        variant="ghost"
        size="icon-xs"
        disabled={!delivery.invoiceId}
        aria-label={delivery.invoiceId ? `Faktura ${delivery.invoiceNumber ?? ''}` : 'Brak faktury KSeF'}
        title={delivery.invoiceId ? `Faktura ${delivery.invoiceNumber ?? ''} (nowa karta)` : 'Brak faktury KSeF'}
        onClick={() => void open('invoice')}
      >
        <FileTextIcon />
      </Button>
      <Button
        variant="ghost"
        size="icon-xs"
        aria-label="Bon dostawy"
        title="Bon dostawy (nowa karta)"
        onClick={() => void open('delivery-note')}
      >
        <ReceiptTextIcon />
      </Button>
      <Button
        variant="ghost"
        size="icon-xs"
        aria-label="Otwórz przyjęcie"
        title="Przyjęcie w aplikacji (nowa karta)"
        render={
          <a
            href={inStore(documentPaths.document('PZ', delivery.documentId), delivery.storeId)}
            target="_blank"
            rel="noopener noreferrer"
          />
        }
      >
        <SquareArrowOutUpRightIcon />
      </Button>
    </span>
  )
}

function Fact({
  label,
  value,
  detail,
  strong,
  tone,
}: {
  label: string
  value: string
  detail?: string
  strong?: boolean
  tone?: 'good' | 'bad'
}) {
  return (
    <div className="flex flex-wrap items-baseline justify-between gap-x-3 text-sm">
      <span className="min-w-0 text-muted-foreground">
        {label}
        {detail && <span className="ml-1.5 text-xs">{detail}</span>}
      </span>
      <span
        className={cn(
          'shrink-0 tabular-nums',
          strong && 'font-semibold',
          tone === 'good' && 'text-emerald-700 dark:text-emerald-400',
          tone === 'bad' && 'text-red-700 dark:text-red-400',
        )}
      >
        {value}
      </span>
    </div>
  )
}

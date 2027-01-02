import { createContext, type ReactNode, useContext, useState } from 'react'
import { ChevronRightIcon, Columns2Icon, InfoIcon, Link2Icon } from 'lucide-react'

import { SegmentedField, SelectField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { ArticleLinkDialog } from '@/features/article-links/ArticleLinkDialog'
import { useCanAny, useMe } from '@/features/auth/api'
import { LINKING_MODULES } from '@/features/sales/modules'
import { formatMoney, formatPercent, formatQuantity } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { useSalesReportsOverview } from '@/features/sales/api'
import { ArticleSalesPanel } from '@/features/sales/SalesChartDialog'
import { useCurrentStore } from '@/features/stores/current-store'
import {
  type MarginGapArticle,
  type MarginGapBasis,
  type MarginGapGroup,
  type MarginGapPurchase,
  type MarginGapQuery,
  type MarginGapReason,
  type MarginGapShelf,
  useMarginGap,
} from '@/features/sales/margin-gap-api'
import { barClass, displayCode, LEVEL_STYLES, type NomenclatureLevel } from '@/features/sales/nomenclature-levels'
import type { DateRange } from '@/features/sales/periods'
import type { CounterStoreOption } from '@/lib/types'
import { addDays, todayIso } from '@/lib/dates'
import { cn } from '@/lib/utils'

/** Ustawienia widoku w adresie strony po polsku. */
const REASON_PARAMS: Record<MarginGapReason, string> = {
  PRICE: 'cena',
  COST: 'zakup',
  PROMOTION: 'promocja',
  LOSSES: 'straty',
  OTHER: 'inne',
}

const REASONS: Record<MarginGapReason, { label: string; short: string; className: string; hint: string }> = {
  PRICE: {
    label: 'Sprzedajemy taniej',
    short: 'Cena sprzedaży',
    className: 'bg-orange-200 text-orange-950 dark:bg-orange-900/70 dark:text-orange-50',
    hint: 'Nasza średnia cena sprzedaży brutto za sztukę jest niższa o co najmniej 2%.',
  },
  COST: {
    label: 'Kupujemy drożej',
    short: 'Zakup',
    className: 'bg-fuchsia-200 text-fuchsia-950 dark:bg-fuchsia-900/70 dark:text-fuchsia-50',
    hint: 'Nasza ostatnia cena zakupu (przyjęcie PZ) jest wyższa o co najmniej 2%; bez przyjęć w obu sklepach koszt FIFO za sztukę.',
  },
  PROMOTION: {
    label: 'Więcej w promocji',
    short: 'Promocja',
    className: 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-50',
    hint: 'Sprzedajemy taniej, bo u nas co najmniej o 10 p.p. więcej sztuk zeszło w dniach promocji (lista, gazetka, MEA, cena poniżej zwykłej).',
  },
  LOSSES: {
    label: 'Większe straty',
    short: 'Straty',
    className: 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-50',
    hint: 'Likwidacje to u nas co najmniej o 1 p.p. sprzedaży brutto więcej.',
  },
  OTHER: {
    label: 'Inny powód',
    short: 'Inny',
    className: 'bg-zinc-200 text-zinc-900 dark:bg-zinc-700 dark:text-zinc-50',
    hint: 'Cena i zakup podobne: sprawdź stawkę VAT, rozbicie na EAN-y albo pojedyncze dni.',
  },
}

const GAP_OPTIONS = ['1', '2', '3', '5', '10']
const QUANTITY_OPTIONS = ['1', '5', '10', '20', '50', '100']
const SALE_OPTIONS = ['0', '50', '100', '250', '500', '1000']

const points = new Intl.NumberFormat('pl-PL', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
const whole = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 0, useGrouping: true })

/** Różnica w punktach procentowych ze znakiem. */
function pointsLabel(value: number | null | undefined) {
  if (value == null) return '–'
  return `${value > 0 ? '+' : ''}${points.format(value)} p.p.`
}

/** Różnica marży: gorzej mocno czerwono, lepiej zielono (od pół punktu). */
function gapClass(value: number | null | undefined) {
  if (value == null) return ''
  if (value <= -0.5) return 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-50'
  if (value >= 0.5) return 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-50'
  return 'bg-muted'
}

function signedPercent(value: number | null | undefined) {
  if (value == null) return '–'
  return `${value > 0 ? '+' : ''}${points.format(value)}%`
}

function zloty(value: number | null | undefined) {
  return value == null ? '–' : `${whole.format(Math.round(value))} zł`
}

type Settings = {
  basis: MarginGapBasis
  worseOnly: boolean
  minGap: number
  minQuantity: number
  minSale: number
  reason: MarginGapReason | null
}

function readSettings(params: URLSearchParams): Settings {
  const number = (key: string, fallback: number, allowed: string[]) => {
    const value = params.get(key)
    return value != null && allowed.includes(value) ? Number(value) : fallback
  }
  return {
    basis: params.get('podstawa') === 'po-stratach' ? 'AFTER_LOSSES' : 'SALES',
    worseOnly: params.get('gorsze') !== 'nie',
    minGap: number('prog', 3, GAP_OPTIONS),
    minQuantity: number('min_ilosc', 10, QUANTITY_OPTIONS),
    minSale: number('min_sprzedaz', 100, SALE_OPTIONS),
    reason:
      (Object.keys(REASON_PARAMS) as MarginGapReason[]).find((key) => REASON_PARAMS[key] === params.get('powod')) ??
      null,
  }
}

type Update = (changes: Record<string, string | string[] | null>) => void

/**
 * Rozwinięte grupy całego drzewa (kod rejonu, rodziny, podrodziny; „brak” = bez nomenklatury). Trzymane nad drzewem,
 * żeby zwinięcie rejonu i ponowne rozwinięcie zostawiało jego rodziny i podrodziny tak, jak były.
 */
type OpenGroupsState = { has: (key: string) => boolean; set: (key: string, open: boolean) => void }

const OpenGroups = createContext<OpenGroupsState>({ has: () => false, set: () => {} })

function useOpenGroups(): OpenGroupsState {
  const [keys, setKeys] = useState<ReadonlySet<string>>(() => new Set())
  return {
    has: (key) => keys.has(key),
    set: (key, open) =>
      setKeys((current) => {
        const next = new Set(current)
        if (open) next.add(key)
        else next.delete(key)
        return next
      }),
  }
}

/**
 * Gorsza marża wobec innego sklepu: ten sam okres w obu sklepach. Rejon rozwija się w rodziny, podrodziny i artykuły,
 * od pozycji, na których tracimy najwięcej. Przy grupie rozbicie różnicy marży % (te same artykuły, udział, artykuły
 * tylko w jednym sklepie), przy artykule powód (cena, zakup, promocja, straty) i stan dziś w obu sklepach.
 */
export function MarginGapView({
  storeId,
  period,
  other,
  filter,
  params,
  update,
}: {
  storeId: string
  period: DateRange
  other: CounterStoreOption
  filter: string[]
  params: URLSearchParams
  update: Update
}) {
  const settings = readSettings(params)
  // Klucz zapytania porównuje się po treści, więc nowy obiekt przy każdym renderze niczego nie pobiera od nowa.
  const query: MarginGapQuery = { period, compareStore: other.id, nomenclatures: filter, ...settings }
  const top = useMarginGap(storeId, query, '')
  // Inne ustawienia: na ekranie są jeszcze liczby poprzednich, a nowe się liczą.
  const refreshing = top.isPlaceholderData && top.isFetching
  const openGroups = useOpenGroups()

  return (
    <div className="space-y-3">
      <Card className="gap-0 overflow-hidden p-0">
        <Row label="Marża">
          <SegmentedField
            label="Marża"
            options={[
              { value: 'SALES', label: 'Marża sprzedaży' },
              { value: 'AFTER_LOSSES', label: 'Po stratach' },
            ]}
            value={settings.basis}
            onChange={(next) => update({ podstawa: next === 'AFTER_LOSSES' ? 'po-stratach' : null })}
          />
          <SegmentedField
            label="Pokaż"
            options={[
              { value: 'worse', label: 'Gorsza marża' },
              { value: 'all', label: 'Wszystko' },
            ]}
            value={settings.worseOnly ? 'worse' : 'all'}
            onChange={(next) => update({ gorsze: next === 'all' ? 'nie' : null })}
          />
        </Row>
        <Row label="Gorsza o">
          <SelectField
            label="Marża niższa o co najmniej"
            options={GAP_OPTIONS.map((value) => ({ value, label: `${value} p.p.` }))}
            value={String(settings.minGap)}
            onChange={(value) => update({ prog: value === '3' ? null : value })}
            className="w-full sm:w-52"
          />
          <SelectField
            label="Sprzedaliśmy co najmniej"
            options={QUANTITY_OPTIONS.map((value) => ({ value, label: `${value} szt.` }))}
            value={String(settings.minQuantity)}
            onChange={(value) => update({ min_ilosc: value === '10' ? null : value })}
            className="w-full sm:w-52"
          />
          <SelectField
            label="Sprzedaż brutto co najmniej"
            options={SALE_OPTIONS.map((value) => ({ value, label: value === '0' ? 'Bez progu' : `${value} zł` }))}
            value={String(settings.minSale)}
            onChange={(value) => update({ min_sprzedaz: value === '100' ? null : value })}
            className="w-full sm:w-52"
          />
        </Row>
        <Row label="Powód">
          <SegmentedField
            label="Powód"
            options={[
              { value: 'ALL', label: 'Wszystkie' },
              ...(
                [
                  'PRICE',
                  'COST',
                  'PROMOTION',
                  ...(settings.basis === 'AFTER_LOSSES' ? ['LOSSES'] : []),
                  'OTHER',
                ] as MarginGapReason[]
              ).map((reason) => ({ value: reason, label: REASONS[reason].label })),
            ]}
            value={settings.reason ?? 'ALL'}
            onChange={(next) => update({ powod: next === 'ALL' ? null : REASON_PARAMS[next as MarginGapReason] })}
          />
        </Row>
      </Card>

      {top.isPending ? (
        <LoadingPanel className="h-96 rounded-xl" label="Liczę marże obu sklepów, to może potrwać do pół minuty…" />
      ) : top.isError ? (
        <Card className="p-4 text-sm text-destructive">Nie udało się policzyć porównania marży.</Card>
      ) : (
        <div className="relative space-y-3" aria-busy={refreshing}>
          {refreshing && <RefreshingBadge />}
          <div className={cn('space-y-3 transition-opacity', refreshing && 'pointer-events-none opacity-50')}>
            <SummaryTiles total={top.data.total} other={other} basis={settings.basis} />
            {top.data.total.leafletArticles > 0 && (
              <p className="rounded-lg bg-muted px-3 py-2 text-sm text-muted-foreground">
                {top.data.total.leafletArticles} art. było w okresie w gazetce (gazetka sklepu albo MEA): sprzedaż z dni
                gazetki nie wchodzi do porównania, bo marża jest wtedy celowo niższa, a zakup wyrówna baza ceną cesji.
                Pozostałe dni tych artykułów porównujemy normalnie.
              </p>
            )}
            {(top.data.ourLastSaleDate ?? '') < period.to || (top.data.theirLastSaleDate ?? '') < period.to ? (
              <p className="rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/70 dark:text-amber-50">
                Okres sięga dalej niż wgrana sprzedaż: u nas do {top.data.ourLastSaleDate ?? '–'}, w sklepie{' '}
                {other.number} do {top.data.theirLastSaleDate ?? '–'}. Porównanie liczy tylko wgrane dni.
              </p>
            ) : null}
            {/* Tabela ma szerokość swoich kolumn: na szerokim ekranie liczby nie rozjeżdżają się po całej stronie. */}
            <Card className="w-fit max-w-full gap-0 overflow-x-auto p-0">
              <Table className="w-auto text-sm">
                <TableHeader>
                  <TableRow>
                    <TableHead className="min-w-52">Pozycja</TableHead>
                    <TableHead className="text-right">Marża u nas</TableHead>
                    <TableHead className="text-right">Sklep {other.number}</TableHead>
                    <TableHead className="text-right">Różnica</TableHead>
                    <TableHead className="min-w-96 min-[115rem]:min-w-100">
                      {settings.worseOnly ? 'Dlaczego' : 'Skąd różnica'}
                    </TableHead>
                    <TableHead
                      className="text-right"
                      title="Ile więcej zarobilibyśmy przy naszej sprzedaży na ich cenach i kosztach; pod spodem gorsze artykuły i ich powody"
                    >
                      Do odzyskania
                    </TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  <OpenGroups.Provider value={openGroups}>
                    <LevelRows storeId={storeId} query={query} other={other} parent="" depth={0} initial={top.data} />
                  </OpenGroups.Provider>
                </TableBody>
              </Table>
              {top.data.groups.length === 0 && (
                <p className="p-4 text-sm text-muted-foreground">
                  {settings.worseOnly
                    ? 'Żaden artykuł nie ma marży gorszej o tyle punktów przy tych progach.'
                    : 'Brak sprzedaży w okresie.'}
                </p>
              )}
            </Card>
          </div>
        </div>
      )}
    </div>
  )
}

/** Przy zmianie ustawień zostają poprzednie liczby (przygaszone), a nad nimi napis, że liczymy od nowa. */
function RefreshingBadge() {
  return (
    <div
      role="status"
      aria-live="polite"
      className="sticky top-[calc(var(--chrome-top)+1.5rem)] z-20 flex justify-center"
    >
      <span className="glass-float flex items-center gap-2.5 rounded-full px-4 py-2 text-sm">
        <span
          aria-hidden
          className="loading-spinner size-4 rounded-full border-2 border-current border-r-transparent"
        />
        Przeliczam…
      </span>
    </div>
  )
}

function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="flex flex-col gap-2 border-b px-4 py-3 last:border-b-0 sm:flex-row sm:items-center sm:gap-0">
      <span className="shrink-0 text-xs font-medium text-muted-foreground sm:w-24">{label}</span>
      <div className="flex min-w-0 flex-1 flex-wrap items-center gap-2">{children}</div>
    </div>
  )
}

const DECOMPOSITION: { key: keyof NonNullable<MarginGapGroup['decomposition']>; label: string; hint: string }[] = [
  {
    key: 'samePoints',
    label: 'Te same artykuły',
    hint: 'Gorsza albo lepsza marża na artykułach sprzedanych w obu sklepach. Tu się reaguje: cena, zakup, promocje.',
  },
  {
    key: 'mixPoints',
    label: 'Udział artykułów',
    hint: 'U nas lepiej schodzą artykuły o innej marży niż u nich. To asortyment i ekspozycja, nie ceny.',
  },
  {
    key: 'oursOnlyPoints',
    label: 'Tylko u nas',
    hint: 'Artykuły, których drugi sklep nie sprzedał, wobec ich średniej marży.',
  },
  {
    key: 'theirsOnlyPoints',
    label: 'Tylko u nich',
    hint: 'Artykuły, których my nie sprzedaliśmy: podnoszą albo obniżają ich marżę.',
  },
]

function SummaryTiles({
  total,
  other,
  basis,
}: {
  total: MarginGapGroup
  other: CounterStoreOption
  basis: MarginGapBasis
}) {
  const worse = total.worse
  return (
    <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-4">
      <Card className="gap-1 p-4">
        <span className="text-xs text-muted-foreground">
          {basis === 'AFTER_LOSSES' ? 'Marża po stratach' : 'Marża sprzedaży'} · od brutto
        </span>
        <span className="text-3xl font-semibold tabular-nums">{formatPercent(total.ours.marginPercent)}</span>
        <span className="text-sm text-muted-foreground tabular-nums">
          sklep {other.number}: {formatPercent(total.theirs.marginPercent)}
        </span>
        <span
          className={cn(
            'mt-1 w-fit rounded-md px-2 py-0.5 text-sm font-semibold tabular-nums',
            gapClass(total.gapPoints),
          )}
        >
          {pointsLabel(total.gapPoints)}
        </span>
      </Card>
      <Card className="gap-2 p-4 md:col-span-1 xl:col-span-2">
        <span className="text-xs text-muted-foreground">Skąd różnica (sumuje się do całej różnicy)</span>
        {total.decomposition ? (
          <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
            {DECOMPOSITION.map((part) => (
              <div key={part.key} title={part.hint} className="rounded-md border px-2 py-1.5">
                <div className="text-xs text-muted-foreground">{part.label}</div>
                <div
                  className={cn(
                    'mt-0.5 w-fit rounded px-1.5 font-semibold tabular-nums',
                    gapClass(total.decomposition![part.key]),
                  )}
                >
                  {pointsLabel(total.decomposition![part.key])}
                </div>
              </div>
            ))}
          </div>
        ) : (
          <span className="text-sm text-muted-foreground">Brak sprzedaży w jednym ze sklepów.</span>
        )}
      </Card>
      <Card className="gap-1 p-4">
        <span className="text-xs text-muted-foreground">Artykuły z gorszą marżą</span>
        <span className="text-3xl font-semibold tabular-nums">{worse.articles}</span>
        <span className="text-sm tabular-nums">do odzyskania {zloty(worse.lostMargin)}</span>
        <ReasonCounts worse={worse} className="mt-1" />
      </Card>
    </div>
  )
}

function ReasonCounts({ worse, className }: { worse: MarginGapGroup['worse']; className?: string }) {
  const counts: [MarginGapReason, number][] = [
    ['PRICE', worse.price],
    ['COST', worse.cost],
    ['PROMOTION', worse.promotion],
    ['LOSSES', worse.losses],
    ['OTHER', worse.other],
  ]
  return (
    <div className={cn('flex flex-wrap gap-1', className)}>
      {counts
        .filter(([, count]) => count > 0)
        .map(([reason, count]) => (
          <span
            key={reason}
            title={REASONS[reason].hint}
            className={cn('rounded px-1.5 py-0.5 text-xs font-medium', REASONS[reason].className)}
          >
            {REASONS[reason].short} {count}
          </span>
        ))}
    </div>
  )
}

const LEVELS: NomenclatureLevel[] = ['REGION', 'FAMILY', 'SUBFAMILY']

/** Jeden poziom drzewa: grupy (rozwijane) albo artykuły. {@code initial} = już pobrany poziom rejonów. */
function LevelRows({
  storeId,
  query,
  other,
  parent,
  unassigned = false,
  depth,
  initial,
}: {
  storeId: string
  query: MarginGapQuery
  other: CounterStoreOption
  parent: string
  unassigned?: boolean
  depth: number
  initial?: ReturnType<typeof useMarginGap>['data']
}) {
  const level = useMarginGap(storeId, query, parent, unassigned)
  const data = level.data ?? initial
  if (!data) {
    return (
      <TableRow>
        <TableCell colSpan={6} style={{ paddingLeft: `${depth + 1}rem` }}>
          <LoadingPanel className="h-10 w-full max-w-md rounded-md" label="Wczytuję…" />
        </TableCell>
      </TableRow>
    )
  }
  if (data.articleLevel) {
    if (data.articles.length === 0) {
      return (
        <TableRow>
          <TableCell colSpan={6} className="text-muted-foreground" style={{ paddingLeft: `${depth + 1}rem` }}>
            Brak artykułów.
          </TableCell>
        </TableRow>
      )
    }
    return <ArticleRows storeId={storeId} nomenclature={parent} articles={data.articles} other={other} depth={depth} />
  }
  return (
    <>
      {data.groups.map((group) => (
        <GroupRow
          key={group.code || 'brak'}
          storeId={storeId}
          query={query}
          other={other}
          group={group}
          depth={depth}
        />
      ))}
    </>
  )
}

function GroupRow({
  storeId,
  query,
  other,
  group,
  depth,
}: {
  storeId: string
  query: MarginGapQuery
  other: CounterStoreOption
  group: MarginGapGroup
  depth: number
}) {
  const unassigned = group.code === ''
  const openKeys = useContext(OpenGroups)
  const key = unassigned ? 'brak' : group.code
  const open = openKeys.has(key)
  const setOpen = (next: boolean) => openKeys.set(key, next)
  const style = LEVEL_STYLES[LEVELS[Math.min(depth, 2)]]
  return (
    <>
      <TableRow className={cn('cursor-pointer', open ? style.open : style.row)} onClick={() => setOpen(!open)}>
        <TableCell className={cn('relative', barClass, style.bar)} style={{ paddingLeft: `${depth + 0.75}rem` }}>
          <span className="flex items-center gap-1.5">
            <ChevronRightIcon className={cn('size-4 shrink-0 transition-transform', open && 'rotate-90')} />
            <span className="font-mono text-xs text-muted-foreground">{unassigned ? '' : displayCode(group.code)}</span>
            <span className="font-medium">{unassigned ? 'Bez nomenklatury' : (group.name ?? group.code)}</span>
          </span>
        </TableCell>
        <TableCell className="text-right tabular-nums">{formatPercent(group.ours.marginPercent)}</TableCell>
        <TableCell className="text-right tabular-nums">{formatPercent(group.theirs.marginPercent)}</TableCell>
        <TableCell className="text-right">
          <span className={cn('rounded px-1.5 py-0.5 font-semibold tabular-nums', gapClass(group.gapPoints))}>
            {pointsLabel(group.gapPoints)}
          </span>
        </TableCell>
        <TableCell>
          {!query.worseOnly && group.decomposition && (
            <span className="flex flex-wrap gap-x-3 gap-y-0.5 text-xs tabular-nums">
              {DECOMPOSITION.map((part) => (
                <span key={part.key} title={part.hint}>
                  <span className="text-muted-foreground">{part.label}:</span>{' '}
                  <span
                    className={cn(
                      Math.abs(group.decomposition![part.key]) >= 0.5 && 'font-semibold',
                      group.decomposition![part.key] <= -0.5 && 'text-red-700 dark:text-red-300',
                    )}
                  >
                    {pointsLabel(group.decomposition![part.key])}
                  </span>
                </span>
              ))}
            </span>
          )}
        </TableCell>
        <TableCell className="text-right">
          <span className="block font-semibold tabular-nums">
            {group.worse.lostMargin > 0 ? zloty(group.worse.lostMargin) : '–'}
          </span>
          {/* Gorsze artykuły pod kwotą zamiast osobnej kolumny: tabela mieści się na mniejszym ekranie. */}
          <span className="mt-1 flex max-w-48 flex-wrap items-center justify-end gap-1">
            {group.worse.articles > 0 && (
              <span className="text-xs whitespace-nowrap tabular-nums">{group.worse.articles} gorszych art.</span>
            )}
            <ReasonCounts worse={group.worse} />
          </span>
        </TableCell>
      </TableRow>
      {open && (
        <LevelRows
          storeId={storeId}
          query={query}
          other={other}
          parent={unassigned ? '' : group.code}
          unassigned={unassigned}
          depth={depth + 1}
        />
      )}
    </>
  )
}

function ArticleRows({
  storeId,
  nomenclature,
  articles,
  other,
  depth,
}: {
  storeId: string
  /** Pozycja nomenklatury, w której są artykuły. */
  nomenclature: string
  articles: MarginGapArticle[]
  other: CounterStoreOption
  depth: number
}) {
  const canLink = useCanAny(LINKING_MODULES, 'EDIT')
  const current = useCurrentStore()
  const ourStore = { id: storeId, number: current?.number ?? '', name: current?.name ?? '' }
  const [linking, setLinking] = useState<MarginGapArticle | null>(null)
  // Artykuły bez pary w tej samej pozycji nomenklatury: kandydaci do połączenia.
  const theirsOnly = articles.filter((article) => !article.itm8 && article.theirItm8)
  const oursOnly = articles.filter((article) => article.itm8 && !article.theirItm8)
  return (
    <>
      {articles.map((article) => (
        <ArticleRow
          key={article.key}
          article={article}
          other={other}
          depth={depth}
          onLink={
            canLink && !(article.itm8 && article.theirItm8) && (article.itm8 ? theirsOnly : oursOnly).length > 0
              ? () => setLinking(article)
              : undefined
          }
        />
      ))}
      {linking && (
        <ArticleLinkDialog
          storeId={storeId}
          open
          onOpenChange={(open) => !open && setLinking(null)}
          canEdit={canLink}
          source={
            linking.itm8
              ? {
                  store: ourStore,
                  item: { itm8: linking.itm8, name: linking.name, brand: linking.brand, nomenclature },
                }
              : {
                  store: other,
                  item: { itm8: linking.theirItm8!, name: linking.name, brand: linking.brand, nomenclature },
                }
          }
          linked={[]}
          targets={[
            linking.itm8
              ? {
                  store: other,
                  candidates: theirsOnly.map((item) => ({
                    itm8: item.theirItm8!,
                    name: item.name,
                    brand: item.brand,
                    nomenclature,
                  })),
                }
              : {
                  store: ourStore,
                  candidates: oursOnly.map((item) => ({
                    itm8: item.itm8!,
                    name: item.name,
                    brand: item.brand,
                    nomenclature,
                  })),
                },
          ]}
        />
      )}
    </>
  )
}

function ArticleRow({
  article,
  other,
  depth,
  onLink,
}: {
  article: MarginGapArticle
  other: CounterStoreOption
  depth: number
  onLink?: () => void
}) {
  const statsItm8 = article.itm8 ?? null
  return (
    <TableRow
      className={cn(
        // Treść u góry wiersza, nie wyśrodkowana wobec wysokiej tabeli „Dlaczego”.
        '[&>td]:align-top',
        article.worse && 'bg-red-50/70 dark:bg-red-950/30',
        article.earnsMore && 'bg-emerald-50/70 dark:bg-emerald-950/30',
      )}
    >
      <TableCell style={{ paddingLeft: `${depth + 0.75}rem` }}>
        <div className="flex items-start gap-1.5">
          {statsItm8 && (
            <ArticleStatsButton
              article={{ itm8: statsItm8, name: article.name, ean: article.ean, brand: article.brand }}
            />
          )}
          <BothCardsButton article={article} other={other} />
          <div className="min-w-0">
            <div className="font-medium">
              {article.name ?? article.key}
              {article.brand && <span className="ml-1 font-normal text-muted-foreground">{article.brand}</span>}
            </div>
            <div
              className="font-mono text-xs text-muted-foreground"
              title={[
                article.itm8 && `ITM8 u nas: ${article.itm8}`,
                article.theirItm8 && `ITM8 w ${other.number}: ${article.theirItm8}`,
              ]
                .filter(Boolean)
                .join('\n')}
            >
              {article.ean ?? article.itm8 ?? article.theirItm8 ?? '–'}
            </div>
            {article.earnsMore && (
              <div className="mt-1">
                <span
                  title="Marża % niższa niż w drugim sklepie, ale marża w zł (wobec sprzedaży całego sklepu) nie niższa: niższa cena się opłaca. Nie liczy się do gorszej marży ani do kwoty do odzyskania."
                  className="rounded bg-emerald-200 px-1.5 py-0.5 text-xs font-medium text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-50"
                >
                  Taniej, ale zarabiamy więcej
                </span>
              </div>
            )}
            {article.reasons.length > 0 && (
              <div className="mt-1 flex flex-wrap gap-1">
                {article.reasons.map((reason) => (
                  <span
                    key={reason}
                    title={REASONS[reason].hint}
                    className={cn('rounded px-1.5 py-0.5 text-xs font-medium', REASONS[reason].className)}
                  >
                    {REASONS[reason].label}
                  </span>
                ))}
              </div>
            )}
            {(article.ourLeafletQuantity !== 0 || article.theirLeafletQuantity !== 0) && (
              <div className="mt-1 text-xs text-muted-foreground">
                Bez dni gazetki:{' '}
                {[
                  article.ourLeafletQuantity !== 0 && `u nas ${formatQuantity(article.ourLeafletQuantity)} szt.`,
                  article.theirLeafletQuantity !== 0 &&
                    `w ${other.number} ${formatQuantity(article.theirLeafletQuantity)} szt.`,
                ]
                  .filter(Boolean)
                  .join(', ')}{' '}
                nie wchodzi do porównania
              </div>
            )}
            {(article.ourFifoSuspect || article.theirFifoSuspect) && (
              <div className="mt-1 text-xs text-muted-foreground">
                {[
                  article.ourFifoSuspect &&
                    `u nas FIFO ${money(article.ourCost)} zł, ostatni zakup ${money(article.ourPurchase?.price)} zł`,
                  article.theirFifoSuspect &&
                    `w ${other.number} FIFO ${money(article.theirCost)} zł, ostatni zakup ${money(article.theirPurchase?.price)} zł`,
                ]
                  .filter(Boolean)
                  .join(' · ')}{' '}
                (gratis albo wcześniejsze dostawy w innej cenie)
              </div>
            )}
            {!(article.itm8 && article.theirItm8) && (
              <div className="mt-1 flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
                {article.itm8 ? `Nie sprzedał go sklep ${other.number}` : 'Sprzedał go tylko sklep ' + other.number}
                {onLink && (
                  <Button size="xs" variant="outline" onClick={onLink}>
                    <Link2Icon />
                    Połącz z artykułem
                  </Button>
                )}
              </div>
            )}
          </div>
        </div>
      </TableCell>
      <TableCell className="text-right tabular-nums">
        {formatPercent(article.ours.marginPercent)}
        {article.now?.ours?.marginPercent != null && (
          <div className="text-xs text-muted-foreground" title="Marża dziś: cena na półce i ostatni zakup">
            dziś {formatPercent(article.now.ours.marginPercent)}
          </div>
        )}
      </TableCell>
      <TableCell className="text-right tabular-nums">
        {formatPercent(article.theirs.marginPercent)}
        {article.now?.theirs?.marginPercent != null && (
          <div className="text-xs text-muted-foreground" title="Marża dziś: cena na półce i ostatni zakup">
            dziś {formatPercent(article.now.theirs.marginPercent)}
          </div>
        )}
      </TableCell>
      <TableCell className="text-right">
        <span className={cn('rounded px-1.5 py-0.5 font-semibold tabular-nums', gapClass(article.gapPoints))}>
          {pointsLabel(article.gapPoints)}
        </span>
      </TableCell>
      <TableCell>
        {article.paired ? <ArticleWhy article={article} other={other} /> : <NowCell article={article} other={other} />}
      </TableCell>
      <TableCell className="text-right font-semibold tabular-nums">
        {article.lostMargin != null && article.lostMargin > 0 ? zloty(article.lostMargin) : '–'}
      </TableCell>
    </TableRow>
  )
}

/** Karta artykułu w obu sklepach obok siebie, bez szukania go w drugim sklepie. */
function BothCardsButton({ article, other }: { article: MarginGapArticle; other: CounterStoreOption }) {
  const current = useCurrentStore()
  const me = useMe()
  const [open, setOpen] = useState(false)
  // Kartę drugiego sklepu widzi tylko konto z dostępem do niego (sklep zaprzyjaźniony bez dostępu odpada).
  const otherAccessible = (me.data?.stores ?? []).some((store) => store.id === other.id)
  if (!current || !otherAccessible || !(article.itm8 || article.theirItm8)) return null
  const target = { name: article.name, ean: article.ean, brand: article.brand }
  return (
    <>
      <Button
        variant="ghost"
        size="icon-xs"
        type="button"
        aria-label={`Karty artykułu: u nas i w ${other.number}`}
        title={`Karty artykułu: u nas i w ${other.number}`}
        className="-my-0.5 shrink-0 text-muted-foreground hover:text-foreground"
        onClick={() => setOpen(true)}
      >
        <Columns2Icon />
      </Button>
      {open && (
        <Dialog open onOpenChange={setOpen}>
          <DialogContent className="grid-cols-[minmax(0,1fr)] gap-4 p-4 sm:max-w-[min(96vw,120rem)]">
            <DialogHeader className="pr-8">
              <DialogTitle>{article.name ?? article.key}</DialogTitle>
              <DialogDescription>Karta artykułu w obu sklepach obok siebie.</DialogDescription>
            </DialogHeader>
            <div className="grid gap-4 lg:grid-cols-2">
              <StoreCard storeId={current.id} label={`U nas (${current.number})`} itm8={article.itm8} target={target} />
              <StoreCard storeId={other.id} label={`Sklep ${other.number}`} itm8={article.theirItm8} target={target} />
            </div>
          </DialogContent>
        </Dialog>
      )}
    </>
  )
}

function StoreCard({
  storeId,
  label,
  itm8,
  target,
}: {
  storeId: string
  label: string
  itm8: string | null
  target: { name: string | null; ean: string | null; brand: string | null }
}) {
  const overview = useSalesReportsOverview(storeId, itm8 != null)
  return (
    <section className="min-w-0 rounded-xl border p-3 lg:max-h-[78svh] lg:overflow-y-auto">
      <h3 className="mb-2 text-sm font-semibold">
        {label}
        {itm8 && <span className="ml-2 font-mono text-xs font-normal text-muted-foreground">ITM8 {itm8}</span>}
      </h3>
      {!itm8 ? (
        <p className="text-sm text-muted-foreground">Ten sklep nie sprzedał artykułu w okresie.</p>
      ) : overview.isPending ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : (
        <ArticleSalesPanel
          storeId={storeId}
          target={{ kind: 'article', itm8: itm8.padStart(13, '0'), ...target }}
          lastSaleDate={overview.data?.lastSaleDate ?? addDays(todayIso(), -1)}
        />
      )}
    </section>
  )
}

/** Cena i koszt za sztukę, promocja i straty w obu sklepach, z efektem w zł tam, gdzie tracimy. */
function ArticleWhy({ article, other }: { article: MarginGapArticle; other: CounterStoreOption }) {
  const lines: {
    label: string
    hint?: string
    ours: string
    theirs: string
    diff: string
    effect: number | null
    bad: boolean
  }[] = [
    {
      label: 'Sprzedane sztuki',
      hint: 'Sprzedana ilość w okresie, bez dni gazetki.',
      ours: formatQuantity(article.ours.quantity),
      theirs: formatQuantity(article.theirs.quantity),
      diff: signedPercent(changePercent(article.ours.quantity, article.theirs.quantity)),
      effect: null,
      bad: false,
    },
    {
      label: 'Wartość sprzedaży brutto',
      ours: zloty(article.ours.saleValueGross),
      theirs: zloty(article.theirs.saleValueGross),
      diff: signedPercent(changePercent(article.ours.saleValueGross, article.theirs.saleValueGross)),
      effect: null,
      bad: false,
    },
    {
      label: 'Marża w zł',
      hint: 'Sprzedaż netto minus zakup FIFO (przy marży po stratach także minus likwidacje).',
      ours: zloty(article.ours.marginValue),
      theirs: zloty(article.theirs.marginValue),
      diff: '',
      effect: null,
      bad: false,
    },
    {
      label: 'Marża jako % obrotu sklepu',
      hint: 'Marża artykułu w zł jako % sprzedaży brutto całego sklepu w okresie, żeby porównać sklepy różnej wielkości. Gdy u nas nie jest niższa, a marża % jest niższa, niższa cena się opłaca.',
      ours: shareLabel(article.ourMarginShare),
      theirs: shareLabel(article.theirMarginShare),
      diff: '',
      effect: null,
      bad: false,
    },
    {
      label: 'Średnia cena sprzedaży brutto/szt.',
      hint: 'Cena, za jaką klient kupił sztukę: sprzedaż brutto podzielona przez sprzedane sztuki. „Tracimy” liczy się z ceny netto: nasze sztuki × (ich cena netto − nasza).',
      ours: money(article.ourPrice),
      theirs: money(article.theirPrice),
      diff: signedPercent(article.priceDiffPercent),
      effect: article.priceEffect,
      bad: article.reasons.includes('PRICE'),
    },
    {
      label: 'Ostatnia cena zakupu netto/szt.',
      ours: money(article.ourPurchase?.price),
      theirs: money(article.theirPurchase?.price),
      diff: article.purchaseDiffPercent == null ? '' : signedPercent(article.purchaseDiffPercent),
      effect: null,
      bad: article.reasons.includes('COST') && article.purchaseDiffPercent != null,
    },
    {
      label: 'Koszt zakupu FIFO netto/szt.',
      hint: 'Zakup FIFO netto podzielony przez sprzedane sztuki. „Tracimy” = nasze sztuki × (nasz koszt − ich koszt).',
      ours: money(article.ourCost),
      theirs: money(article.theirCost),
      diff: signedPercent(article.costDiffPercent),
      effect: article.costEffect,
      bad: article.reasons.includes('COST') && article.purchaseDiffPercent == null,
    },
    {
      label: 'Sztuki sprzedane w promocji',
      hint: 'Udział sztuk sprzedanych w dniach promocji (lista promocji, gazetka, MEA albo cena poniżej 85% zwykłej).',
      ours: formatPercent(article.ourPromoShare),
      theirs: formatPercent(article.theirPromoShare),
      diff: '',
      effect: null,
      bad: article.reasons.includes('PROMOTION'),
    },
    {
      label: 'Straty (likwidacje)',
      hint: 'Likwidacje (protokoły PL) z okresu w wartości zakupu netto i jako % sprzedaży brutto. Do „tracimy” wchodzą tylko przy marży po stratach: nasze sztuki × (nasze straty na sztuce − ich).',
      ours: lossLabel(article.ours.lossValue, article.ourLossPercent),
      theirs: lossLabel(article.theirs.lossValue, article.theirLossPercent),
      diff: '',
      effect: article.lossEffect,
      bad: article.reasons.includes('LOSSES'),
    },
  ]
  // Pierwsze cztery wiersze to sprzedaż w okresie, reszta to cena i koszt na sztukę.
  const sections = [
    { title: 'Sprzedaż w okresie', lines: lines.slice(0, 4) },
    { title: 'Ceny, koszty i udziały', lines: lines.slice(4) },
  ]
  return (
    // Na szerokim ekranie obie części obok siebie: wiersz artykułu jest o połowę niższy, a szeroki ekran nie stoi pusty.
    <div className="w-96 text-xs min-[115rem]:w-[56.5rem]">
      <div className="grid gap-y-2 min-[115rem]:grid-cols-2">
        {sections.map((section, index) => (
          <div
            key={section.title}
            className={cn(
              // Wyraźna kreska między częściami: obok siebie pionowa, jedna pod drugą pozioma.
              index > 0 &&
                'border-t-2 border-foreground/25 pt-2 min-[115rem]:border-t-0 min-[115rem]:border-l-2 min-[115rem]:pt-0 min-[115rem]:pl-4',
              index === 0 && 'min-[115rem]:pr-4',
            )}
          >
            <table className="w-full table-fixed tabular-nums">
              <colgroup>
                <col className="w-36" />
                <col className="w-16" />
                <col className="w-16" />
                <col className="w-14" />
                <col className="w-14" />
              </colgroup>
              <thead>
                <tr className="text-[0.6875rem] text-muted-foreground">
                  <th className="pb-1 text-left font-normal" />
                  <th className="pb-1 text-right font-semibold text-foreground">u nas</th>
                  <th className="pb-1 text-right font-semibold text-foreground">{other.number}</th>
                  <th className="pb-1 text-right font-normal">różnica</th>
                  <th
                    className="cursor-help pb-1 text-right font-normal"
                    title="Ile zł marży tracimy wobec warunków drugiego sklepu przy naszej sprzedanej ilości. Suma = kwota „Do odzyskania”."
                  >
                    <span className="inline-flex items-center justify-end gap-0.5">
                      tracimy
                      <InfoIcon className="size-3" aria-hidden />
                    </span>
                  </th>
                </tr>
              </thead>
              <tbody className="border-t border-foreground/25">
                <tr>
                  <th
                    colSpan={5}
                    scope="colgroup"
                    className="pt-1.5 pb-0.5 text-left text-[0.6875rem] font-medium text-muted-foreground"
                  >
                    {section.title}
                  </th>
                </tr>
                {section.lines.map((line) => {
                  const effect = !article.earnsMore && line.effect != null && line.effect > 0.5 ? line.effect : null
                  return (
                    <tr key={line.label} className="h-5">
                      <td
                        className={cn('py-0.5 pr-2 leading-tight [overflow-wrap:anywhere]', line.hint && 'cursor-help')}
                        title={line.hint ?? line.label}
                      >
                        <span className="flex items-start gap-1.5">
                          <span
                            aria-hidden
                            className={cn(
                              'mt-1 size-1.5 shrink-0 rounded-full',
                              line.bad ? 'bg-red-600' : 'bg-transparent',
                            )}
                          />
                          <span className={cn(line.bad && 'font-semibold text-foreground')}>{line.label}</span>
                        </span>
                      </td>
                      <td className="text-right">
                        <span
                          className={cn(
                            line.bad &&
                              'rounded bg-red-200 px-1 font-semibold text-red-950 dark:bg-red-900/70 dark:text-red-50',
                          )}
                        >
                          {line.ours || '–'}
                        </span>
                      </td>
                      <td className="text-right">{line.theirs || '–'}</td>
                      <td
                        className={cn(
                          'text-right text-muted-foreground',
                          line.bad && 'font-medium text-red-700 dark:text-red-300',
                        )}
                      >
                        {line.diff === '–' ? '' : line.diff}
                      </td>
                      <td className="text-right font-semibold text-red-700 dark:text-red-300">
                        {effect != null ? zloty(effect) : ''}
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
        ))}
      </div>
      <div className="mt-2 border-t-2 border-foreground/25 pt-1.5">
        <NowCell article={article} other={other} />
      </div>
    </div>
  )
}

/** Ostatni zakup: dostawca i dzień przyjęcia. */
function supplierLabel(purchase: MarginGapPurchase | null) {
  if (!purchase?.supplierName) return ''
  const date = purchase.date ? `, ${purchase.date.split('-').reverse().join('.')}` : ''
  return `zakup od ${purchase.supplierName}${date}`
}

/** O ile % nasza wartość różni się od ich; bez ich wartości pusto. */
function changePercent(ours: number, theirs: number) {
  return theirs === 0 ? null : ((ours - theirs) / Math.abs(theirs)) * 100
}

/** Udział w sprzedaży sklepu: małe liczby, więc z trzema miejscami. */
function shareLabel(value: number | null) {
  return value == null ? '–' : `${shareFormat.format(value)}%`
}

const shareFormat = new Intl.NumberFormat('pl-PL', { minimumFractionDigits: 3, maximumFractionDigits: 3 })

/** Straty w zł i % sprzedaży brutto. */
function lossLabel(value: number, percent: number | null) {
  if (!value) return formatPercent(percent ?? 0)
  return `${zloty(value)} (${formatPercent(percent)})`
}

/** Cena za sztukę z dwoma miejscami. */
function money(value: number | null | undefined) {
  return value == null ? '' : formatMoney(value)
}

/** Ostatni zakup i stan dziś (cena na półce, marża z niej i ostatniego zakupu) w obu sklepach, czyli co zmienić. */
function NowCell({ article, other }: { article: MarginGapArticle; other: CounterStoreOption }) {
  const rows = [
    { label: 'u nas', purchase: article.ourPurchase, shelf: article.now?.ours ?? null },
    { label: other.number, purchase: article.theirPurchase, shelf: article.now?.theirs ?? null },
  ].filter((row) => row.shelf || row.purchase?.supplierName)
  if (rows.length === 0) return null
  return (
    <table className="w-full text-xs tabular-nums">
      <thead>
        <tr className="text-[0.6875rem] text-muted-foreground">
          <th className="pr-3 pb-0.5 text-left font-normal" />
          <th className="pr-3 pb-0.5 text-left font-normal">ostatni zakup</th>
          <th className="pr-3 pb-0.5 text-right font-normal">półka dziś</th>
          <th className="pb-0.5 text-right font-normal">marża dziś</th>
        </tr>
      </thead>
      <tbody>
        {rows.map((row) => (
          <ShelfLine key={row.label} label={row.label} purchase={row.purchase} shelf={row.shelf} />
        ))}
      </tbody>
    </table>
  )
}

function ShelfLine({
  label,
  purchase,
  shelf,
}: {
  label: string
  purchase: MarginGapPurchase | null
  shelf: MarginGapShelf | null
}) {
  const supplier = supplierLabel(purchase)
  return (
    <tr className="align-baseline">
      <th scope="row" className="py-0.5 pr-3 text-left font-semibold whitespace-nowrap">
        {label}
      </th>
      <td className="max-w-56 truncate py-0.5 pr-3 text-muted-foreground" title={supplier}>
        {supplier.replace(/^zakup od /, '') || '–'}
      </td>
      <td className="pr-3 py-0.5 text-right whitespace-nowrap">
        {shelf?.promoPrice != null ? (
          <span
            className="rounded bg-orange-200 px-1 font-medium text-orange-950 dark:bg-orange-900/70 dark:text-orange-50"
            title={`Promocja${shelf.promoTo ? ` do ${shelf.promoTo.split('-').reverse().join('.')}` : ''}; zwykła ${shelf.salePrice != null ? formatMoney(shelf.salePrice) : '–'} zł`}
          >
            {formatMoney(shelf.promoPrice)} zł
          </span>
        ) : shelf?.salePrice != null ? (
          `${formatMoney(shelf.salePrice)} zł`
        ) : (
          '–'
        )}
      </td>
      <td
        className={cn(
          'py-0.5 text-right whitespace-nowrap',
          shelf?.marginPercent != null && shelf.marginPercent < 0 && 'font-semibold text-red-700 dark:text-red-300',
        )}
      >
        {shelf?.marginPercent != null ? formatPercent(shelf.marginPercent) : '–'}
      </td>
    </tr>
  )
}

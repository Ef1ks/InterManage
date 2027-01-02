import { Fragment } from 'react'
import { Link } from 'react-router'
import { TriangleAlertIcon } from 'lucide-react'

import { DateField, SegmentedField, SelectField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { ReportFreshness } from '@/components/ReportFreshness'
import { SearchInput } from '@/components/SearchInput'
import { Card } from '@/components/ui/card'
import { formatDocumentDate, formatMoney } from '@/features/documents/format'
import { useSalesImports } from '@/features/imports/api'
import { toast } from 'sonner'

import { useCan } from '@/features/auth/api'
import {
  useLoyalty,
  useProtocolReportsOverview,
  useSetLoyaltyCategory,
  useTurnoverRuleActions,
} from '@/features/sales/api'
import { salesPaths } from '@/features/sales/paths'
import { useReportParams } from '@/features/sales/report-period'
import { FilterGroup, StatTile } from '@/features/sales/report-parts'
import { ReportExportButtons } from '@/features/sales/report-export'
import {
  ReportError,
  ReportFilterRow,
  ReportFilters,
  ReportHeader,
  ReportStats,
  ReportToolbar,
} from '@/features/sales/report-layout'
import { todayIso } from '@/lib/dates'
import { ApiError } from '@/lib/api'
import type { LoyaltyCategory, LoyaltyLine, LoyaltyQuestion, LoyaltyStatus } from '@/lib/types'
import { matchesSearch } from '@/lib/search'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

type Mode = 'year' | 'custom'

const MODES: { value: Mode; label: string }[] = [
  { value: 'year', label: 'Od początku roku' },
  { value: 'custom', label: 'Własny okres' },
]

type Source = 'categories' | 'nomenclature'

const SOURCES: { value: Source; label: string }[] = [
  { value: 'categories', label: 'Po kategoriach pliku obrotów' },
  { value: 'nomenclature', label: 'Po nomenklaturze' },
]

const SKIP = 'skip'

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/** Obrót DDD i wierność wiersza w wybranej wersji. */
const ddd = (line: LoyaltyLine, source: Source) => (source === 'categories' ? line.dddByCategory : line.dddPurchase)
const loyalty = (line: LoyaltyLine, source: Source) => (source === 'categories' ? line.indexByCategory : line.index)

const percent = new Intl.NumberFormat('pl-PL', { style: 'percent', minimumFractionDigits: 2, maximumFractionDigits: 2 })

const formatIndex = (value: number | null) => (value == null ? '–' : percent.format(value))

/** Ostatni dzień, dla którego są i sprzedaż, i dokumenty (FIFO i zakup z tego samego okresu). */
function dataUntil(dates: (string | null | undefined)[], today: string) {
  return [today, ...dates].filter((date): date is string => !!date).sort()[0]
}

/**
 * Wierność na bieżąco (następca raportu wierności z portalu): w układzie raportu portalu obrót z bazą (zakup netto
 * z przyjęć PZ od 538, 88110 i 16538), obrót z dostawcami DDD (dostawcy z szablonu pliku obrotów, z korektami) w dwóch
 * wersjach: po kategoriach pliku obrotów (jak portal, z ustawieniami sklepu) albo po nomenklaturze linii, obrót wg FIFO
 * (koszt sprzedaży) i wierność = (baza + DDD) / FIFO, dla departamentu i całości z sum.
 */
export function LoyaltyReport({ storeId }: { storeId: string }) {
  const today = todayIso()
  const { params, update } = useReportParams()
  const mode: Mode = params.get('okres') === 'wlasny' ? 'custom' : 'year'
  const source: Source = params.get('ddd') === 'nomenklatura' ? 'nomenclature' : 'categories'
  const salesImports = useSalesImports(storeId)
  const documents = useProtocolReportsOverview(storeId)
  const ready = !salesImports.isPending && !documents.isPending
  // Koniec okresu bez wyboru: ostatni dzień, dla którego są i sprzedaż, i dokumenty, żeby FIFO i zakup obejmowały
  // te same dni.
  const latest = dataUntil([salesImports.data?.lastSaleDate, documents.data?.documentsCoveredUntil], today)
  const end = mode === 'custom' ? (params.get('do') ?? latest) : latest
  const start = mode === 'custom' ? (params.get('od') ?? `${end.slice(0, 4)}-01-01`) : `${end.slice(0, 4)}-01-01`
  const invalid = start > end
  const report = useLoyalty(storeId, { from: start, to: end }, ready && !invalid)
  const status = report.data
  const searchField = useSearchParamText('szukaj')

  return (
    <>
      <ReportHeader
        title="Wierność"
        freshness={
          status && (
            <>
              <ReportFreshness generatedAt={status.salesReportGeneratedAt} />
              <ReportFreshness generatedAt={status.documentsReportGeneratedAt} />
            </>
          )
        }
      >
        Jak w raporcie wierności z portalu, ale na bieżąco z naszych danych: obrót z bazą to zakup netto z przyjęć PZ od
        538, 88110 i 16538 (refaktury bazy), obrót z dostawcami DDD to zakup netto od dostawców z pliku obrotów z
        portalu (z korektami), a obrót wg FIFO to koszt sprzedaży z raportów sprzedaży. Wierność = (baza + DDD) / FIFO.
        Po kategoriach DDD liczy się jak na portalu: z kolumny pliku obrotów, do której należy zakup dostawcy.
      </ReportHeader>

      <ReportFilters
        hint={
          status && (
            <span className="tabular-nums">
              <span className="font-medium text-foreground">
                {formatDocumentDate(status.from)} – {formatDocumentDate(status.to)}
              </span>
              {' · '}sprzedaż do {status.lastSaleDate ? formatDocumentDate(status.lastSaleDate) : 'brak'}, dokumenty do{' '}
              {status.documentsCoveredUntil ? formatDocumentDate(status.documentsCoveredUntil) : 'brak'}
            </span>
          )
        }
      >
        <ReportFilterRow>
          <FilterGroup legend="Okres">
            <SegmentedField
              label="Okres"
              size="field"
              options={MODES}
              value={mode}
              onChange={(next) =>
                update(
                  next === 'custom' ? { okres: 'wlasny', od: start, do: end } : { okres: null, od: null, do: null },
                )
              }
            />
          </FilterGroup>
          {mode === 'custom' && (
            <FilterGroup legend="Daty">
              <div className="flex flex-wrap items-start gap-3">
                <DateField
                  label="Od"
                  value={start}
                  max={end}
                  onChange={(value) => update({ od: value })}
                  className="w-full sm:w-48"
                />
                <DateField
                  label="Do"
                  value={end}
                  min={start}
                  max={today}
                  onChange={(value) => update({ do: value })}
                  error={invalid ? 'Data „do” jest wcześniejsza niż „od”' : undefined}
                  className="w-full sm:w-48"
                />
              </div>
            </FilterGroup>
          )}
          <FilterGroup legend="Obrót z dostawcami DDD">
            <SegmentedField
              label="Obrót z dostawcami DDD"
              size="field"
              options={SOURCES}
              value={source}
              onChange={(next) => update({ ddd: next === 'nomenclature' ? 'nomenklatura' : null })}
            />
          </FilterGroup>
        </ReportFilterRow>
      </ReportFilters>

      {status && <Warnings status={status} />}

      {invalid ? null : report.isError && !status ? (
        <ReportError onRetry={() => report.refetch()} />
      ) : !status ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : (
        <div className={cn('transition-opacity duration-150', report.isPlaceholderData && 'opacity-60')}>
          {source === 'categories' && <CategorySettings storeId={storeId} status={status} />}
          <Summary status={status} source={source} />
          <ReportToolbar
            search={
              <SearchInput value={searchField.text} onChange={searchField.setText} placeholder="Szukaj: rejon, dział" />
            }
          >
            <ReportExportButtons
              storeId={storeId}
              table={() => ({
                title: 'Wierność',
                notes: [
                  `${formatDocumentDate(status.from)} – ${formatDocumentDate(status.to)}`,
                  SOURCES.find((option) => option.value === source)?.label,
                ],
                columns: [
                  { header: 'Rejon', value: (line) => lineLabel(line), width: 34 },
                  { header: 'Obrót z bazą', kind: 'money', value: (line) => line.basePurchase },
                  { header: 'Obrót z DDD', kind: 'money', value: (line) => ddd(line, source) },
                  { header: 'Obrót wg FIFO', kind: 'money', value: (line) => line.fifoSales },
                  {
                    header: 'Wierność %',
                    kind: 'percent',
                    value: (line) => {
                      const index = loyalty(line, source)
                      return index == null ? null : index * 100
                    },
                  },
                  ...(status.officialTo
                    ? [
                        {
                          header: `Portal do ${formatDocumentDate(status.officialTo)} %`,
                          kind: 'percent' as const,
                          value: (line: LoyaltyLine) => (line.officialIndex == null ? null : line.officialIndex * 100),
                        },
                      ]
                    : []),
                ],
                rows: status.lines.filter(
                  (line) =>
                    line.kind !== 'REGION' ||
                    matchesSearch([line.code, line.name, line.department], searchField.debounced),
                ),
              })}
            />
          </ReportToolbar>
          <LoyaltyTable status={status} source={source} search={searchField.debounced} />
        </div>
      )}
    </>
  )
}

function Warnings({ status }: { status: LoyaltyStatus }) {
  const notes: string[] = []
  if (status.dddSuppliers === 0) {
    notes.push(
      'Nie znamy jeszcze dostawców DDD: w Obrotach z dostawcami użyj „Uzupełnij plik obrotów” z szablonem z portalu. Do tego czasu obrót z DDD wynosi 0 (refaktury 16538 liczą się do obrotu z bazą, jak na portalu).',
    )
  } else if (status.dddFromOtherStores) {
    notes.push(
      'Ten sklep nie wgrał jeszcze szablonu obrotów: dostawcy DDD są z szablonów innych sklepów. Wgraj szablon w Obrotach z dostawcami.',
    )
  }
  if (status.lastSaleDate && status.lastSaleDate < status.to) {
    notes.push(
      `Sprzedaż jest wgrana do ${formatDocumentDate(status.lastSaleDate)}, więc obrót FIFO nie obejmuje dni po tej dacie.`,
    )
  }
  if (status.documentsCoveredUntil && status.documentsCoveredUntil < status.to) {
    notes.push(
      `Dokumenty są wgrane do ${formatDocumentDate(status.documentsCoveredUntil)}, więc zakup nie obejmuje dni po tej dacie.`,
    )
  }
  if (notes.length === 0) return null
  return (
    <div className="mb-4 grid gap-2">
      {notes.map((note) => (
        <p
          key={note}
          className="flex items-start gap-2 rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100"
        >
          <TriangleAlertIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          <span>
            {note}
            {note.includes('Obrotach z dostawcami') && (
              <>
                {' '}
                <Link to={salesPaths.supplierTurnover} className="font-medium underline underline-offset-2">
                  Otwórz Obroty z dostawcami
                </Link>
              </>
            )}
          </span>
        </p>
      ))}
    </div>
  )
}

function Summary({ status, source }: { status: LoyaltyStatus; source: Source }) {
  const total = status.lines.find((line) => line.kind === 'TOTAL')
  if (!total) return null
  return (
    <ReportStats>
      <StatTile label="Wierność sklepu" value={formatIndex(loyalty(total, source))} tone="strong" />
      <StatTile label="Obrót z bazą" value={formatMoney(total.basePurchase)} />
      <StatTile label="Obrót z dostawcami DDD" value={formatMoney(ddd(total, source))} />
      <StatTile label="Obrót wg FIFO" value={formatMoney(total.fifoSales)} />
    </ReportStats>
  )
}

const lineLabel = (line: LoyaltyLine) =>
  line.kind === 'REGION' ? `${line.code} ${line.name}` : line.kind === 'TOTAL' ? 'Razem' : (line.name ?? '')

function LoyaltyTable({ status, source, search }: { status: LoyaltyStatus; source: Source; search: string }) {
  const official = status.officialTo != null
  const departments: { name: string; regions: LoyaltyLine[]; sum: LoyaltyLine | undefined }[] = []
  for (const line of status.lines) {
    if (line.kind === 'REGION') {
      let group = departments.find((department) => department.name === line.department)
      if (!group) {
        group = { name: line.department ?? '', regions: [], sum: undefined }
        departments.push(group)
      }
      if (matchesSearch([line.code, line.name, line.department], search)) group.regions.push(line)
    } else if (line.kind === 'DEPARTMENT') {
      const group = departments.find((department) => department.name === line.name)
      if (group) group.sum = line
    }
  }
  const total = status.lines.find((line) => line.kind === 'TOTAL')

  return (
    <Card className="overflow-x-auto p-0">
      <table className="w-full min-w-[46rem] text-sm">
        <thead className="border-b bg-muted/50 text-left text-xs text-muted-foreground">
          <tr>
            <th className="px-3 py-2 font-medium">Rejon</th>
            <th className="px-3 py-2 text-right font-medium">Obrót z bazą</th>
            <th className="px-3 py-2 text-right font-medium">Obrót z DDD</th>
            <th className="px-3 py-2 text-right font-medium">Obrót wg FIFO</th>
            <th className="px-3 py-2 text-right font-medium">Wierność</th>
            {official && (
              <th className="px-3 py-2 text-right font-medium">Portal do {formatDocumentDate(status.officialTo!)}</th>
            )}
          </tr>
        </thead>
        <tbody>
          {departments.map((department) => (
            <Fragment key={department.name}>
              {department.regions.map((line) => (
                <Row
                  key={line.code}
                  line={line}
                  label={`${line.code} ${line.name}`}
                  official={official}
                  source={source}
                />
              ))}
              {department.sum && (
                <Row
                  line={department.sum}
                  label={department.name}
                  official={official}
                  source={source}
                  variant="department"
                />
              )}
            </Fragment>
          ))}
          {total && <Row line={total} label="Razem" official={official} source={source} variant="total" />}
        </tbody>
      </table>
    </Card>
  )
}

function Row({
  line,
  label,
  official,
  source,
  variant,
}: {
  line: LoyaltyLine
  label: string
  official: boolean
  source: Source
  variant?: 'department' | 'total'
}) {
  const empty = line.basePurchase === 0 && ddd(line, source) === 0 && line.fifoSales === 0
  return (
    <tr
      className={cn(
        'border-b last:border-b-0',
        variant === 'department' && 'bg-muted/40 font-semibold',
        variant === 'total' && 'bg-muted font-semibold',
        empty && !variant && 'text-muted-foreground',
      )}
    >
      <td className={cn('px-3 py-2', !variant && 'pl-6')}>{label}</td>
      <td className="px-3 py-2 text-right tabular-nums">{formatMoney(line.basePurchase)}</td>
      <td className="px-3 py-2 text-right tabular-nums">{formatMoney(ddd(line, source))}</td>
      <td className="px-3 py-2 text-right tabular-nums">{formatMoney(line.fifoSales)}</td>
      <td className="px-3 py-2 text-right">
        <IndexCell value={loyalty(line, source)} />
      </td>
      {official && (
        <td className="px-3 py-2 text-right text-muted-foreground tabular-nums">{formatIndex(line.officialIndex)}</td>
      )}
    </tr>
  )
}

/** Wierność z paskiem (100% = cały obrót FIFO pokryty zakupem z bazy i od DDD). */
function IndexCell({ value }: { value: number | null }) {
  if (value == null) return <span className="text-muted-foreground">–</span>
  const width = Math.min(100, Math.max(0, value * 100))
  return (
    <span className="inline-flex items-center justify-end gap-2">
      <span className="hidden h-1.5 w-16 overflow-hidden rounded-full bg-muted sm:block" aria-hidden>
        <span className="block h-full rounded-full bg-foreground/70" style={{ width: `${width}%` }} />
      </span>
      <span className="w-16 text-right tabular-nums">{formatIndex(value)}</span>
    </span>
  )
}

/**
 * Wersja z kategoriami: co sklep musi ustawić, żeby DDD liczyło się jak na portalu. Kod nomenklatury dostawcy
 * w kilku kategoriach (odpowiedź jak w „Uzupełnij plik obrotów”, wspólna dla sklepów) i kategoria, która obejmuje
 * kilka wierszy wierności albo żaden (wybór tego sklepu). Do rozstrzygnięcia ten zakup się nie liczy.
 */
function CategorySettings({ storeId, status }: { storeId: string; status: LoyaltyStatus }) {
  const canEdit = useCan('REPORT_LOYALTY', 'EDIT')
  const pending = status.categories.filter((category) => category.needsSetting)
  const counted = status.categories.filter((category) => !category.needsSetting)
  const waiting =
    status.questions.reduce((sum, question) => sum + question.amount, 0) +
    pending.reduce((sum, category) => sum + category.amount, 0)

  return (
    <Card className="mb-4 gap-4 p-4">
      <div className="grid gap-1">
        <h3 className="font-medium">Kategorie pliku obrotów</h3>
        <p className="text-sm text-muted-foreground">
          Zakup od dostawcy DDD idzie do kolumny pliku obrotów, a kolumna do wiersza wierności. Kolumna „nieliczona do
          wierności” (Parafarmacja) się nie liczy, a zakup bez kolumny w pliku też nie (
          {formatMoney(status.uncategorized)}).
          {!canEdit && ' Ustawienia zmienia osoba z edycją raportów sprzedaży.'}
        </p>
      </div>

      {waiting > 0 && (
        <p className="flex items-start gap-2 rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100">
          <TriangleAlertIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          <span>
            Do ustawienia: {formatMoney(waiting)} zakupu od DDD nie liczy się, dopóki nie wybierzesz, gdzie ma iść.
          </span>
        </p>
      )}

      {status.questions.length > 0 && (
        <div className="grid gap-2">
          <h4 className="text-sm font-medium">Kod nomenklatury w kilku kolumnach</h4>
          <ul className="divide-y rounded-lg border">
            {status.questions.map((question) => (
              <QuestionRow
                key={`${question.nip}|${question.code}`}
                storeId={storeId}
                question={question}
                month={status.to.slice(0, 7)}
                canEdit={canEdit}
              />
            ))}
          </ul>
        </div>
      )}

      {(pending.length > 0 || counted.length > 0) && (
        <div className="grid gap-2">
          <h4 className="text-sm font-medium">Kolumna → wiersz wierności</h4>
          <ul className="divide-y rounded-lg border">
            {[...pending, ...counted].map((category) => (
              <CategoryRow
                key={category.id}
                storeId={storeId}
                category={category}
                targets={status.targets}
                canEdit={canEdit}
              />
            ))}
          </ul>
        </div>
      )}
    </Card>
  )
}

function QuestionRow({
  storeId,
  question,
  month,
  canEdit,
}: {
  storeId: string
  question: LoyaltyQuestion
  month: string
  canEdit: boolean
}) {
  const { save } = useTurnoverRuleActions(storeId)
  const options = [
    ...question.categories.map((category) => ({ value: category.id, label: category.name })),
    { value: SKIP, label: 'Nie liczyć' },
  ]
  return (
    <li className="grid gap-2 px-3 py-2 text-sm sm:grid-cols-[1fr_8rem_16rem] sm:items-center sm:gap-3">
      <span>
        <span className="font-medium">{question.supplierName ?? question.nip}</span>
        <span className="text-muted-foreground"> · kod {question.code}</span>
      </span>
      <span className="text-right tabular-nums">{formatMoney(question.amount)}</span>
      <SelectField
        label="Kolumna"
        options={options}
        value=""
        disabled={!canEdit || save.isPending}
        onChange={(value) =>
          save.mutate(
            {
              month,
              answers: [
                {
                  nip: question.nip,
                  supplierName: question.supplierName ?? question.nip,
                  code: question.code,
                  categoryId: value === SKIP ? null : value,
                },
              ],
            },
            {
              onSuccess: () => toast.success('Zapisano odpowiedź (też dla pliku obrotów)'),
              onError: (error) => toast.error(errorMessage(error, 'Nie udało się zapisać odpowiedzi.')),
            },
          )
        }
      />
    </li>
  )
}

function CategoryRow({
  storeId,
  category,
  targets,
  canEdit,
}: {
  storeId: string
  category: LoyaltyCategory
  targets: { code: string; name: string }[]
  canEdit: boolean
}) {
  const set = useSetLoyaltyCategory(storeId)
  const options = [
    ...targets.map((target) => ({ value: target.code, label: `${target.code} ${target.name}` })),
    { value: SKIP, label: 'Nie liczyć' },
  ]
  const value = category.needsSetting ? '' : (category.regionCode ?? SKIP)
  return (
    <li
      className={cn(
        'grid gap-2 px-3 py-2 text-sm sm:grid-cols-[1fr_8rem_16rem] sm:items-center sm:gap-3',
        category.needsSetting && 'bg-amber-100 dark:bg-amber-950/40',
      )}
    >
      <span>
        <span className="font-medium">{category.name}</span>
        {category.needsSetting && (
          <span className="text-muted-foreground">
            {' · '}
            {category.suggestions.length > 1
              ? `kody w wierszach ${category.suggestions.join(', ')}`
              : 'kody poza wierszami wierności'}
          </span>
        )}
        {category.chosen && <span className="text-muted-foreground"> · wybrane w sklepie</span>}
      </span>
      <span className="text-right tabular-nums">{formatMoney(category.amount)}</span>
      <SelectField
        label="Wiersz wierności"
        options={options}
        value={value}
        disabled={!canEdit || set.isPending}
        onChange={(next) =>
          set.mutate(
            { categoryId: category.id, regionCode: next === SKIP ? null : next },
            {
              onSuccess: () => toast.success(`${category.name}: zapisano`),
              onError: (error) => toast.error(errorMessage(error, 'Nie udało się zapisać.')),
            },
          )
        }
      />
    </li>
  )
}

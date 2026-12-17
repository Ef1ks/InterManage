import { useMemo, useState } from 'react'
import { PencilIcon, SparklesIcon } from 'lucide-react'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { formatQuantity } from '@/features/documents/format'
import { useBuildProduceCalendar, useProduceCalendar } from '@/features/produce-orders/api'
import { CATEGORIES, CATEGORY_LABELS, errorText, MONTHS } from '@/features/produce-orders/format'
import { ArticleNames, ProduceKindDialog } from '@/features/produce-orders/ProduceKindDialog'
import { ReportEmpty, ReportError, ReportToolbar } from '@/features/sales/report-layout'
import { currentMonth } from '@/lib/dates'
import { matchesSearch } from '@/lib/search'
import type { ProduceCalendar, ProduceCalendarRun, ProduceKind } from '@/lib/types'
import { cn } from '@/lib/utils'

const ALL = 'ALL'

const STAGES: Record<ProduceCalendarRun['stage'], string> = {
  KINDS: 'Układam listę rodzajów',
  NAMES: 'Przypisuję artykuły do rodzajów',
  SEASONS: 'Opisuję sezony',
}

/** Kolor pola miesiąca: im większy popyt, tym mocniejszy; zielony = polski towar, niebieski = z importu. */
function monthClass(demand: number, origin: string) {
  if (demand < 10 || origin === '-') return 'bg-muted text-muted-foreground'
  if (origin === 'P') {
    if (demand >= 75) return 'bg-emerald-600 text-white dark:bg-emerald-500 dark:text-emerald-950'
    if (demand >= 40) return 'bg-emerald-300 text-emerald-950 dark:bg-emerald-700 dark:text-emerald-50'
    return 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900 dark:text-emerald-50'
  }
  if (demand >= 75) return 'bg-sky-700 text-white dark:bg-sky-400 dark:text-sky-950'
  if (demand >= 40) return 'bg-sky-300 text-sky-950 dark:bg-sky-700 dark:text-sky-50'
  return 'bg-sky-200 text-sky-950 dark:bg-sky-900 dark:text-sky-50'
}

const originLabel = (origin: string) => (origin === 'P' ? 'polski' : origin === 'I' ? 'z importu' : 'praktycznie brak')

export function ProduceCalendarView({ storeId }: { storeId: string }) {
  const calendar = useProduceCalendar(storeId)
  const canEdit = useCan('ORDERS', 'EDIT')
  if (calendar.isError && !calendar.data) {
    return <ReportError error={calendar.error} onRetry={() => calendar.refetch()} />
  }
  if (!calendar.data) return <LoadingPanel className="h-96 rounded-xl" />
  return (
    <>
      <BuildCard storeId={storeId} calendar={calendar.data} canEdit={canEdit} />
      {calendar.data.kinds.length > 0 && <Kinds storeId={storeId} calendar={calendar.data} canEdit={canEdit} />}
    </>
  )
}

/** Co jest do zrobienia w kalendarzu i budowanie go przez AI; nic nie pokazuje, gdy wszystko jest opisane. */
function BuildCard({ storeId, calendar, canEdit }: { storeId: string; calendar: ProduceCalendar; canEdit: boolean }) {
  const build = useBuildProduceCalendar(storeId)
  const [asking, setAsking] = useState(false)
  const { run, newNames, undescribed, kinds } = calendar
  const running = run?.status === 'RUNNING'
  const empty = kinds.length === 0
  const todo = newNames > 0 || undescribed > 0
  if (!running && !todo && !run?.message) return null

  const title = running
    ? `${STAGES[run.stage]}…`
    : empty
      ? 'Kalendarz jest jeszcze pusty'
      : todo
        ? 'Kalendarz wymaga uzupełnienia'
        : 'Ostatnie budowanie'

  return (
    <Card className="mb-4 gap-3 p-4">
      <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-3">
        <div className="min-w-0" aria-live="polite">
          <p className="font-medium">{title}</p>
          <p className="max-w-prose text-sm text-pretty text-muted-foreground tabular-nums">
            {running
              ? `${run.doneCount} z ${run.totalCount}. Możesz wyjść z tej strony, praca trwa dalej.`
              : newNames > 0
                ? `Nowych nazw artykułów ze wszystkich sklepów: ${formatQuantity(newNames)}. AI połączy takie same w rodzaje i opisze ich sezon.`
                : undescribed > 0
                  ? `Rodzajów bez opisanego sezonu: ${undescribed}.`
                  : null}
          </p>
          {!running && run?.message && (
            <p
              className={cn(
                'mt-1 max-w-prose text-sm text-pretty',
                run.status === 'FAILED' ? 'text-destructive' : 'text-muted-foreground',
              )}
            >
              {run.message}
            </p>
          )}
          {!running && todo && !calendar.aiAvailable && (
            <p className="mt-1 text-sm text-destructive">AI nie jest skonfigurowane (brak klucza Gemini).</p>
          )}
        </div>
        {canEdit && todo && !running && calendar.aiAvailable && (
          <Button size="lg" loading={build.isPending} onClick={() => setAsking(true)}>
            <SparklesIcon />
            {empty ? 'Zbuduj kalendarz' : 'Uzupełnij kalendarz'}
          </Button>
        )}
      </div>
      {running && (
        <div
          role="progressbar"
          aria-label={STAGES[run.stage]}
          aria-valuenow={run.doneCount}
          aria-valuemax={run.totalCount}
          className="h-1.5 overflow-hidden rounded-full bg-muted"
        >
          <div
            className="h-full origin-left rounded-full bg-foreground transition-transform duration-300 ease-snappy"
            style={{ transform: `scaleX(${run.totalCount ? run.doneCount / run.totalCount : 0})` }}
          />
        </div>
      )}

      <AlertDialog open={asking} onOpenChange={setAsking}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>{empty ? 'Zbudować kalendarz sezonowości?' : 'Uzupełnić kalendarz?'}</AlertDialogTitle>
            <AlertDialogDescription>
              Do Gemini trafią nazwy artykułów i to, w których miesiącach sprzedają się lepiej, bez kwot i cen. To
              płatne zapytania, koszt zobaczysz w zużyciu AI. Wynik jest wspólny dla wszystkich sklepów i można go potem
              poprawić.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Anuluj</AlertDialogCancel>
            <AlertDialogAction
              onClick={() => {
                setAsking(false)
                build.mutate(undefined, {
                  onError: (error) => toast.error(errorText(error, 'Nie udało się zacząć budowania')),
                })
              }}
            >
              {empty ? 'Zbuduj' : 'Uzupełnij'}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </Card>
  )
}

function Kinds({ storeId, calendar, canEdit }: { storeId: string; calendar: ProduceCalendar; canEdit: boolean }) {
  const [search, setSearch] = useState('')
  const [category, setCategory] = useState<string>(ALL)
  const [openId, setOpenId] = useState<string | null>(null)
  const thisMonth = Number(currentMonth().slice(5)) - 1
  const opened = calendar.kinds.find((kind) => kind.id === openId) ?? null
  const categories = CATEGORIES.filter((option) => calendar.kinds.some((kind) => kind.category === option))
  const kinds = useMemo(
    () =>
      calendar.kinds.filter(
        (kind) =>
          (category === ALL || kind.category === category) &&
          matchesSearch([kind.name, ...kind.articles.map((article) => article.name)], search),
      ),
    [calendar.kinds, category, search],
  )

  return (
    <>
      {categories.length > 1 && (
        <SegmentedField
          label="Dział"
          options={[
            { value: ALL, label: 'Wszystkie' },
            ...categories.map((option) => ({ value: option as string, label: CATEGORY_LABELS[option] })),
          ]}
          value={category}
          onChange={setCategory}
          className="mb-3 overflow-x-auto"
        />
      )}
      <ReportToolbar
        search={<SearchInput value={search} onChange={setSearch} placeholder="Szukaj: rodzaj, artykuł" />}
      ></ReportToolbar>

      <p className="mb-3 flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-muted-foreground">
        <span>Liczba to popyt w miesiącu, 100 = szczyt sezonu.</span>
        <span className="flex items-center gap-1.5">
          <span aria-hidden className="size-3 rounded-sm bg-emerald-600 dark:bg-emerald-500" />
          polskie
        </span>
        <span className="flex items-center gap-1.5">
          <span aria-hidden className="size-3 rounded-sm bg-sky-700 dark:bg-sky-400" />z importu
        </span>
      </p>

      {kinds.length === 0 ? (
        <ReportEmpty>Nic nie pasuje do wyszukiwania.</ReportEmpty>
      ) : (
        <Card className="overflow-clip p-0">
          <div className="overflow-x-auto">
            <table className="w-full caption-bottom text-sm">
              <TableHeader>
                <TableRow>
                  <TableHead className="min-w-56 pl-4">Rodzaj</TableHead>
                  {MONTHS.map((month, index) => (
                    <TableHead
                      key={month}
                      title={month}
                      aria-current={index === thisMonth ? 'date' : undefined}
                      className={cn('px-0.5 text-center', index === thisMonth ? 'font-bold' : 'text-muted-foreground')}
                    >
                      {month.slice(0, 3).toLowerCase()}
                    </TableHead>
                  ))}
                  <TableHead className="text-right">Trwałość</TableHead>
                  <TableHead className="text-right">Artykułów</TableHead>
                  {canEdit && <TableHead className="w-0 pr-4" />}
                </TableRow>
              </TableHeader>
              <TableBody>
                {kinds.map((kind) => (
                  <KindRow key={kind.id} kind={kind} onEdit={canEdit ? () => setOpenId(kind.id) : undefined} />
                ))}
              </TableBody>
            </table>
          </div>
        </Card>
      )}

      {calendar.notProduce.length > 0 && (
        <details className="mt-6">
          <summary className="w-fit cursor-pointer rounded-md text-sm font-medium outline-none focus-visible:ring-3 focus-visible:ring-ring/50">
            Pominięte, bo to nie warzywa ani owoce ({calendar.notProduce.length})
          </summary>
          <div className="mt-3 max-w-3xl">
            <ArticleNames
              storeId={storeId}
              names={calendar.notProduce}
              kinds={calendar.kinds}
              kindId={null}
              canEdit={canEdit}
            />
          </div>
        </details>
      )}

      {opened && (
        <ProduceKindDialog
          key={opened.id}
          storeId={storeId}
          kind={opened}
          kinds={calendar.kinds}
          onClose={() => setOpenId(null)}
        />
      )}
    </>
  )
}

function KindRow({ kind, onEdit }: { kind: ProduceKind; onEdit?: () => void }) {
  const described = kind.monthDemand?.length === 12
  return (
    <TableRow>
      <TableCell className="pl-4 whitespace-normal">
        <span className="font-medium">{kind.name}</span>
        {!kind.core && <span className="ml-1.5 text-xs text-muted-foreground">niszowy</span>}
        {kind.note && <p className="max-w-md text-xs text-pretty text-muted-foreground">{kind.note}</p>}
      </TableCell>
      {described ? (
        MONTHS.map((month, index) => {
          const demand = kind.monthDemand?.[index] ?? 0
          const origin = kind.monthOrigins?.[index] ?? '-'
          return (
            <TableCell key={month} className="px-0.5">
              <span
                title={`${month}: popyt ${demand}, ${originLabel(origin)}`}
                className={cn(
                  'grid h-8 min-w-9 place-items-center rounded-md text-xs font-medium tabular-nums',
                  monthClass(demand, origin),
                )}
              >
                {demand}
              </span>
            </TableCell>
          )
        })
      ) : (
        <TableCell colSpan={12} className="text-center text-muted-foreground">
          sezon jeszcze nieopisany
        </TableCell>
      )}
      <TableCell className="text-right tabular-nums">
        {kind.shelfLifeDays == null ? '–' : `${kind.shelfLifeDays} dni`}
      </TableCell>
      <TableCell className="text-right tabular-nums">{kind.articles.length}</TableCell>
      {onEdit && (
        <TableCell className="pr-4">
          <Button variant="ghost" size="icon-sm" aria-label={`Popraw: ${kind.name}`} title="Popraw" onClick={onEdit}>
            <PencilIcon />
          </Button>
        </TableCell>
      )}
    </TableRow>
  )
}

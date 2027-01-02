import { CheckIcon, ClipboardCopyIcon, TriangleAlertIcon, Undo2Icon } from 'lucide-react'
import { type ReactNode, useMemo, useState } from 'react'
import { useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { SegmentedField, SwitchField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { HowTo } from '@/components/HowTo'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { ReportFreshness } from '@/components/ReportFreshness'
import { SearchInput } from '@/components/SearchInput'
import { SortableHead } from '@/components/SortableHead'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useAgentComputers } from '@/features/agent-macros/api'
import { RemoteMacroButton, RemoteMacroStatus, useRemoteMacro } from '@/features/agent-macros/RemoteMacro'
import { useCan } from '@/features/auth/api'
import { countFormat, formatQuantity } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import { mercalysOpenLine } from '@/lib/mercalys-login'
import { matchesSearch } from '@/lib/search'
import { nextSort, type SortAccessors, sortRows, type SortState } from '@/lib/table-sort'
import type { PluPriorityItem, PluPriorityReport, StoreSummary } from '@/lib/types'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

import {
  useAutomaticPluPriorities,
  usePluPriorities,
  useRefreshPluPriorities,
  useRunPluPriorities,
  useUndoPluPriorities,
} from './api'

type View = 'todo' | 'manual' | 'waiting'
type SortKey = 'name' | 'itm8' | 'ean' | 'stock'

const SORT: SortAccessors<PluPriorityItem, SortKey> = {
  name: (item) => item.name,
  itm8: (item) => item.itm8,
  ean: (item) => item.ean,
  stock: (item) => item.stock,
}

const shortItm8 = (itm8: string) => itm8.replace(/^0+(?=\d)/, '')
const pill = 'inline-flex items-center rounded-md px-1.5 py-0.5 text-xs font-medium whitespace-nowrap'
/** Pominięty przez makro artykuł zaznacza człowiek. */
const selectedByDefault = (item: PluPriorityItem) => !item.run?.failure

const VIEW_PARAMS: Record<View, string | null> = { todo: null, manual: 'reczne', waiting: 'czekaja' }
const viewOf = (param: string | null): View =>
  param === 'czekaja' ? 'waiting' : param === 'reczne' ? 'manual' : 'todo'

const errorText = (error: unknown) => (error instanceof ApiError ? error.message : 'Brak połączenia z serwerem')

/**
 * Artykuły rejonów 32 i 33 bez kodu PLU na EAN-ie priorytetowym według raportu kartoteki. Makro w Mercalys (tu albo
 * na komputerze sklepu, także samo po aktualizacji danych) usuwa PLU ze starego kodu wagi i zakłada nowe na kodzie
 * priorytetowym; Mercalys dodaje artykuł do oczekujących etykiet. Wynik widać w następnym raporcie kartoteki.
 */
export function PluPriorityPage() {
  const store = useCurrentStore()
  if (!store) {
    return (
      <>
        <PageHeader title="PLU na kodach priorytetowych" />
        <FullPageMessage title="Brak sklepu" description="PLU sprawdza się osobno w każdym sklepie." inline />
      </>
    )
  }
  return <StorePlu key={store.id} store={store} />
}

function StorePlu({ store }: { store: StoreSummary }) {
  const report = usePluPriorities(store.id)
  return (
    <>
      <span data-wide-page hidden />
      <PageHeader title="PLU na kodach priorytetowych" description={storeLabel(store)} />
      <HowTo
        id="plu-priority"
        className="mb-4"
        title="Jak uzupełnić PLU"
        steps={[
          'Lista pokazuje artykuły z rejonów 32 i 33, które w bazie danych nie mają kodu PLU, czyli nie mają go na kodzie priorytetowym.',
          'Zaznacz artykuły i wybierz „Wykonaj na wolnym komputerze” albo „Makro do Mercalys” (Alt+E na tym komputerze). Makro usuwa PLU ze starego kodu wagi, zakłada nowe na kodzie priorytetowym z tym samym składem i wpisuje „KOD:” z nowym numerem.',
          'Mercalys dodaje artykuł do oczekujących etykiet, więc cenówka z nowym kodem drukuje się z nimi.',
          'Artykuły przechodzą do „Czekają na raport”. Po wgraniu nowej bazy danych zrobione znikają, a niezrobione wracają na listę.',
        ]}
      />
      {report.isError ? (
        <Card className="items-center px-6 py-8 text-center">
          <p className="font-medium">{errorText(report.error)}</p>
          <Button variant="outline" onClick={() => void report.refetch()}>
            Spróbuj ponownie
          </Button>
        </Card>
      ) : !report.data ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : (
        <PluList storeId={store.id} report={report.data} />
      )}
    </>
  )
}

function PluList({ storeId, report }: { storeId: string; report: PluPriorityReport }) {
  const [params, setParams] = useSearchParams()
  const view = viewOf(params.get('widok'))
  const { text: query, setText: setQuery } = useSearchParamText('szukaj')
  const [sort, setSort] = useState<SortState<SortKey>>({ key: 'name', direction: 'asc' })
  const [checks, setChecks] = useState<Map<string, boolean>>(new Map())
  const canEdit = useCan('PLU_PRIORITY', 'EDIT')
  const { data: computers = [] } = useAgentComputers(storeId, canEdit)
  const refresh = useRefreshPluPriorities(storeId)
  const remote = useRemoteMacro(storeId, {
    matches: (job) => job.kind === 'PLU_PRIORITY',
    onFinished: () => void refresh(),
  })
  const automatic = useAutomaticPluPriorities(storeId)
  const run = useRunPluPriorities(storeId)
  const undo = useUndoPluPriorities(storeId)

  const todo = useMemo(() => report.items.filter((item) => item.status !== 'WAITING' && !item.manual), [report.items])
  const manual = useMemo(() => report.items.filter((item) => item.status !== 'WAITING' && item.manual), [report.items])
  const waiting = useMemo(() => report.items.filter((item) => item.status === 'WAITING'), [report.items])
  const shown = useMemo(
    () =>
      sortRows(
        (view === 'todo' ? todo : view === 'manual' ? manual : waiting).filter((item) =>
          matchesSearch([item.name, item.brand, item.ean, item.itm8, item.nomenclature, ...item.otherEans], query),
        ),
        SORT,
        sort,
      ),
    [view, todo, manual, waiting, query, sort],
  )
  const isChecked = (item: PluPriorityItem) => checks.get(item.itm8) ?? selectedByDefault(item)
  const check = (items: PluPriorityItem[], value: boolean) =>
    setChecks((current) => {
      const next = new Map(current)
      items.forEach((item) => next.set(item.itm8, value))
      return next
    })
  // Zlecamy tylko to, co widać: wyszukiwanie zawęża też zaznaczenie.
  const selectable = view !== 'waiting'
  const chosen = selectable ? shown.filter(isChecked) : []
  const allChecked = shown.length > 0 && chosen.length === shown.length
  const itm8s = () => chosen.map((item) => item.itm8)

  const onError = (error: unknown) => {
    toast.error(errorText(error))
  }
  const undoRuns = (ids: string[], message: string) =>
    undo.mutate(
      { ids },
      {
        onSuccess: () =>
          toast(message, {
            action: { label: 'Przywróć', onClick: () => undo.mutate({ ids, restore: true }, { onError }) },
          }),
        onError,
      },
    )

  const startRemotely = async (agentId?: string) => {
    await remote.run({ macro: 'plu-priorities', itm8s: itm8s(), agentId })
    // Wynik artykułów serwer zapisuje tuż po makrze; potem i tak przyjdzie wiadomość na żywo.
    await refresh()
  }

  const switchAutomatic = (enabled: boolean) =>
    automatic.mutate(enabled, {
      onSuccess: () =>
        toast.success(enabled ? 'Włączono zakładanie PLU po aktualizacji danych' : 'Wyłączono zakładanie PLU'),
      onError,
    })

  const start = async (macro: boolean) => {
    try {
      const result = await run.mutateAsync({ macro, itm8s: itm8s() })
      const undoAction = {
        label: 'Cofnij',
        onClick: () => undoRuns(result.runIds, 'Artykuły wróciły na listę'),
      }
      if (result.macro === null) {
        toast.success(`Oznaczono jako zrobione: ${result.runIds.length}`, { action: undoAction })
        return
      }
      try {
        await navigator.clipboard.writeText(
          result.macro.replace(/WINOPEN\|([^\r\n]*)/, (_, window: string) => mercalysOpenLine(window)),
        )
      } catch {
        await undo.mutateAsync({ ids: result.runIds })
        toast.error('Nie udało się skopiować makra do schowka')
        return
      }
      toast.success(`Makro w schowku: artykułów ${result.runIds.length}`, {
        description: 'Naciśnij lewy Alt+E, żeby uruchomić je w Mercalys.',
        action: undoAction,
      })
    } catch (error) {
      onError(error)
    }
  }

  if (!report.catalogGeneratedAt || (report.total > 0 && report.unknown === report.total)) {
    return (
      <Card className="items-center gap-2 px-6 py-10 text-center">
        <TriangleAlertIcon aria-hidden className="size-6 text-amber-600 dark:text-amber-400" />
        <p className="font-medium">
          {report.catalogGeneratedAt ? 'Baza danych jest bez kolumny PLU' : 'Sklep nie ma jeszcze wgranej bazy danych'}
        </p>
        <p className="max-w-md text-sm text-muted-foreground">
          {report.catalogGeneratedAt
            ? 'Wgraj w Imporcie danych bazę danych z kolumną PLU, żeby sprawdzić kody PLU.'
            : 'Wgraj bazę danych w Imporcie danych, żeby sprawdzić kody PLU.'}
        </p>
      </Card>
    )
  }

  return (
    <>
      <div className="mb-3 flex flex-wrap items-center gap-x-3 gap-y-1 text-sm text-muted-foreground tabular-nums">
        <span>
          Rejony {report.regions.join(' i ')}: {countFormat.format(report.total)} artykułów,{' '}
          {countFormat.format(report.withPlu)} z PLU na kodzie priorytetowym
          {report.unknown > 0 && `, ${countFormat.format(report.unknown)} bez danych o PLU`}
        </span>
        <ReportFreshness generatedAt={report.catalogGeneratedAt} />
      </div>

      {canEdit && (
        <SwitchField
          className="mb-3 bg-card"
          label="Zakładaj PLU po aktualizacji danych"
          description="Codziennie po wgraniu nowej bazy danych preferowany komputer sklepu sam przenosi albo zakłada PLU na kodzie priorytetowym. Artykuły do ręcznej poprawy zostają dla Ciebie."
          checked={report.automatic}
          onCheckedChange={switchAutomatic}
          disabled={automatic.isPending}
        />
      )}

      <div className="mb-3 flex flex-wrap items-center gap-3">
        <SegmentedField<View>
          label="Widok"
          value={view}
          onChange={(next) =>
            setParams(
              (current) => {
                const updated = new URLSearchParams(current)
                const param = VIEW_PARAMS[next]
                if (param) updated.set('widok', param)
                else updated.delete('widok')
                return updated
              },
              { replace: true },
            )
          }
          options={[
            { value: 'todo', label: `Bez PLU (${todo.length})` },
            ...(manual.length > 0 || view === 'manual'
              ? [{ value: 'manual' as const, label: `Do ręcznej poprawy (${manual.length})` }]
              : []),
            { value: 'waiting', label: `Czekają na raport (${waiting.length})` },
          ]}
        />
        <div className="min-w-64 flex-1">
          <SearchInput value={query} onChange={setQuery} placeholder="Szukaj: nazwa, EAN, ITM8, marka, nomenklatura" />
        </div>
        {selectable && (
          <div className="flex flex-wrap items-center gap-2">
            <Button
              variant="outline"
              disabled={chosen.length === 0 || run.isPending}
              title="PLU ustawione w Mercalys bez makra: artykuły czekają na następny raport kartoteki"
              onClick={() => void start(false)}
            >
              <CheckIcon />
              Zrobione ręcznie ({chosen.length})
            </Button>
            {view === 'todo' && (
              <Button
                variant="outline"
                disabled={chosen.length === 0 || remote.busy}
                loading={run.isPending}
                title="Makro do schowka: lewy Alt+E uruchamia je w Mercalys na tym komputerze"
                onClick={() => void start(true)}
              >
                <ClipboardCopyIcon />
                Makro do Mercalys ({chosen.length})
              </Button>
            )}
            {view === 'todo' && canEdit && computers.length > 0 && (
              <RemoteMacroButton
                computers={computers}
                label={`Wykonaj na wolnym komputerze (${chosen.length})`}
                busy={remote.busy}
                disabled={chosen.length === 0 || remote.busy}
                onRun={(agentId) => void startRemotely(agentId)}
              />
            )}
          </div>
        )}
      </div>
      {remote.job && (
        <div className="mb-3">
          <RemoteMacroStatus
            job={remote.job}
            onCancel={remote.cancel}
            onClose={remote.close}
            onResume={remote.resume}
          />
        </div>
      )}

      {view === 'manual' && (
        <p className="mb-3 text-sm text-muted-foreground">
          Kod priorytetowy tych artykułów nie jest kodem wagi (np. EAN producenta), więc makro nie założy na nim PLU dla
          wagi. Zmień w Mercalys kod priorytetowy albo popraw PLU ręcznie, a potem oznacz artykuły jako zrobione.
        </p>
      )}
      {shown.length === 0 ? (
        <Card className="items-center gap-1 px-6 py-10 text-center">
          <p className="font-medium">
            {query
              ? 'Brak artykułów dla tego wyszukiwania'
              : view === 'todo'
                ? 'Wszystkie artykuły mają PLU na kodzie priorytetowym'
                : view === 'manual'
                  ? 'Nic nie czeka na ręczną poprawę'
                  : 'Nic nie czeka na raport kartoteki'}
          </p>
        </Card>
      ) : (
        <Card className="overflow-x-auto py-0">
          <Table className="tabular-nums">
            <TableHeader>
              <TableRow className="hover:bg-transparent">
                {selectable && (
                  <TableHead className="w-8 pl-4">
                    <input
                      type="checkbox"
                      checked={allChecked}
                      onChange={() => check(shown, !allChecked)}
                      aria-label={allChecked ? 'Odznacz wszystkie' : 'Zaznacz wszystkie widoczne'}
                      className="size-4 accent-blue-600"
                    />
                  </TableHead>
                )}
                <SortHead column="name" sort={sort} onSort={setSort}>
                  Artykuł
                </SortHead>
                <SortHead column="itm8" sort={sort} onSort={setSort}>
                  ITM8
                </SortHead>
                <SortHead column="ean" sort={sort} onSort={setSort}>
                  Kod priorytetowy
                </SortHead>
                <TableHead>Inne kody wagi</TableHead>
                <SortHead column="stock" sort={sort} onSort={setSort} right>
                  Stan
                </SortHead>
                <TableHead className="pr-4">{selectable ? 'Uwagi' : 'Zlecone'}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {shown.map((item) => (
                <PluRow
                  key={item.itm8}
                  item={item}
                  checked={selectable ? isChecked(item) : null}
                  onCheck={(value) => check([item], value)}
                  onUndo={() => item.run && undoRuns([item.run.id], 'Artykuł wrócił na listę')}
                />
              ))}
            </TableBody>
          </Table>
        </Card>
      )}
    </>
  )
}

function SortHead({
  column,
  sort,
  onSort,
  right,
  children,
}: {
  column: SortKey
  sort: SortState<SortKey>
  onSort: (sort: SortState<SortKey>) => void
  right?: boolean
  children: ReactNode
}) {
  return (
    <SortableHead
      column={column}
      sort={sort}
      onSort={(key) => onSort(nextSort(sort, key))}
      align={right ? 'right' : 'left'}
    >
      {children}
    </SortableHead>
  )
}

function PluRow({
  item,
  checked,
  onCheck,
  onUndo,
}: {
  item: PluPriorityItem
  /** `null`: artykuł czeka na raport, bez zaznaczania. */
  checked: boolean | null
  onCheck: (value: boolean) => void
  onUndo: () => void
}) {
  return (
    <TableRow>
      {checked !== null && (
        <TableCell className="w-8 pl-4">
          <input
            type="checkbox"
            checked={checked}
            onChange={(event) => onCheck(event.target.checked)}
            aria-label={`Zaznacz: ${item.name ?? item.ean}`}
            className="size-4 accent-blue-600"
          />
        </TableCell>
      )}
      <TableCell className={cn('max-w-96 whitespace-normal', checked === null && 'pl-4')}>
        <p className="font-medium">
          {item.name ?? 'Bez nazwy'}
          <ArticleStatsButton article={item} className="ml-1" />
        </p>
        <p className="text-xs text-muted-foreground">{[item.brand, item.nomenclature].filter(Boolean).join(' · ')}</p>
      </TableCell>
      <TableCell>{shortItm8(item.itm8)}</TableCell>
      <TableCell className="font-medium">{item.ean}</TableCell>
      <TableCell className="text-sm whitespace-normal text-muted-foreground">
        {item.otherEans.length === 0 ? '–' : item.otherEans.join(', ')}
      </TableCell>
      <TableCell className="text-right">{item.stock == null ? '–' : formatQuantity(item.stock)}</TableCell>
      <TableCell className="pr-4 whitespace-normal">
        {checked === null ? (
          <WaitingRun item={item} onUndo={onUndo} />
        ) : (
          <span className="flex flex-wrap gap-1">
            {!item.active && (
              <span className={cn(pill, 'bg-zinc-200 text-zinc-950 dark:bg-zinc-700 dark:text-zinc-100')}>
                nieaktywny
              </span>
            )}
            {item.manual && (
              <span
                className={cn(
                  pill,
                  'bg-amber-200 whitespace-normal text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
                )}
              >
                {item.manual}
              </span>
            )}
            {item.status === 'FAILED' && item.run && (
              <span
                className={cn(pill, 'bg-red-200 whitespace-normal text-red-950 dark:bg-red-900/70 dark:text-red-100')}
              >
                {item.run.failure
                  ? `makro pominęło ${dateTime(item.run.createdAt)}: ${item.run.failure}`
                  : `bez PLU po zleceniu z ${dateTime(item.run.createdAt)}`}
              </span>
            )}
          </span>
        )}
      </TableCell>
    </TableRow>
  )
}

function WaitingRun({ item, onUndo }: { item: PluPriorityItem; onUndo: () => void }) {
  if (!item.run) return null
  return (
    <span className="flex items-center gap-2 text-sm">
      <span>
        {RUN_LABELS[item.run.source]} {dateTime(item.run.createdAt)}
        {item.run.createdBy && <span className="block text-xs text-muted-foreground">{item.run.createdBy}</span>}
      </span>
      <Button variant="ghost" size="sm" className="ml-auto" onClick={onUndo}>
        <Undo2Icon />
        Cofnij
      </Button>
    </span>
  )
}

const RUN_LABELS = { MACRO: 'makro', MANUAL: 'ręcznie', AGENT: 'po aktualizacji danych' } as const

const dateTime = (iso: string) =>
  new Date(iso).toLocaleString('pl-PL', { day: 'numeric', month: 'numeric', hour: '2-digit', minute: '2-digit' })

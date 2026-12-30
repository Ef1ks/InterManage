import { type ReactNode, useDeferredValue, useState } from 'react'
import { ChevronRightIcon, FileTextIcon } from 'lucide-react'
import { Link, useSearchParams } from 'react-router'

import { SegmentedField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { HowTo } from '@/components/HowTo'
import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { positions, transferTitle } from '@/features/assistant/transfer-notes'
import { needsTarget, type TransferNote } from '@/features/assistant/transfer-notes-api'
import { useCan } from '@/features/auth/api'
import { formatDocumentDate } from '@/features/documents/format'
import { matchesSearch } from '@/lib/search'
import { cn } from '@/lib/utils'

import {
  movementQuery,
  needsCorrection,
  needsPair,
  type TransferBoard,
  type TransferMovement,
  useTransferBoard,
  useTransferCounts,
} from './api'
import { FilesMenu } from './FilesMenu'
import { formatMoment, isIssuer, MovementActions, MovementStatusPill, type OpenNote } from './MovementView'
import { transferPaths } from './paths'
import { TransferNoteDialog } from './TransferNoteDialog'
import { UnassignedTransfers } from './UnassignedTransfers'

type View = 'incoming' | 'outgoing'

type Group = { title: string; hint?: string; movements: TransferMovement[]; drafts?: TransferNote[]; empty?: string }

function incomingGroups({ incoming }: TransferBoard): Group[] {
  const having = (...statuses: TransferMovement['status'][]) =>
    incoming.filter(({ status, dismissal }) => !dismissal && statuses.includes(status))
  return [
    {
      title: 'Przyjęte bez wydania',
      hint: 'Towar jest na stanie, a drugi sklep go nie wydał. Wskaż wydanie, gdy się pojawi, albo skoryguj przyjęcie.',
      movements: having('UNISSUED'),
    },
    {
      title: 'Do przyjęcia na komputerze',
      hint: 'Magazynier przeliczył towar. Sprawdź ilości i kliknij „Przyjmij MM”.',
      movements: having('COUNTED'),
      empty: 'Żadna przeliczona MM nie czeka na komputer.',
    },
    {
      title: 'Czekają na przeliczenie',
      hint: 'Magazynier liczy towar w telefonie, w „Przyjęciu MM”.',
      movements: having('WAITING', 'RECOUNT').filter(({ legacy }) => !legacy),
      empty: 'Żaden sklep nie wysłał nowego towaru.',
    },
    { title: 'Komputer przyjmuje', movements: having('UNDERWAY') },
    {
      title: 'Zaległe',
      hint: 'Wydane, zanim ruszyła kontrola ilości. Nie trzeba ich liczyć: Aderon sklepu wskazuje dokument przyjęcia albo opisuje, jak towar przyjęto.',
      movements: incoming.filter(({ legacy, dismissal }) => legacy && !dismissal),
    },
    { title: 'Zakończone w ostatnich 30 dniach', movements: having('RECEIVED', 'DIFFERENCE', 'WITHDRAWN') },
    {
      title: 'Usunięte z listy',
      hint: 'Bez przeliczania. Po 30 dniach są już tylko w Raporcie MM.',
      movements: incoming.filter(({ dismissal }) => dismissal),
    },
  ]
}

function outgoingGroups({ outgoing, drafts }: TransferBoard): Group[] {
  const failed = outgoing.filter(({ issue }) => issue?.status === 'FAILED')
  const unissued = outgoing.filter(({ status }) => status === 'UNISSUED')
  const rest = outgoing.filter((movement) => !failed.includes(movement) && !unissued.includes(movement))
  const differences = rest.filter(needsCorrection)
  const underway = rest.filter(
    (movement) =>
      (['WAITING', 'COUNTED', 'UNDERWAY', 'RECOUNT'].includes(movement.status) && !movement.dismissal) ||
      (movement.correctionId !== null && !movement.explanation),
  )
  return [
    {
      title: 'Drugi sklep przyjął towar bez wydania',
      hint: 'Wskaż MM, którą ten towar wyszedł. Jeśli jej nie było, utwórz ją.',
      movements: unissued,
    },
    {
      title: 'Do dokończenia',
      hint: 'MM bez sklepu albo z nierozpoznanym towarem. Drugi sklep jeszcze ich nie widzi.',
      movements: [],
      drafts,
    },
    {
      title: 'Nie weszły do Mercalys',
      hint: 'Drugi sklep już je widzi, ale w Mercalys tego sklepu jeszcze ich nie ma.',
      movements: failed,
    },
    {
      title: 'Różnice do wprowadzenia',
      hint: 'Drugi sklep przyjął inną ilość. Wprowadź poprawki albo poproś o ponowne przeliczenie.',
      movements: differences,
    },
    { title: 'W drodze', movements: underway, empty: 'Żadna wydana MM nie czeka na drugi sklep.' },
    {
      title: 'Zakończone w ostatnich 30 dniach',
      movements: rest.filter((movement) => !differences.includes(movement) && !underway.includes(movement)),
    },
  ]
}

const matches = (movement: TransferMovement, query: string) =>
  matchesSearch(
    [
      movement.number,
      movement.fromStore,
      movement.toStore,
      formatDocumentDate(movement.date),
      ...movement.lines.flatMap(({ name, ean }) => [name, ean]),
    ],
    query,
  )

/** Panel „MM między sklepami”: co przyszło, co wyszło i na co każda MM czeka. */
export function TransferPanel({ storeId }: { storeId: string }) {
  const [params, setParams] = useSearchParams()
  const view: View = params.get('widok') === 'wydane' ? 'outgoing' : 'incoming'
  const board = useTransferBoard(storeId)
  const counts = useTransferCounts(storeId, true)
  const canEdit = useCan('TRANSFERS', 'EDIT')
  const [query, setQuery] = useState('')
  const deferredQuery = useDeferredValue(query)
  const [note, setNote] = useState<OpenNote | null>(null)

  if (board.isError) {
    return (
      <FullPageMessage
        title="Nie udało się wczytać MM"
        action={{ label: 'Spróbuj ponownie', onClick: () => void board.refetch() }}
        inline
      />
    )
  }
  const data = board.data
  const open = {
    incoming:
      (counts.data?.unassignedReceipts ?? 0) +
      (data?.incoming.filter(
        (movement) =>
          needsPair(movement) ||
          (!movement.legacy && !movement.dismissal && ['COUNTED', 'WAITING', 'RECOUNT'].includes(movement.status)),
      ).length ?? 0),
    outgoing:
      (data?.drafts.length ?? 0) +
      (counts.data?.unassigned ?? 0) +
      (data?.outgoing.filter(
        (movement) => movement.issue?.status === 'FAILED' || needsCorrection(movement) || needsPair(movement),
      ).length ?? 0),
  }
  const groups = data && (view === 'incoming' ? incomingGroups(data) : outgoingGroups(data))
  const searching = deferredQuery.trim() !== ''
  const shown = groups
    ?.map((group) => ({
      ...group,
      movements: group.movements.filter((movement) => matches(movement, deferredQuery)),
      drafts: group.drafts?.filter((draft) =>
        matchesSearch([transferTitle(draft), draft.authorName, ...draft.lines.map(({ name }) => name)], deferredQuery),
      ),
    }))
    .filter(
      ({ movements, drafts = [], empty }) =>
        movements.length > 0 || drafts.length > 0 || (!searching && empty !== undefined),
    )

  return (
    <>
      <HowTo
        id="transfer-panel"
        title="Jak działa MM między sklepami"
        className="mb-6"
        steps={[
          'Sklep wydaje towar: MM z asystenta, kolektora, Wprowadzania danych albo zamówienia garmażu od razu trafia do drugiego sklepu.',
          'Magazynier drugiego sklepu liczy towar w telefonie i obok widzi ilości z dokumentu.',
          'Potem ktoś klika tu „Przyjmij MM”, może to być ta sama osoba, a komputer sklepu wprowadza przyjęcie do Mercalys.',
          'Gdy ilości się różnią, sklep wydający wprowadza poprawki albo prosi o ponowne przeliczenie.',
          'Każda MM musi mieć parę w drugim sklepie. Przyjęcie bez wydania zostaje na liście, aż ktoś wskaże wydanie albo skoryguje przyjęcie.',
        ]}
      />
      <div className="mb-6 flex flex-wrap items-center gap-3">
        <SegmentedField<View>
          label="Kierunek"
          options={[
            { value: 'incoming', label: open.incoming ? `Przychodzące (${open.incoming})` : 'Przychodzące' },
            { value: 'outgoing', label: open.outgoing ? `Wydane (${open.outgoing})` : 'Wydane' },
          ]}
          value={view}
          onChange={(next) => setParams(next === 'outgoing' ? { widok: 'wydane' } : {}, { replace: true })}
        />
        <SearchInput
          className="w-full sm:w-80"
          value={query}
          onChange={setQuery}
          placeholder="Szukaj: sklep, numer, artykuł"
        />
        <Button
          variant="outline"
          size="lg"
          className="sm:ml-auto"
          nativeButton={false}
          render={<Link to={transferPaths.report} />}
        >
          <FileTextIcon data-icon="inline-start" />
          Raport MM
        </Button>
      </div>
      <UnassignedTransfers key={view} storeId={storeId} receipts={view === 'incoming'} query={deferredQuery} />
      {!shown ? (
        <LoadingPanel className="h-72 rounded-xl" />
      ) : shown.length === 0 ? (
        <p className="py-16 text-center text-sm text-muted-foreground">Żadna MM nie pasuje do wyszukiwania.</p>
      ) : (
        <div className="grid grid-cols-1 gap-8">
          {shown.map(({ title, hint, movements, drafts = [], empty }) => {
            const count = movements.length + drafts.length
            return (
              <section key={title} aria-label={title}>
                <h2 className="font-semibold">
                  {title}
                  {count > 0 && <span className="ml-2 font-normal text-muted-foreground tabular-nums">{count}</span>}
                </h2>
                {count === 0 ? (
                  <p className="mt-1 text-sm text-muted-foreground">{empty}</p>
                ) : (
                  <>
                    {hint && <p className="mt-0.5 text-sm text-muted-foreground">{hint}</p>}
                    <Card className="mt-2 gap-0 py-0">
                      <ul className="divide-y">
                        {drafts.map((draft) => (
                          <DraftRow key={draft.id} draft={draft} canEdit={canEdit} onOpenNote={setNote} />
                        ))}
                        {movements.map((movement) => (
                          <MovementRow
                            key={movementQuery(movement)}
                            storeId={storeId}
                            movement={movement}
                            onOpenNote={setNote}
                          />
                        ))}
                      </ul>
                    </Card>
                  </>
                )}
              </section>
            )
          })}
        </div>
      )}
      <TransferNoteDialog
        storeId={storeId}
        noteId={note?.id ?? null}
        title={note?.title ?? 'MM'}
        onClose={() => setNote(null)}
      />
    </>
  )
}

const DAY = 24 * 60 * 60 * 1000
const OPEN: TransferMovement['status'][] = ['WAITING', 'COUNTED', 'UNDERWAY', 'RECOUNT']

function MovementRow({
  storeId,
  movement,
  onOpenNote,
}: {
  storeId: string
  movement: TransferMovement
  onOpenNote: (note: OpenNote) => void
}) {
  const issuer = isIssuer(movement, storeId)
  // Czas otwarcia listy wystarcza: opóźnienie liczymy w dniach.
  const [now] = useState(() => Date.now())
  const waits =
    !movement.dismissal &&
    (OPEN.includes(movement.status) || (issuer && needsCorrection(movement)) || needsPair(movement)) &&
    movement.since
  const late = waits && now - new Date(movement.since!).getTime() > DAY
  return (
    <Row
      to={transferPaths.movement(movement)}
      title={issuer ? `Do ${movement.toStore}` : `Od ${movement.fromStore}`}
      details={
        <>
          {movement.number} · {formatDocumentDate(movement.date)} · {positions(movement.lines.length)}
          {waits && (
            <span className={cn(late && 'font-medium text-amber-800 dark:text-amber-300')}>
              {' '}
              · czeka od {formatMoment(movement.since!)}
            </span>
          )}
          {movement.status === 'COUNTED' && movement.count?.by && ` · przeliczenie: ${movement.count.by}`}
        </>
      }
    >
      <MovementStatusPill movement={movement} />
      <MovementActions storeId={storeId} movement={movement} compact onOpenNote={onOpenNote} />
      <FilesMenu storeId={storeId} movement={movement} />
    </Row>
  )
}

function DraftRow({
  draft,
  canEdit,
  onOpenNote,
}: {
  draft: TransferNote
  canEdit: boolean
  onOpenNote: (note: OpenNote) => void
}) {
  const open = () => onOpenNote({ id: draft.id, title: transferTitle(draft) })
  return (
    <Row
      onOpen={open}
      title={transferTitle(draft)}
      details={
        <>
          {formatMoment(draft.createdAt)} · {positions(draft.lines.filter((line) => !line.removed).length)}
          {draft.authorName && ` · ${draft.authorName}`}
        </>
      }
    >
      <Button variant={canEdit ? 'default' : 'outline'} onClick={open}>
        {!canEdit ? 'Pokaż' : needsTarget(draft) ? 'Wybierz sklep' : 'Dokończ'}
      </Button>
    </Row>
  )
}

function Row({
  to,
  onOpen,
  title,
  details,
  children,
}: {
  to?: string
  onOpen?: () => void
  title: string
  details: ReactNode
  children: ReactNode
}) {
  const content = (
    <>
      <span className="min-w-0 flex-1">
        <span className="block font-medium wrap-anywhere">{title}</span>
        <span className="block text-muted-foreground">{details}</span>
      </span>
      <ChevronRightIcon
        aria-hidden
        className="size-4 shrink-0 text-muted-foreground transition-transform duration-150 group-hover:translate-x-0.5"
      />
    </>
  )
  const className =
    'group flex min-w-60 flex-1 items-center gap-3 rounded-md text-left text-sm tabular-nums outline-none focus-visible:ring-3 focus-visible:ring-ring/50'
  return (
    <li className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3">
      {to ? (
        <Link to={to} className={className}>
          {content}
        </Link>
      ) : (
        <button type="button" onClick={onOpen} className={className}>
          {content}
        </button>
      )}
      <div className="flex flex-wrap items-center gap-2">{children}</div>
    </li>
  )
}

import { useState } from 'react'
import {
  ClipboardCheckIcon,
  FileCheckIcon,
  FilePlus2Icon,
  LinkIcon,
  MessageSquareTextIcon,
  MessageSquareWarningIcon,
  PackageCheckIcon,
  PencilIcon,
  PrinterIcon,
  Trash2Icon,
  Undo2Icon,
} from 'lucide-react'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useTransferNoteActions } from '@/features/assistant/transfer-notes-api'
import { useCan } from '@/features/auth/api'
import { formatDocumentDate, formatQuantity } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError, printFile } from '@/lib/api'
import { cn } from '@/lib/utils'

import { useAdministersStore } from './access'
import {
  arrived,
  isUnresolved,
  lineDifference,
  type MovementLine,
  type MovementLineStatus,
  type MovementStatus,
  movementPdfPath,
  needsCorrection,
  needsPair,
  type TransferMovement,
  useDismissTransfer,
  useExplainTransfer,
  useOpenDifferences,
  usePairActions,
  useUnassignedActions,
} from './api'
import { ConfirmReceiptDialog } from './ConfirmReceiptDialog'
import { CountDialog } from './CountDialog'
import { DescriptionDialog } from './DescriptionDialog'
import { PairDialog } from './PairDialog'
import { transferPaths } from './paths'
import { signedText } from './quantity'
import { TransferNoteDialog } from './TransferNoteDialog'

const GOOD = 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100'
const BAD = 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100'
const WAIT = 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100'
const WORK = 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100'
const OTHER = 'bg-violet-200 text-violet-950 dark:bg-violet-900/70 dark:text-violet-100'

const STATUS: Record<MovementStatus, { label: string; tone: string }> = {
  WAITING: { label: 'Czeka na przeliczenie', tone: WAIT },
  WITHDRAWN: { label: 'Wycofana', tone: OTHER },
  COUNTED: { label: 'Przyjęta, czeka na komputer', tone: WORK },
  UNDERWAY: { label: 'Komputer przyjmuje', tone: WORK },
  RECOUNT: { label: 'Do ponownego przeliczenia', tone: WAIT },
  RECEIVED: { label: 'Zakończona', tone: GOOD },
  DIFFERENCE: { label: 'Zakończona, różnica', tone: BAD },
  UNISSUED: { label: 'Przyjęta bez wydania', tone: BAD },
}

const LINE_STATUS: Record<MovementLineStatus, { label: string; tone: string }> = {
  WAITING: { label: 'Czeka', tone: WAIT },
  RECEIVED: { label: 'Zgadza się', tone: GOOD },
  PARTIAL: { label: 'Przyszło mniej', tone: BAD },
  MISSING: { label: 'Nie przyszło', tone: BAD },
  EXCESS: { label: 'Przyszło więcej', tone: BAD },
  UNISSUED: { label: 'Bez wydania', tone: OTHER },
}

const pill = 'inline-flex rounded-full px-2.5 py-0.5 text-xs font-medium whitespace-nowrap'

const moment = new Intl.DateTimeFormat('pl-PL', {
  day: 'numeric',
  month: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
})
export const formatMoment = (value: string) => moment.format(new Date(value))

export function MovementStatusPill({ movement }: { movement: TransferMovement }) {
  const { label, tone } = STATUS[movement.status]
  if (movement.receiptId && movement.status === 'WITHDRAWN') {
    return <span className={cn(pill, GOOD)}>Skorygowana</span>
  }
  if (movement.status === 'UNISSUED') {
    return movement.correctionId ? (
      <span className={cn(pill, WORK)}>Korekta w toku</span>
    ) : (
      <span className={cn(pill, tone)}>{label}</span>
    )
  }
  if (movement.explanation) return <span className={cn(pill, GOOD)}>{label}, wyjaśniona</span>
  if (movement.dismissal) return <span className={cn(pill, OTHER)}>Usunięta z listy</span>
  if (movement.legacy) return <span className={cn(pill, OTHER)}>Zaległa</span>
  if (movement.status === 'DIFFERENCE' && movement.correctionId) {
    return <span className={cn(pill, WORK)}>Poprawki w toku</span>
  }
  return <span className={cn(pill, tone)}>{label}</span>
}

/** Która strona: ten sklep wydał towar (`issuer`) albo go przyjmuje. */
export const isIssuer = (movement: TransferMovement, storeId: string) => movement.fromStoreId === storeId

export type OpenNote = { id: string; title: string }

/**
 * Wszystko, co ten sklep może teraz zrobić z MM. `compact`: w wierszu listy, tylko to, na co MM czeka; wydruk
 * i rzadsze akcje są na jej stronie. `onOpenNote`: okno MM trzyma lista, bo wiersz po zmianie stanu przechodzi do innej
 * grupy i zabrałby otwarte okno ze sobą.
 */
export function MovementActions({
  storeId,
  movement,
  compact = false,
  onOpenNote,
}: {
  storeId: string
  movement: TransferMovement
  compact?: boolean
  onOpenNote?: (note: OpenNote) => void
}) {
  const canEdit = useCan('TRANSFERS', 'EDIT')
  const administers = useAdministersStore()
  const differences = useOpenDifferences(storeId)
  const navigate = useNavigate()
  const { correct, cancel, undoEntered } = useTransferNoteActions(storeId)
  const { unassign } = useUnassignedActions(storeId)
  const { unexplain } = useExplainTransfer(storeId)
  const { dismiss, restore } = useDismissTransfer(storeId)
  const pairs = usePairActions(storeId)
  const [pairing, setPairing] = useState(false)
  const [note, setOwnNote] = useState<OpenNote | null>(null)
  const setNote = onOpenNote ?? setOwnNote
  const [describing, setDescribing] = useState<'explain' | 'dispute' | null>(null)
  const [counting, setCounting] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const [printing, setPrinting] = useState(false)
  const issuer = isIssuer(movement, storeId)
  const receiver = movement.toStoreId === storeId
  const { status, issue } = movement
  // Zaległej nie trzeba liczyć, ale na jej stronie można.
  const listed = !movement.dismissal
  const toCount = receiver && listed && (status === 'WAITING' || status === 'RECOUNT') && !(compact && movement.legacy)
  const manages = receiver && canEdit && administers && status === 'WAITING'
  const toConfirm = manages && listed
  const manual = issuer
    ? movement.issue?.manual && movement.noteId
    : receiver && movement.receipts.findLast((receipt) => receipt.manual)?.id

  const linked = movement.receipts.find((receipt) => receipt.linkedAt)?.id
  const toPair = canEdit && needsPair(movement) ? movement.receiptId : null

  /** Przyjęcie i połączona MM mają osobne strony. */
  const show = (next: TransferMovement) => void navigate(transferPaths.movement(next), { replace: true })

  const print = async () => {
    setPrinting(true)
    try {
      await printFile(movementPdfPath(storeId, movement))
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się wydrukować MM')
    } finally {
      setPrinting(false)
    }
  }

  /** Zanim makro ruszy, MM wystarczy anulować; ta z Mercalys potrzebuje MM na minus. */
  const withdraw = () => {
    if (movement.noteId && issue && issue.status !== 'DONE') {
      cancel.mutate(movement.noteId)
      return
    }
    correct.mutate(
      {
        noteId: movement.noteId,
        documentId: movement.noteId ? null : movement.documentId,
        lines: movement.lines.map((line) => ({ itm8: line.itm8, quantity: 0 })),
      },
      { onSuccess: ({ id }) => setNote({ id, title: 'Wycofaj całą MM' }) },
    )
  }

  return (
    <div className="flex flex-wrap items-center gap-2">
      {toCount && (
        <Button variant="outline" onClick={() => setCounting(true)}>
          <ClipboardCheckIcon data-icon="inline-start" />
          Przelicz
        </Button>
      )}
      {toConfirm && (
        <Button variant={movement.legacy ? 'default' : 'outline'} onClick={() => setConfirming(true)}>
          <FileCheckIcon data-icon="inline-start" />
          Już w Mercalys
        </Button>
      )}
      {manages && listed && (
        <Button variant="ghost" loading={dismiss.isPending} onClick={() => dismiss.mutate(movement)}>
          <Trash2Icon data-icon="inline-start" />
          Usuń z listy
        </Button>
      )}
      {manages && !listed && (
        <Button variant="outline" loading={restore.isPending} onClick={() => restore.mutate(movement)}>
          <Undo2Icon data-icon="inline-start" />
          Przywróć
        </Button>
      )}
      {toPair && (
        <Button onClick={() => setPairing(true)}>
          <LinkIcon data-icon="inline-start" />
          Wskaż wydanie
        </Button>
      )}
      {toPair && issuer && (
        <Button
          variant="outline"
          loading={pairs.issue.isPending}
          onClick={() => pairs.issue.mutate(toPair, { onSuccess: ({ id }) => setNote({ id, title: 'Utwórz MM' }) })}
        >
          <FilePlus2Icon data-icon="inline-start" />
          Utwórz MM
        </Button>
      )}
      {toPair && receiver && (
        <Button
          variant="outline"
          loading={pairs.correct.isPending}
          onClick={() =>
            pairs.correct.mutate(toPair, { onSuccess: ({ id }) => setNote({ id, title: 'Skoryguj przyjęcie' }) })
          }
        >
          <Undo2Icon data-icon="inline-start" />
          Skoryguj przyjęcie
        </Button>
      )}
      {receiver && status === 'UNISSUED' && movement.correctionId && (
        <Button variant="outline" onClick={() => setNote({ id: movement.correctionId!, title: 'Korekta przyjęcia' })}>
          Pokaż korektę
        </Button>
      )}
      {receiver && status === 'COUNTED' && canEdit && movement.openReceiptId && (
        <Button onClick={() => setNote({ id: movement.openReceiptId!, title: 'Przyjmij MM' })}>
          <PackageCheckIcon data-icon="inline-start" />
          Przyjmij MM
        </Button>
      )}
      {receiver && status === 'UNDERWAY' && movement.openReceiptId && (
        <Button variant="outline" onClick={() => setNote({ id: movement.openReceiptId!, title: 'Przyjęcie MM' })}>
          Pokaż przyjęcie
        </Button>
      )}

      {issuer && movement.noteId && issue && (compact ? issue.status === 'FAILED' : issue.status !== 'DONE') && (
        <Button
          variant={issue.status === 'FAILED' ? 'default' : 'outline'}
          onClick={() => setNote({ id: movement.noteId!, title: 'Wydana MM' })}
        >
          {issue.status === 'FAILED' ? 'Sprawdź i ponów' : 'Pokaż MM'}
        </Button>
      )}
      {issuer && canEdit && needsCorrection(movement) && (
        <Button
          loading={differences.isPending}
          onClick={() =>
            differences.mutate(movement, { onSuccess: ({ id }) => setNote({ id, title: 'Wprowadź poprawki' }) })
          }
        >
          <PencilIcon data-icon="inline-start" />
          Wprowadź poprawki
        </Button>
      )}
      {issuer && movement.correctionId && (
        <Button variant="outline" onClick={() => setNote({ id: movement.correctionId!, title: 'Poprawki do MM' })}>
          Pokaż poprawki
        </Button>
      )}
      {issuer &&
        canEdit &&
        needsCorrection(movement) &&
        !movement.outside &&
        movement.dispute?.outcome !== 'CONFIRMED' && (
          <Button variant="outline" onClick={() => setDescribing('dispute')}>
            <MessageSquareWarningIcon data-icon="inline-start" />
            Nie zgadzam się
          </Button>
        )}
      {issuer && canEdit && !compact && status === 'WAITING' && issue?.status !== 'RUNNING' && (
        <Button variant="outline" loading={correct.isPending || cancel.isPending} onClick={withdraw}>
          <Undo2Icon data-icon="inline-start" />
          Wycofaj całą MM
        </Button>
      )}

      {!compact && (
        <>
          {administers && status !== 'UNISSUED' && isUnresolved(movement) && (
            <Button variant="outline" onClick={() => setDescribing('explain')}>
              <MessageSquareTextIcon data-icon="inline-start" />
              Wyjaśnione
            </Button>
          )}
          <Button variant="outline" loading={printing} onClick={() => void print()}>
            <PrinterIcon data-icon="inline-start" />
            Drukuj zestawienie
          </Button>
          {issuer && canEdit && status === 'WAITING' && !movement.noteId && !movement.legacy && movement.documentId && (
            <Button
              variant="outline"
              loading={unassign.isPending}
              onClick={() =>
                unassign.mutate(movement.documentId!, { onSuccess: () => void navigate(transferPaths.issued) })
              }
            >
              Zmień sklep
            </Button>
          )}
          {canEdit && linked && (
            <Button
              variant="ghost"
              loading={pairs.unlink.isPending}
              onClick={() => pairs.unlink.mutate(linked, { onSuccess: show })}
            >
              Cofnij połączenie
            </Button>
          )}
          {administers && canEdit && manual && !linked && !movement.correctionId && status !== 'WITHDRAWN' && (
            <Button
              variant="ghost"
              loading={undoEntered.isPending}
              onClick={() =>
                undoEntered.mutate(manual, {
                  // Cofnięte wydanie wraca do „wskaż sklep”, więc jego strony już nie ma.
                  onSuccess: (note) => {
                    if (note.status !== 'CANCELLED') return
                    if (issuer) void navigate(transferPaths.issued)
                    else if (status === 'UNISSUED') void navigate(transferPaths.panel)
                  },
                })
              }
            >
              {status === 'UNISSUED' ? 'Zmień sklep' : 'Cofnij „Wprowadzone ręcznie”'}
            </Button>
          )}
          {administers && movement.explanation && (
            <Button variant="ghost" loading={unexplain.isPending} onClick={() => unexplain.mutate(movement)}>
              Cofnij wyjaśnienie
            </Button>
          )}
        </>
      )}
      <TransferNoteDialog
        storeId={storeId}
        noteId={note?.id ?? null}
        title={note?.title ?? 'MM'}
        onClose={() => setOwnNote(null)}
      />
      <DescriptionDialog storeId={storeId} movement={movement} kind={describing} onClose={() => setDescribing(null)} />
      <ConfirmReceiptDialog
        storeId={storeId}
        movement={movement}
        open={confirming}
        onClose={() => setConfirming(false)}
      />
      <PairDialog
        storeId={storeId}
        movement={movement}
        open={pairing}
        onClose={() => setPairing(false)}
        onLinked={compact ? undefined : show}
      />
      <CountDialog storeId={storeId} movement={movement} open={counting} onOpenChange={setCounting} />
    </div>
  )
}

/** Kto i kiedy przeliczył i przyjął, spór i wyjaśnienie różnicy. */
export function MovementFacts({ movement }: { movement: TransferMovement }) {
  const { issue, count, dispute, receipts, corrections, explanation } = movement
  return (
    <>
      {issue?.status === 'FAILED' && (
        <p className={cn('rounded-lg px-3 py-2 text-sm wrap-anywhere whitespace-pre-line', BAD)}>
          <strong>MM nie weszła do Mercalys sklepu, który ją wydał.</strong> {issue.failure}
        </p>
      )}
      {issue?.manual && (
        <p className="text-sm text-muted-foreground">Wydanie wprowadzone ręcznie, bez komputera sklepu.</p>
      )}
      {(count || receipts.length > 0) && (
        <p className="text-sm text-muted-foreground tabular-nums">
          {count && (
            <span className="block">Przeliczenie: {[count.by, formatMoment(count.at)].filter(Boolean).join(', ')}</span>
          )}
          {receipts.map(({ id, number, date, by, countedBy, manual, note, linkedBy, linkedAt }, index) => (
            <span key={id ?? index} className="block">
              Przyjęcie:{' '}
              {[
                number,
                formatDocumentDate(date),
                countedBy && `przeliczenie: ${countedBy}`,
                manual ? `wprowadzone ręcznie${by ? `, potwierdza ${by}` : ''}` : by && `na komputerze: ${by}`,
                !countedBy && manual && 'bez przeliczenia',
              ]
                .filter(Boolean)
                .join(', ')}
              {linkedAt && (
                <span className="block">
                  Połączone z wydaniem: {[linkedBy, formatMoment(linkedAt)].filter(Boolean).join(', ')}
                </span>
              )}
              {note && <span className="block wrap-anywhere">Opis: {note}</span>}
            </span>
          ))}
        </p>
      )}
      {movement.dismissal && (
        <p className={cn('rounded-lg px-3 py-2 text-sm', OTHER)}>
          {movement.toStore} usunął tę MM z listy bez przeliczania (
          {[movement.dismissal.by, formatMoment(movement.dismissal.at)].filter(Boolean).join(', ')}).
        </p>
      )}
      {movement.status === 'UNISSUED' && (
        <p className={cn('rounded-lg px-3 py-2 text-sm', movement.correctionId ? 'bg-muted' : BAD)}>
          {movement.correctionId
            ? 'Korekta zdejmie cały przyjęty towar ze stanu, gdy wejdzie do Mercalys.'
            : `${movement.toStore} ma towar na stanie, a ${movement.fromStore} go nie wydał. Trzeba wskazać wydanie, utworzyć je albo skorygować przyjęcie.`}
        </p>
      )}
      {movement.outside && (
        <p className={cn('rounded-lg px-3 py-2 text-sm', OTHER)}>
          Przyjęta prosto w Mercalys, bez przeliczenia w aplikacji.
        </p>
      )}
      {dispute && (
        <p className={cn('rounded-lg px-3 py-2 text-sm wrap-anywhere', dispute.outcome === null ? WAIT : 'bg-muted')}>
          <strong>Nie zgadzam się{dispute.by && ` (${dispute.by}, ${formatMoment(dispute.at)})`}:</strong>{' '}
          {dispute.description}
          {dispute.outcome && dispute.resolvedAt && (
            <span className="block">
              {dispute.outcome === 'CONFIRMED'
                ? 'Po ponownym przeliczeniu ilości są te same'
                : 'Po ponownym przeliczeniu ilości się zmieniły'}
              {` (${[dispute.resolvedBy, formatMoment(dispute.resolvedAt)].filter(Boolean).join(', ')}).`}
            </span>
          )}
        </p>
      )}
      {corrections.map(({ id, number, by, at, entered, lines }) => (
        <div key={id} className="rounded-lg bg-muted px-3 py-2 text-sm wrap-anywhere tabular-nums">
          <p>
            <strong>
              {movement.receiptId ? `Korekta przyjęcia, ${movement.toStore}` : `Poprawka sklepu ${movement.fromStore}`}
              {entered ? '' : ', jeszcze nie w Mercalys'}:
            </strong>{' '}
            {[number, by, formatMoment(at)].filter(Boolean).join(', ')}
          </p>
          <ul>
            {lines.map((line, index) => (
              <li key={index}>
                {line.name ?? 'Artykuł bez nazwy'}: {signedText(line.quantity)} {line.unit}
              </li>
            ))}
          </ul>
        </div>
      ))}
      {explanation && (
        <p className={cn('rounded-lg px-3 py-2 text-sm wrap-anywhere', GOOD)}>
          <strong>Wyjaśnione{explanation.by && ` (${explanation.by})`}:</strong> {explanation.description}
        </p>
      )}
    </>
  )
}

export const hasLineDifference = (line: MovementLine) => (lineDifference(line) ?? 0) !== 0

/** Artykuły MM: ile wydano, ile przyszło, różnica i stan. */
export function MovementLines({
  storeId,
  movement,
  onlyDifferences = false,
}: {
  storeId: string
  movement: TransferMovement
  onlyDifferences?: boolean
}) {
  const lines = onlyDifferences ? movement.lines.filter(hasLineDifference) : movement.lines
  // ITM8 jest ze sklepu wydającego, a bez wydania z przyjmującego.
  const own = movement.receiptId ? movement.toStoreId : movement.fromStoreId
  const counted = movement.lines.some((line) => line.counted !== null)
  return (
    <div className="overflow-x-auto">
      <Table className="tabular-nums">
        <TableHeader>
          <TableRow className="hover:bg-transparent">
            <TableHead className="pl-4">Artykuł</TableHead>
            <TableHead className="text-right">Wydano</TableHead>
            <TableHead className="text-right">{counted ? 'Przeliczono' : 'Przyjęto'}</TableHead>
            <TableHead className="text-right max-sm:pr-4">Różnica</TableHead>
            <TableHead className="pr-4 max-sm:hidden">Stan</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {lines.map((line) => {
            const { label, tone } = LINE_STATUS[line.status]
            const difference = lineDifference(line)
            const quantity = line.status === 'WAITING' && line.counted === null ? null : arrived(line)
            return (
              <TableRow key={line.key}>
                <TableCell className="min-w-32 pl-4 whitespace-normal">
                  <span className="font-medium">{line.name ?? line.itm8}</span>
                  <ArticleStatsButton article={line} foreign={own !== storeId} className="ml-1" />
                  <span className="block text-xs text-muted-foreground">
                    {[line.brand, line.ean && `EAN ${line.ean}`].filter(Boolean).join(' · ')}
                  </span>
                  <span className="mt-1 block sm:hidden">
                    <span className={cn(pill, tone)}>{label}</span>
                  </span>
                </TableCell>
                <TableCell className="text-right">{line.issued !== null && formatQuantity(line.issued)}</TableCell>
                <TableCell className="text-right">{quantity === null ? '–' : formatQuantity(quantity)}</TableCell>
                <TableCell
                  className={cn(
                    'text-right font-semibold max-sm:pr-4',
                    difference !== null && difference !== 0 && 'text-red-700 dark:text-red-300',
                  )}
                >
                  {difference === null ? '–' : signedText(difference)}
                </TableCell>
                <TableCell className="pr-4 max-sm:hidden">
                  <span className={cn(pill, tone)}>{label}</span>
                </TableCell>
              </TableRow>
            )
          })}
        </TableBody>
      </Table>
    </div>
  )
}

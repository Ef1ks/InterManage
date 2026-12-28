import { useState } from 'react'
import { MessageSquareTextIcon, PackageCheckIcon, PencilIcon, PrinterIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Form, FormActions, TextareaField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCanEditTransferNotes, useTransferNoteActions } from '@/features/assistant/transfer-notes-api'
import { formatDocumentDate, formatQuantity } from '@/features/documents/format'
import { TransferNoteDialog } from '@/features/documents/TransferNoteDialog'
import {
  isUnresolved,
  leftToReceive,
  movementPdfPath,
  type MovementLineStatus,
  type MovementStatus,
  type TransferMovement,
  useExplainTransfer,
  useOpenReceipt,
} from '@/features/documents/transfers-api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError, printFile } from '@/lib/api'
import { cn } from '@/lib/utils'

const GOOD = 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100'
const BAD = 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100'
const WAIT = 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100'
const WORK = 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100'
const OTHER = 'bg-violet-200 text-violet-950 dark:bg-violet-900/70 dark:text-violet-100'

const STATUS: Record<MovementStatus, { label: string; tone: string }> = {
  WAITING: { label: 'Czeka na przyjęcie', tone: WAIT },
  UNDERWAY: { label: 'W trakcie przyjmowania', tone: WORK },
  RECEIVED: { label: 'Przyjęta w całości', tone: GOOD },
  DIFFERENCE: { label: 'Różnica', tone: BAD },
  UNISSUED: { label: 'Przyjęta bez wydania', tone: OTHER },
}

const LINE_STATUS: Record<MovementLineStatus, { label: string; tone: string }> = {
  WAITING: { label: 'Czeka', tone: WAIT },
  RECEIVED: { label: 'Przyjęty', tone: GOOD },
  PARTIAL: { label: 'Przyjęty częściowo', tone: BAD },
  MISSING: { label: 'Nieprzyjęty', tone: BAD },
  EXCESS: { label: 'Przyjęto więcej', tone: BAD },
  UNISSUED: { label: 'Przyjęty bez wydania', tone: OTHER },
}

const pill = 'inline-flex rounded-full px-2.5 py-0.5 text-xs font-medium whitespace-nowrap'

export function MovementStatusPill({ movement }: { movement: TransferMovement }) {
  const { label, tone } = STATUS[movement.status]
  return movement.explanation ? (
    <span className={cn(pill, GOOD)}>{label}, wyjaśniona</span>
  ) : (
    <span className={cn(pill, tone)}>{label}</span>
  )
}

/** „Przyjmij MM” z oknem przyjęcia; w toku otwiera to, które już jest. */
export function ReceiveMovementButton({ storeId, movement }: { storeId: string; movement: TransferMovement }) {
  const canEdit = useCanEditTransferNotes('RECEIPT')
  const open = useOpenReceipt(storeId)
  const [noteId, setNoteId] = useState<string | null>(null)
  const left = leftToReceive(movement)
  if (movement.toStoreId !== storeId) return null
  const running = movement.openReceiptId
  return (
    <>
      {running ? (
        <Button variant="outline" onClick={() => setNoteId(running)}>
          Pokaż przyjęcie
        </Button>
      ) : (
        canEdit &&
        left > 0 && (
          <Button
            variant={movement.receipts.length > 0 ? 'outline' : 'default'}
            loading={open.isPending}
            onClick={() => open.mutate(movement, { onSuccess: (note) => setNoteId(note.id) })}
          >
            <PackageCheckIcon data-icon="inline-start" />
            {movement.receipts.length > 0 ? 'Przyjmij resztę' : 'Przyjmij MM'}
          </Button>
        )
      )}
      <TransferNoteDialog storeId={storeId} noteId={noteId} title="Przyjęcie MM" onClose={() => setNoteId(null)} />
    </>
  )
}

/** Przyjęcie, wydruk, poprawa MM na przyjęte ilości i wyjaśnienie różnicy. */
export function MovementActions({ storeId, movement }: { storeId: string; movement: TransferMovement }) {
  const canIssue = useCanEditTransferNotes()
  const canExplain = useCanEditTransferNotes('RECEIPT')
  const { correct } = useTransferNoteActions(storeId)
  const { unexplain } = useExplainTransfer(storeId)
  const [fixId, setFixId] = useState<string | null>(null)
  const [explaining, setExplaining] = useState(false)
  const [printing, setPrinting] = useState(false)
  const issuer = movement.fromStoreId === storeId
  const unresolved = isUnresolved(movement)
  const changed = movement.lines.filter((line) => line.issued > 0 && line.received !== line.issued)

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

  return (
    <div className="flex flex-wrap items-center gap-2">
      <ReceiveMovementButton storeId={storeId} movement={movement} />
      {issuer && canIssue && unresolved && movement.status === 'DIFFERENCE' && changed.length > 0 && (
        <Button
          loading={correct.isPending}
          onClick={() =>
            correct.mutate(
              {
                noteId: movement.noteId,
                documentId: movement.noteId ? null : movement.documentId,
                lines: changed.map((line) => ({ itm8: line.itm8, quantity: line.received })),
              },
              { onSuccess: (note) => setFixId(note.id) },
            )
          }
        >
          <PencilIcon data-icon="inline-start" />
          Popraw MM
        </Button>
      )}
      {canExplain && unresolved && (
        <Button variant="outline" onClick={() => setExplaining(true)}>
          <MessageSquareTextIcon data-icon="inline-start" />
          Wyjaśnione
        </Button>
      )}
      <Button variant="outline" loading={printing} onClick={() => void print()}>
        <PrinterIcon data-icon="inline-start" />
        Drukuj
      </Button>
      {canExplain && movement.explanation && (
        <Button variant="ghost" loading={unexplain.isPending} onClick={() => unexplain.mutate(movement)}>
          Cofnij wyjaśnienie
        </Button>
      )}
      <TransferNoteDialog storeId={storeId} noteId={fixId} title="Popraw MM" onClose={() => setFixId(null)} />
      <Dialog open={explaining} onOpenChange={setExplaining}>
        <DialogContent className="gap-5 p-6 sm:max-w-lg">
          {explaining && <ExplainForm storeId={storeId} movement={movement} onClose={() => setExplaining(false)} />}
        </DialogContent>
      </Dialog>
    </div>
  )
}

function ExplainForm({
  storeId,
  movement,
  onClose,
}: {
  storeId: string
  movement: TransferMovement
  onClose: () => void
}) {
  const { explain } = useExplainTransfer(storeId)
  const [text, setText] = useState('')
  const [error, setError] = useState<string>()
  return (
    <Form
      onSubmit={(event) => {
        event.preventDefault()
        const description = text.trim()
        if (!description) {
          setError('Napisz, skąd jest różnica')
          return
        }
        explain.mutate(
          { movement, description },
          {
            onSuccess: () => {
              toast.success('Zapisano wyjaśnienie')
              onClose()
            },
            onError: (cause) => setError(cause instanceof ApiError ? cause.message : 'Nie udało się zapisać'),
          },
        )
      }}
    >
      <DialogHeader>
        <DialogTitle className="text-lg">Skąd jest różnica?</DialogTitle>
        <DialogDescription>
          {movement.number}. Ilości i dokumenty zostają bez zmian, a oba sklepy zobaczą ten opis w raporcie.
        </DialogDescription>
      </DialogHeader>
      <TextareaField
        label="Wyjaśnienie"
        autoFocus
        maxLength={500}
        value={text}
        error={error}
        onChange={(event) => {
          setText(event.target.value)
          setError(undefined)
        }}
      />
      <FormActions>
        <Button type="button" variant="outline" size="lg" onClick={onClose}>
          Anuluj
        </Button>
        <Button type="submit" size="lg" loading={explain.isPending}>
          Zapisz
        </Button>
      </FormActions>
    </Form>
  )
}

/** Kto i kiedy przyjął, wyjaśnienie różnicy. */
export function MovementFacts({ movement }: { movement: TransferMovement }) {
  return (
    <>
      {movement.receipts.length > 0 && (
        <p className="text-sm text-muted-foreground tabular-nums">
          Przyjęcie:{' '}
          {movement.receipts
            .map(({ number, date, by }) => [number, formatDocumentDate(date), by].filter(Boolean).join(', '))
            .join('; ')}
        </p>
      )}
      {movement.explanation && (
        <p className="rounded-lg bg-emerald-200 px-3 py-2 text-sm wrap-anywhere text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100">
          <strong>Wyjaśnione{movement.explanation.by && ` (${movement.explanation.by})`}:</strong>{' '}
          {movement.explanation.description}
        </p>
      )}
    </>
  )
}

/** Artykuły MM: wydano, przyjęto, różnica i stan. */
export function MovementLines({
  storeId,
  movement,
  onlyDifferences = false,
}: {
  storeId: string
  movement: TransferMovement
  onlyDifferences?: boolean
}) {
  const lines = onlyDifferences ? movement.lines.filter((line) => line.difference !== 0) : movement.lines
  // ITM8 jest ze sklepu wydającego, a bez wydania z przyjmującego.
  const own = movement.status === 'UNISSUED' ? movement.toStoreId : movement.fromStoreId
  return (
    <div className="overflow-x-auto">
      <Table className="tabular-nums">
        <TableHeader>
          <TableRow className="hover:bg-transparent">
            <TableHead className="pl-4">Artykuł</TableHead>
            <TableHead className="text-right">Wydano</TableHead>
            <TableHead className="text-right">Przyjęto</TableHead>
            <TableHead className="text-right">Różnica</TableHead>
            <TableHead className="pr-4 max-sm:hidden">Stan</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {lines.map((line) => {
            const { label, tone } = LINE_STATUS[line.status]
            // Czekający towar nie jest jeszcze różnicą.
            const difference = line.status === 'WAITING' ? 0 : line.difference
            return (
              <TableRow key={`${line.itm8}/${line.status}`}>
                <TableCell className="min-w-32 pl-4 whitespace-normal">
                  <span className="font-medium">{line.name ?? line.itm8}</span>
                  <ArticleStatsButton article={line} foreign={own !== storeId} className="ml-1" />
                  {line.ean && <span className="block text-xs text-muted-foreground">EAN {line.ean}</span>}
                  <span className="mt-1 block sm:hidden">
                    <span className={cn(pill, tone)}>{label}</span>
                  </span>
                </TableCell>
                <TableCell className="text-right">{formatQuantity(line.issued)}</TableCell>
                <TableCell className="text-right">
                  {line.status === 'WAITING' ? '–' : formatQuantity(line.received)}
                </TableCell>
                <TableCell
                  className={cn('text-right font-semibold', difference !== 0 && 'text-red-700 dark:text-red-300')}
                >
                  {difference === 0 ? '0' : `${difference > 0 ? '+' : '−'}${formatQuantity(Math.abs(difference))}`}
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

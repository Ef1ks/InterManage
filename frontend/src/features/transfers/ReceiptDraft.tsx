import { useState } from 'react'
import { MessageSquareTextIcon, PackageCheckIcon, PencilIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import { CopiesField, positions, TransferDirection, useTransferCopies } from '@/features/assistant/transfer-notes'
import {
  type TransferNote,
  type TransferNoteLine,
  useCanEditTransferNotes,
  useTransferNoteActions,
} from '@/features/assistant/transfer-notes-api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { cn } from '@/lib/utils'

import { useAdministersStore } from './access'
import { formatMoment } from './MovementView'
import { AddLine, ArticleSearch, QuantityInput } from './note-parts'
import { quantityDifference, quantityText, signedText } from './quantity'

/** Ile wejdzie na stan: przy ponownym liczeniu linia ma samą zmianę wobec tego, co już przyjęto. */
const total = (note: TransferNote, line: TransferNoteLine) =>
  line.quantity === null
    ? null
    : note.recount
      ? Math.round(((line.orderedQuantity ?? 0) + line.quantity) * 1000) / 1000
      : line.quantity

/** „Przyjmij MM”: ilości magazyniera obok wydanych; ołówek pozwala je poprawić przed wysłaniem na komputer. */
export function ReceiptDraft({
  storeId,
  note,
  onReplaced,
}: {
  storeId: string
  note: TransferNote
  onReplaced: (id: string) => void
}) {
  const canEdit = useCanEditTransferNotes()
  const administers = useAdministersStore()
  const { approve, existingDialog, cancel, enter } = useTransferNoteActions(storeId, onReplaced)
  const [copies, setCopies] = useTransferCopies()
  const [editing, setEditing] = useState(false)
  const lines = note.lines.filter((line) => !line.removed)
  // Towar, który nie przyszedł, nie musi mieć artykułu w tym sklepie: nic z nim nie wejdzie do Mercalys.
  const unknown = lines.filter((line) => !line.itm8 && line.quantity !== 0)
  const entering = lines.filter((line) => line.itm8 && line.quantity)

  return (
    <>
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-4 py-4 sm:px-5">
        <TransferDirection note={note} />
        <p className="text-sm tabular-nums">
          {note.sourceNumber}
          {note.countedByName && (
            <>
              . Przeliczenie: <strong>{note.countedByName}</strong>
              {note.countedAt && `, ${formatMoment(note.countedAt)}`}
            </>
          )}
        </p>
        {note.recount && (
          <p className="rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/70 dark:text-amber-100">
            To poprawka po ponownym przeliczeniu: do Mercalys wejdzie tylko zmiana wobec wcześniejszego przyjęcia.
          </p>
        )}
        <div className="overflow-x-auto rounded-lg border bg-background dark:bg-input/20">
          <table className="w-full text-sm tabular-nums">
            <thead className="text-xs text-muted-foreground">
              <tr className="border-b">
                <th className="px-3 py-2 text-left font-medium">Artykuł</th>
                <th className="px-2 py-2 text-right font-medium">{note.recount ? 'Było' : 'Wydano'}</th>
                <th className="px-2 py-2 text-right font-medium">Przyszło</th>
                <th className="px-3 py-2 text-right font-medium">Różnica</th>
              </tr>
            </thead>
            <tbody className="divide-y">
              {lines.map((line) => (
                <ReceiptLine
                  key={line.id}
                  storeId={storeId}
                  note={note}
                  line={line}
                  editing={editing && canEdit}
                  canEdit={canEdit}
                />
              ))}
            </tbody>
          </table>
        </div>
        {editing && canEdit && <AddLine storeId={storeId} noteId={note.id} />}
      </div>
      {canEdit && (
        <div className="grid gap-3 border-t bg-card px-4 py-3 sm:px-5">
          {unknown.length > 0 && (
            <p className="text-sm font-medium text-red-800 dark:text-red-300">
              Wybierz artykuł z kartoteki tego sklepu: {positions(unknown.length)}.
            </p>
          )}
          {entering.length === 0 && unknown.length === 0 && (
            <p className="text-sm font-medium">
              Nic nie przyszło, więc do Mercalys nic nie wejdzie. {note.targetName} dostanie całą różnicę.
            </p>
          )}
          <div className="flex flex-wrap items-center justify-between gap-3">
            <CopiesField value={copies} onChange={setCopies} />
            <div className="flex flex-wrap gap-2">
              <Button
                variant="ghost"
                loading={cancel.isPending}
                disabled={approve.isPending}
                onClick={() => cancel.mutate(note.id)}
              >
                Przelicz od nowa
              </Button>
              <Button variant="outline" aria-pressed={editing} onClick={() => setEditing(!editing)}>
                <PencilIcon data-icon="inline-start" />
                {editing ? 'Zakończ poprawianie' : 'Popraw ilości'}
              </Button>
              {administers && entering.length > 0 && (
                <Button
                  variant="outline"
                  loading={enter.isPending}
                  disabled={unknown.length > 0 || approve.isPending || cancel.isPending}
                  onClick={() => enter.mutate(note.id)}
                >
                  Wprowadzone ręcznie
                </Button>
              )}
              <Button
                loading={approve.isPending}
                disabled={unknown.length > 0 || cancel.isPending || enter.isPending}
                onClick={() => approve.mutate({ id: note.id, copies: Number(copies) })}
              >
                <PackageCheckIcon data-icon="inline-start" />
                Przyjmij MM
              </Button>
              {existingDialog}
            </div>
          </div>
        </div>
      )}
    </>
  )
}

function ReceiptLine({
  storeId,
  note,
  line,
  editing,
  canEdit,
}: {
  storeId: string
  note: TransferNote
  line: TransferNoteLine
  editing: boolean
  canEdit: boolean
}) {
  const { change } = useTransferNoteActions(storeId)
  const name = line.name ?? line.readName ?? line.ean ?? 'Pozycja'
  const quantity = total(note, line)
  const before = line.orderedQuantity ?? 0
  const difference = quantity === null ? 0 : quantityDifference(quantity, before)
  const changed = line.countedQuantity !== null && quantity !== null && quantity !== line.countedQuantity
  const unknown = !line.itm8 && line.quantity !== 0
  const update = (json: { code?: string; quantity?: number }) =>
    change.mutate({ id: note.id, lineId: line.id, ...json })

  return (
    <>
      <tr className={cn(unknown && 'bg-red-100 dark:bg-red-950/50')}>
        <td className="px-3 py-2">
          <span className="font-medium wrap-anywhere">{name}</span>
          {line.itm8 && (
            <ArticleStatsButton article={{ itm8: line.itm8, name: line.name, ean: line.ean }} className="ml-1" />
          )}
          <span className="block text-xs text-muted-foreground">
            {[
              line.brand,
              (line.ean ?? line.sourceEan) && `EAN ${line.ean ?? line.sourceEan}`,
              line.source === 'ADDED' && 'spoza MM',
            ]
              .filter(Boolean)
              .join(' · ')}
          </span>
          {line.itm8 && line.source !== 'ADDED' && line.readName && line.readName !== line.name && (
            <span className="mt-0.5 block text-xs wrap-anywhere text-muted-foreground">
              Na MM: {line.readName}
              {line.sourceEan && line.sourceEan !== line.ean && ` · EAN ${line.sourceEan}`}
            </span>
          )}
          {line.countNote && (
            <span className="mt-1 flex items-start gap-1 text-xs font-medium">
              <MessageSquareTextIcon aria-hidden className="mt-0.5 size-3.5 shrink-0" />
              {line.countNote}
            </span>
          )}
          {changed && (
            <span className="mt-1 block text-xs font-medium text-sky-800 dark:text-sky-300">
              Magazynier: {quantityText(line.countedQuantity!)}
              {line.changedByName &&
                `, poprawka: ${line.changedByName}${line.changedAt ? `, ${formatMoment(line.changedAt)}` : ''}`}
            </span>
          )}
        </td>
        <td className="px-2 py-2 text-right">{quantityText(before)}</td>
        <td className="px-2 py-2 text-right font-medium">
          {editing ? (
            <span className="flex justify-end">
              <QuantityInput
                key={quantity}
                label={`Przyszło: ${name}`}
                value={quantity}
                signed={false}
                disabled={change.isPending}
                onSave={(value) =>
                  update({ quantity: note.recount ? Math.round((value - before) * 1000) / 1000 : value })
                }
              />
            </span>
          ) : quantity === null ? (
            '–'
          ) : (
            quantityText(quantity)
          )}
        </td>
        <td
          className={cn(
            'px-3 py-2 text-right font-semibold whitespace-nowrap',
            difference !== 0 && 'text-red-700 dark:text-red-300',
          )}
        >
          {signedText(difference)}
        </td>
      </tr>
      {unknown && canEdit && (
        <tr className="bg-red-100 dark:bg-red-950/50">
          <td colSpan={4} className="px-3 pt-0 pb-3">
            <div className="grid gap-2">
              <p className="text-sm font-medium">
                {line.candidates.length > 0
                  ? 'Który to artykuł w tym sklepie?'
                  : 'Tego kodu nie ma w tym sklepie, znajdź artykuł w kartotece.'}
              </p>
              <div className="flex flex-wrap gap-2">
                {line.candidates.map((candidate) => (
                  <Button
                    key={candidate.itm8}
                    variant="outline"
                    className="h-auto min-h-9 flex-col items-start gap-0 py-1.5 text-left whitespace-normal"
                    disabled={change.isPending}
                    onClick={() => update({ code: candidate.itm8 })}
                  >
                    <span>{[candidate.name, candidate.brand].filter(Boolean).join(' - ')}</span>
                    <span className="text-xs text-muted-foreground tabular-nums">EAN {candidate.ean}</span>
                  </Button>
                ))}
              </div>
              <ArticleSearch storeId={storeId} disabled={change.isPending} onPick={({ code }) => update({ code })} />
            </div>
          </td>
        </tr>
      )}
    </>
  )
}

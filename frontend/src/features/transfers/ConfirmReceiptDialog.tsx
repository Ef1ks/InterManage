import { useState } from 'react'
import { toast } from 'sonner'

import { Form, FormActions, TextareaField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group'
import { positions } from '@/features/assistant/transfer-notes'
import { formatDocumentDate } from '@/features/documents/format'
import { ApiError } from '@/lib/api'
import { cn } from '@/lib/utils'

import { type ReceiptDocument, type TransferMovement, useConfirmReceipt, useReceiptDocuments } from './api'

const NO_DOCUMENT = 'none'
const choice =
  'flex cursor-pointer items-start gap-3 rounded-lg border px-3 py-2.5 text-sm transition-colors hover:bg-muted has-data-checked:border-primary has-data-checked:bg-muted'

type Props = { storeId: string; movement: TransferMovement; onClose: () => void }

/** „Już w Mercalys”: MM przyjęta wcześniej, bez liczenia i bez makra. */
export function ConfirmReceiptDialog({ open, onClose, ...props }: Props & { open: boolean }) {
  return (
    <Dialog open={open} onOpenChange={(next) => !next && onClose()}>
      <DialogContent className="flex max-h-[85dvh] flex-col gap-5 p-6 sm:max-w-lg">
        {open && <ConfirmReceipt onClose={onClose} {...props} />}
      </DialogContent>
    </Dialog>
  )
}

const matching = ({ same, common }: ReceiptDocument, issued: number) =>
  same ? 'Zgadza się cały towar' : common > 0 ? `Jest na nim ${common} z ${issued} artykułów tej MM` : 'Inny towar'

function ConfirmReceipt({ storeId, movement, onClose }: Props) {
  const documents = useReceiptDocuments(storeId, movement)
  const confirm = useConfirmReceipt(storeId)
  const [picked, setPicked] = useState<string | null>(null)
  const [description, setDescription] = useState('')
  const [error, setError] = useState<string>()
  const found = documents.data ?? []
  const same = found.filter((document) => document.same)
  const none = movement.legacy && found.length === 0 ? NO_DOCUMENT : null
  const value = picked ?? (same.length === 1 ? same[0].id : none)
  const describing = value === NO_DOCUMENT

  const header = (
    <DialogHeader>
      <DialogTitle className="text-lg">Którym dokumentem weszła do Mercalys?</DialogTitle>
      <DialogDescription>
        {movement.number} od {movement.fromStore}. Przyjęte ilości weźmiemy z dokumentu, a komputer sklepu niczego nie
        wprowadzi.
      </DialogDescription>
    </DialogHeader>
  )
  if (documents.isPending) {
    return (
      <>
        {header}
        <LoadingPanel className="h-32 rounded-lg" />
      </>
    )
  }
  if (documents.isError || (found.length === 0 && !movement.legacy)) {
    return (
      <>
        {header}
        <p className="rounded-lg bg-muted px-4 py-3 text-sm">
          {documents.isError
            ? 'Nie udało się wczytać dokumentów. Zamknij okno i spróbuj jeszcze raz.'
            : 'W raporcie dokumentów nie ma jeszcze przyjęcia, które pasowałoby do tej MM. Poczekaj na następny raport albo przelicz towar.'}
        </p>
        <FormActions>
          <Button variant="outline" size="lg" onClick={onClose}>
            Zamknij
          </Button>
        </FormActions>
      </>
    )
  }
  return (
    <Form
      className="flex min-h-0 flex-col"
      onSubmit={(event) => {
        event.preventDefault()
        if (!value) {
          setError('Wybierz dokument')
          return
        }
        if (describing && !description.trim()) {
          setError('Napisz, skąd wiadomo, że towar jest już przyjęty')
          return
        }
        confirm.mutate(
          {
            movement,
            receiptDocumentId: describing ? null : value,
            description: describing ? description.trim() : null,
          },
          {
            onSuccess: ({ status }) => {
              toast.success('MM przyjęta', {
                description:
                  status === 'DIFFERENCE'
                    ? `Ilości się różnią, więc ${movement.fromStore} dostał różnicę do wprowadzenia.`
                    : undefined,
              })
              onClose()
            },
            onError: (cause) => setError(cause instanceof ApiError ? cause.message : 'Nie udało się zapisać'),
          },
        )
      }}
    >
      {header}
      <RadioGroup
        aria-label="Dokument przyjęcia"
        // Przewija się sama lista: tytuł i przyciski zostają na miejscu.
        className="min-h-20 overflow-y-auto overscroll-contain pr-1"
        value={value}
        onValueChange={(next) => {
          setPicked(next as string)
          setError(undefined)
        }}
      >
        {found.map((document) => (
          <label key={document.id} className={choice}>
            <RadioGroupItem value={document.id} className="mt-0.5" />
            <span className="min-w-0 tabular-nums">
              <span className="block font-medium wrap-anywhere">{document.number}</span>
              <span className="block text-muted-foreground">
                {formatDocumentDate(document.date)} · {positions(document.positions)}
              </span>
              <span className={cn('block', document.same && 'font-medium text-emerald-800 dark:text-emerald-300')}>
                {matching(document, movement.lines.length)}
              </span>
            </span>
          </label>
        ))}
        {movement.legacy && (
          <label className={choice}>
            <RadioGroupItem value={NO_DOCUMENT} className="mt-0.5" />
            <span>
              <span className="block font-medium">Nie ma dokumentu</span>
              <span className="block text-muted-foreground">Przyjęte będzie dokładnie to, co wydano.</span>
            </span>
          </label>
        )}
      </RadioGroup>
      {describing && (
        <TextareaField
          label="Skąd wiadomo, że towar jest przyjęty?"
          maxLength={500}
          value={description}
          onChange={(event) => {
            setDescription(event.target.value)
            setError(undefined)
          }}
        />
      )}
      {error && (
        <p role="alert" className="text-sm font-medium text-destructive">
          {error}
        </p>
      )}
      <FormActions>
        <Button type="button" variant="outline" size="lg" onClick={onClose}>
          Anuluj
        </Button>
        <Button type="submit" size="lg" loading={confirm.isPending}>
          Potwierdź przyjęcie
        </Button>
      </FormActions>
    </Form>
  )
}

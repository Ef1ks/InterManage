import { useState } from 'react'
import { toast } from 'sonner'

import { Form, FormActions, TextareaField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { ApiError } from '@/lib/api'

import { type TransferMovement, useDisputeTransfer, useExplainTransfer } from './api'

type Kind = 'dispute' | 'explain'

type Props = { storeId: string; movement: TransferMovement; kind: Kind | null; onClose: () => void }

/** Opis do „Nie zgadzam się” (drugi sklep liczy jeszcze raz) i do „Wyjaśnione” (różnica zostaje bez poprawki). */
export function DescriptionDialog({ kind, onClose, ...props }: Props) {
  return (
    <Dialog open={kind !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="gap-5 p-6 sm:max-w-lg">
        {kind && <DescriptionForm key={kind} kind={kind} onClose={onClose} {...props} />}
      </DialogContent>
    </Dialog>
  )
}

function DescriptionForm({ storeId, movement, kind, onClose }: Props & { kind: Kind }) {
  const dispute = useDisputeTransfer(storeId)
  const { explain } = useExplainTransfer(storeId)
  const [text, setText] = useState('')
  const [error, setError] = useState<string>()
  const disputing = kind === 'dispute'
  const mutation = disputing ? dispute : explain
  return (
    <Form
      onSubmit={(event) => {
        event.preventDefault()
        const description = text.trim()
        if (!description) {
          setError(disputing ? 'Napisz, co się nie zgadza' : 'Napisz, skąd jest różnica')
          return
        }
        mutation.mutate(
          { movement, description },
          {
            onSuccess: () => {
              toast.success(
                disputing ? 'Poproszono o ponowne przeliczenie' : 'Zapisano wyjaśnienie',
                disputing ? { description: `${movement.toStore} dostał powiadomienie z Twoim opisem.` } : undefined,
              )
              onClose()
            },
            onError: (cause) => setError(cause instanceof ApiError ? cause.message : 'Nie udało się zapisać'),
          },
        )
      }}
    >
      <DialogHeader>
        <DialogTitle className="text-lg">{disputing ? 'Co się nie zgadza?' : 'Skąd jest różnica?'}</DialogTitle>
        <DialogDescription>
          {disputing
            ? `${movement.number}. ${movement.toStore} przeliczy towar jeszcze raz, a potem potwierdzi ilości albo je poprawi.`
            : `${movement.number}. Ilości i dokumenty zostają bez zmian, a oba sklepy zobaczą ten opis.`}
        </DialogDescription>
      </DialogHeader>
      <TextareaField
        label={disputing ? 'Opis dla drugiego sklepu' : 'Wyjaśnienie'}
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
        <Button type="submit" size="lg" loading={mutation.isPending}>
          {disputing ? 'Poproś o przeliczenie' : 'Zapisz'}
        </Button>
      </FormActions>
    </Form>
  )
}
